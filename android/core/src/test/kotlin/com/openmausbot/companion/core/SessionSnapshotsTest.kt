package com.openmausbot.companion.core

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class SessionSnapshotsTest {
    private class Memory : SnapshotStore {
        val data = ConcurrentHashMap<Pair<String, String>, ByteArray>()
        override suspend fun read(id: String, key: String) = data[id to key]
        override suspend fun write(id: String, key: String, bytes: ByteArray) { data[id to key] = bytes }
        override suspend fun clear(id: String) { data.keys.removeIf { it.first == id } }
        override suspend fun clearAll() = data.clear()
    }

    private val store = Memory()
    private val disk = Mutex()
    private var time = 1_000L
    private fun CoroutineScope.cache(id: String = "phone", token: String = "credential") =
        SessionSnapshots(this, store, disk, id, token) { time }

    private suspend fun waitFor(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    @Test
    fun fastReopenCoalescesFetchesWhileRefreshAndExpiryReachTheServer() = runBlocking {
        val feed = cache().agenda
        var calls = 0
        suspend fun load(fresh: Boolean = true) = feed.load("week", fresh) {
            calls++
            delay(5)
            AgendaResponse(from = "response-$calls")
        }
        val first = async { load() }
        val second = async { load() }
        assertEquals(first.await(), second.await())
        assertEquals(1, calls)
        assertEquals("response-2", load(false)?.from)
        time += 30_000
        assertEquals("response-3", load()?.from)
        waitFor { store.data.isNotEmpty() }
        assertNull(feed.saved("different-week"))
        assertFailsWith<APIError.Status> { feed.load("week", false) { throw APIError.Status(403) } }
        assertNull(feed.saved("week"))
        assertTrue(store.data.isEmpty())
    }

    @Test
    fun navigatingFromHomeToTasksKeepsOnePendingCalendarRequest() = runBlocking {
        val feed = cache().agenda
        val began = CompletableDeferred<Unit>()
        val response = CompletableDeferred<AgendaResponse>()
        val home = async {
            feed.load("today", true) {
                began.complete(Unit)
                response.await()
            }
        }
        began.await()
        home.cancel()
        val tasks = async { feed.load("today", true) { error("Unexpected duplicate request") } }
        kotlinx.coroutines.yield()
        response.complete(AgendaResponse(from = "today"))
        assertEquals("today", tasks.await()?.from)
    }

    @Test
    fun savedPlannerIsPerCredentialAndRangeAndCannotSuppressFirstNetworkRead() = runBlocking {
        val original = cache()
        val agenda = AgendaResponse(timeZone = "Asia/Bangkok", from = "2026-12-14")
        original.agenda.remember("week", agenda)
        original.routines.remember("all", RoutinesResponse(emptyList(), emptyList()))
        waitFor { store.data.size == 2 }
        original.stop()
        assertNull(original.agenda.saved("week"))
        assertNull(cache("other").agenda.saved("week"))
        assertNull(cache(token = "different").agenda.saved("week"))
        val restored = cache()
        assertEquals(agenda, restored.agenda.saved("week"))
        assertNotNull(restored.routines.saved("all"))
        val newValue = agenda.copy(from = "next")
        assertEquals(newValue, restored.agenda.load("week", true) { newValue })
        time += 25 * 60 * 60 * 1000L
        assertNull(cache().routines.saved("all"))
        store.data.replaceAll { _, _ -> byteArrayOf(1, 2, 3) }
        assertNull(cache().agenda.saved("week"))
    }

    @Test
    fun inFlightResponseCannotUndoAnEditOrMoveToAnotherComputer() = runBlocking {
        for (switch in listOf(false, true)) {
            val session = cache()
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val result = async {
                session.agenda.load("week", true) {
                    started.complete(Unit)
                    finish.await()
                    AgendaResponse()
                }
            }
            started.await()
            if (switch) session.stop() else session.agenda.invalidate()
            finish.complete(Unit)
            assertNull(result.await())
            assertNull(session.agenda.saved("week"))
            assertTrue(store.data.isEmpty())
        }
    }

    private val bot = Bot("bot", "chat", "Sample", "Assistant", "", true, "purple", false, ModelSelection("i", "m"), 1.0)
    private val cached = CompanionState(
        bots = listOf(bot),
        messages = mapOf("chat" to listOf(Message("saved", Message.Role.USER, Message.Kind.TEXT, 1.0, text = "saved"))),
        cursor = "must-not-be-resumed",
    )

    private suspend fun seed() {
        time = System.currentTimeMillis()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            scope.cache().watchChats(MutableStateFlow(cached))
            waitFor { store.data.isNotEmpty() }
        } finally {
            scope.cancel()
        }
    }

    private fun open(scope: CoroutineScope, reject: Boolean = false) = Session(
        scope = scope,
        connectionStore = object : ConnectionStore {
            override suspend fun load() = Connection("phone", "Fixture", "127.0.0.1", 12345)
            override suspend fun save(connection: Connection) = Unit
            override suspend fun clear() = Unit
        },
        tokenStore = object : TokenStore {
            override suspend fun read(connectionId: String) = TokenStore.ReadResult.Found("credential")
            override suspend fun remove(connectionId: String) = Unit
            override suspend fun save(connectionId: String, token: String) = Unit
        },
        snapshotStore = store,
        onboardingStore = InMemoryOnboardingStore(),
        deviceNameProvider = { "Fixture phone" },
        instancesFn = { emptyList() },
        eventsFn = { _, cursor, _ -> flow {
            assertNull(cursor)
            if (reject) throw APIError.Status(401)
            emit(StreamFrame(Frame.Hello("server", resumed = false), seq = 1))
            awaitCancellation()
        } },
        hydrateFn = { _, _ -> Fleet(listOf(bot.copy(name = "Live", messages = emptyList())), emptyList()) },
    )

    @Test
    fun coldStartShowsSavedMessagesThenReplacesDeletedHistoryAndErasesOnSignOut() = runBlocking {
        seed()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = open(scope)
            session.awaitRestored()
            waitFor { session.state.value.transcript("chat").isNotEmpty() }
            assertTrue(session.showingSavedChats.value)
            assertEquals("saved", session.state.value.transcript("chat").single().text)
            assertFalse(session.state.value.hasLoadedPage("chat"))
            session.connect()
            withTimeout(5_000) { session.status.first { it == Session.Status.Live } }
            assertFalse(session.showingSavedChats.value)
            assertEquals("Live", session.state.value.bots.single().name)
            assertTrue(session.state.value.transcript("chat").isEmpty())
            session.signOutAndAwait()
            assertTrue(store.data.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun authenticationFailureDropsMemoryAndDisk() = runBlocking {
        seed()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = open(scope, reject = true)
            waitFor { session.state.value.bots.isNotEmpty() }
            session.connect()
            withTimeout(5_000) { session.status.first { it == Session.Status.Unauthorized } }
            waitFor { store.data.isEmpty() }
            assertFalse(session.showingSavedChats.value)
            assertTrue(session.state.value.bots.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
