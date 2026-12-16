package com.openmausbot.companion.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer

interface SnapshotStore {
    suspend fun read(id: String, key: String): ByteArray?
    suspend fun write(id: String, key: String, bytes: ByteArray)
    suspend fun clear(id: String)
    suspend fun clearAll()
}

private const val MAX_AGE = 24 * 60 * 60 * 1000L
private const val FRESH_FOR = 30_000L
private const val MAX_BYTES = 4 * 1024 * 1024
private const val CHATS = "chats"
private const val AGENDA = "agenda"
private const val ROUTINES = "routines"

internal class SessionSnapshots(
    private val scope: CoroutineScope,
    private val store: SnapshotStore?,
    private val disk: Mutex,
    private val id: String,
    token: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    // Pairing can reuse a connection id. A replacement credential must never read the old account.
    private val namespace = MessageDigest.getInstance("SHA-256").digest(token.encodeToByteArray())
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    private var active = true
    private var writer: Job? = null
    val agenda = Feed(AGENDA, AgendaResponse.serializer())
    val routines = Feed(ROUTINES, RoutinesResponse.serializer())

    fun stop() {
        active = false
        writer?.cancel()
    }

    fun clearFreshness() {
        agenda.forgetFreshness()
        routines.forgetFreshness()
    }

    suspend fun restoreChats(): CompanionState? =
        read(CHATS, "recent", ChatSnapshot::decode)

    fun watchChats(states: StateFlow<CompanionState>) {
        if (store == null || writer != null || !active) return
        writer = scope.launch {
            states.map { ChatContent(it.bots, it.rooms, it.messages, it.activeLeafIds) }
                .distinctUntilChanged().collect {
                    val state = states.value
                    write(CHATS, "recent", { true }) { ChatSnapshot.encode(state) }
                    delay(1_500)
                }
        }
    }

    private data class ChatContent(
        val bots: List<Bot>,
        val rooms: List<Room>,
        val messages: Map<String, List<Message>>,
        val leaves: Map<String, String?>,
    )

    private suspend fun <T> read(domain: String, key: String, decode: (ByteArray) -> T?): T? {
        val storage = store ?: return null
        return optional {
            val blob = disk.withLock {
                if (active) storage.read("$id/$domain", "$namespace/$key") else null
            } ?: return@optional null
            if (blob.size !in 9..MAX_BYTES || now() - ByteBuffer.wrap(blob).long !in 0..MAX_AGE) return@optional null
            val decoded = withContext(Dispatchers.Default) { decode(blob.copyOfRange(8, blob.size)) }
            decoded.takeIf { active }
        }
    }

    private suspend fun write(domain: String, key: String, current: () -> Boolean, encode: () -> ByteArray?) {
        val storage = store ?: return
        if (!active || !current()) return
        val timestamp = now()
        optional {
            val blob = withContext(Dispatchers.Default) {
                val data = encode() ?: return@withContext null
                if (data.size > MAX_BYTES - 8) return@withContext null
                ByteBuffer.allocate(8 + data.size).putLong(timestamp).put(data).array()
            }
            disk.withLock {
                if (active && current()) {
                    if (blob == null) storage.clear("$id/$domain")
                    else storage.write("$id/$domain", "$namespace/$key", blob)
                }
            }
        }
    }

    inner class Feed<T : Any>(private val domain: String, private val serializer: KSerializer<T>) {
        private val entries = linkedMapOf<String, Entry<T>>()
        private var revision = 0L
        private val pending = mutableMapOf<String, CompletableDeferred<T?>>()

        suspend fun saved(key: String): T? {
            if (!active) return null
            entries[key]?.takeIf { now() - it.at in 0..MAX_AGE }?.let { return it.data }
            val before = revision
            val snapshot = read(domain, key) { CompanionJson.decodeFromString(serializer, it.decodeToString()) }
            return snapshot.takeIf { before == revision } ?: entries[key]?.data?.takeIf { before != revision && active }
        }

        suspend fun load(key: String, reuseFresh: Boolean, request: suspend () -> T): T? {
            if (!active) return null
            val entry = entries[key]
            if (reuseFresh && entry != null && entry.fresh && now() - entry.at in 0 until FRESH_FOR) return entry.data
            if (reuseFresh) pending[key]?.let { return it.await() }
            val completion = CompletableDeferred<T?>()
            pending[key] = completion
            val before = revision
            suspend fun fetch() {
                try {
                    val value = request()
                    if (active && before == revision && pending[key] === completion) {
                        remember(key, value)
                        completion.complete(value)
                    } else {
                        completion.complete(null)
                    }
                } catch (failure: Exception) {
                    if (pending[key] === completion && active && failure is APIError.Status &&
                        failure.code in listOf(401, 403, 404)) invalidate()
                    completion.completeExceptionally(failure)
                } finally {
                    if (pending[key] === completion) pending.remove(key)
                }
            }
            if (reuseFresh) scope.launch(start = CoroutineStart.UNDISPATCHED) { fetch() } else fetch()
            return completion.await().takeIf { active }
        }

        fun remember(key: String, data: T) {
            if (!active) return
            val entry = Entry(data, now())
            entries.remove(key)
            entries[key] = entry
            if (entries.size > 4) entries.remove(entries.keys.first())
            if (store != null) scope.launch {
                write(domain, key, { entries[key] === entry }) {
                    CompanionJson.encodeToString(serializer, data).encodeToByteArray()
                }
            }
        }

        fun forgetFreshness() = entries.values.forEach { it.fresh = false }

        fun invalidate() {
            if (!active) return
            entries.clear()
            pending.clear()
            revision++
            if (store != null) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                optional { disk.withLock { store.clear("$id/$domain") } }
            }
        }
    }

    private class Entry<T>(val data: T, val at: Long, var fresh: Boolean = true)

    companion object {
        suspend fun erase(store: SnapshotStore?, disk: Mutex, id: String) {
            if (store == null) return
            disk.withLock {
                for (domain in listOf(CHATS, AGENDA, ROUTINES)) optional { store.clear("$id/$domain") }
            }
        }

        private suspend fun <T> optional(action: suspend () -> T?): T? = try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
