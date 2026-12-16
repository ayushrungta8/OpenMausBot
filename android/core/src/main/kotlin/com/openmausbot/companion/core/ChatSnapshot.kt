package com.openmausbot.companion.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object ChatSnapshot {
    private const val VERSION = 1
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_THREAD_BYTES = 96 * 1024
    private const val MAX_THREADS = 32
    private const val MAX_MESSAGES = 30
    private const val MAX_CHATS = 64
    private const val MAX_TASKS = 48
    private const val MAX_FIELD = 256
    private const val MAX_TEXT = 8 * 1024
    private val avatarPath = Regex("^/api/attachments/[A-Za-z0-9._-]+\\.(?:png|webp|jpe?g|gif)$", RegexOption.IGNORE_CASE)
    private val inlineData = Regex("""data:[^,\s<>"')]*,[^\s<>"')]*""", RegexOption.IGNORE_CASE)

    @Serializable
    private data class Snapshot(
        val version: Int,
        val bots: List<Bot>,
        val rooms: List<Room>,
        val threads: Map<String, Transcript>,
    ) {
        fun toState() = CompanionState(
            bots = bots,
            rooms = rooms,
            messages = threads.mapValues { (_, transcript) -> transcript.messages },
            activeLeafIds = threads.mapValues { (_, transcript) -> transcript.leafId },
        )
    }

    @Serializable
    private data class Transcript(val messages: List<Message>, val leafId: String? = null)

    fun encode(state: CompanionState): ByteArray? = runCatching {
        var snapshot = capture(state)
        var bytes = Json.encodeToString(snapshot).encodeToByteArray()
        while (bytes.size >= MAX_BYTES && snapshot.threads.isNotEmpty()) {
            snapshot = snapshot.copy(
                threads = snapshot.threads.entries.take(snapshot.threads.size / 2).associate { it.toPair() },
            )
            bytes = Json.encodeToString(snapshot).encodeToByteArray()
        }
        bytes.takeIf { it.size < MAX_BYTES }
    }.getOrNull()

    fun decode(bytes: ByteArray): CompanionState? {
        if (bytes.isEmpty() || bytes.size >= MAX_BYTES) return null
        return runCatching {
            val snapshot = Json.decodeFromString<Snapshot>(bytes.decodeToString(throwOnInvalidSequence = true))
            if (snapshot.version != VERSION) return null
            capture(snapshot.toState()).toState()
        }.getOrNull()
    }

    private fun capture(state: CompanionState): Snapshot {
        val bots = state.bots.asSequence()
            .filter { validId(it.id) && validId(it.threadId) }
            .take(MAX_CHATS).map(::cachedBot).toList()
        val botIds = bots.mapTo(hashSetOf(), Bot::id)
        val rooms = state.rooms.asSequence()
            .filter { validId(it.id) && validId(it.threadId) }
            .take(MAX_CHATS).map { cachedRoom(it, botIds) }.toList()

        val mainThreads = bots.map { it.mainThreadId ?: it.threadId }.toSet()
        val knownThreads = buildSet {
            addAll(mainThreads)
            bots.forEach { bot ->
                add(bot.threadId)
                bot.tasks.orEmpty().forEach { add(it.threadId) }
            }
            rooms.forEach { room ->
                add(room.threadId)
                room.tasks.orEmpty().forEach { add(it.threadId) }
            }
        }
        val noPending = state.copy(pendingEdits = emptyMap())
        val threads = state.messages.entries.asSequence()
            .filter { (id, messages) -> id in knownThreads && messages.isNotEmpty() }
            .sortedWith(compareByDescending<Map.Entry<String, List<Message>>> { it.key in mainThreads }
                .thenByDescending { (_, messages) -> messages.last().at })
            .mapNotNull { (id, _) -> cachedTranscript(noPending, id)?.let { id to it } }
            .take(MAX_THREADS)
            .toMap()

        return Snapshot(VERSION, bots, rooms, threads)
    }

    private fun cachedTranscript(state: CompanionState, threadId: String): Transcript? {
        val leaf = if (threadId in state.activeLeafIds) state.activeLeafIds[threadId]
            else state.botForThread(threadId)?.activeLeafId
        val recent = state.visibleTranscript(threadId).takeLast(MAX_MESSAGES)
        val newestFirst = ArrayList<Message>(recent.size)
        var bytesRemaining = MAX_THREAD_BYTES
        for (message in recent.asReversed()) {
            if (!validId(message.id) || !message.at.isFinite()) continue
            val safe = cachedMessage(message)
            bytesRemaining -= Json.encodeToString(safe).encodeToByteArray().size + 8
            if (bytesRemaining < 0) break
            newestFirst += safe
        }
        if (newestFirst.isEmpty()) return null

        val keepLeaf = leaf != null && newestFirst.any { it.id == leaf }
        val included = hashSetOf<String>()
        var previousId: String? = null
        val messages = newestFirst.asReversed().map { message ->
            val parent = if (keepLeaf) previousId else message.parentId?.takeIf(included::contains)
            included += message.id
            previousId = message.id
            message.copy(parentId = parent)
        }
        return Transcript(messages, leaf.takeIf { keepLeaf })
    }

    private fun cachedMessage(message: Message): Message {
        val text = when (message.kind) {
            Message.Kind.TEXT, Message.Kind.UNKNOWN -> message.text?.let(::cachedText)
            else -> null
        }
        return Message(
            id = message.id,
            role = message.role,
            kind = when {
                text.isNullOrEmpty() -> Message.Kind.DIGEST
                message.kind == Message.Kind.TEXT -> Message.Kind.TEXT
                else -> Message.Kind.UNKNOWN
            },
            at = message.at,
            text = text,
            parentId = message.parentId?.takeIf(::validId),
            from = message.from?.takeIf { validId(it.botId) }?.let {
                Sender(it.botId, field(it.name), field(it.color))
            },
            turnId = message.turnId?.takeIf(::validId),
            turnTerminal = message.turnTerminal,
            automated = true.takeIf { message.isAutomationPreview() },
        )
    }

    private fun cachedText(text: String): String? {
        if (text.isEmpty()) return null
        val prefix = text.take(MAX_TEXT)
        val bounded = if (text.length > MAX_TEXT) prefix.substringBeforeLast('\n', missingDelimiterValue = prefix)
            else prefix
        return AttachedMessageContent.parse(inlineData.replace(bounded, "")).text
            .lineSequence()
            .filterNot { it.trimStart().startsWith("<attached-", ignoreCase = true) }
            .joinToString("\n")
            .takeIf(String::isNotEmpty)
    }

    private fun cachedBot(bot: Bot): Bot {
        val projects = bot.projects?.asSequence()?.filter { validId(it.id) }?.take(MAX_TASKS)
            ?.map { BotProject(it.id, field(it.name), optionalField(it.emoji)) }?.toList()
        val mainThread = ConversationRouting.resolveMainThreadId(bot)?.takeIf(::validId)
        return Bot(
            id = bot.id,
            threadId = bot.threadId,
            name = field(bot.name),
            title = field(bot.title),
            description = field(bot.description),
            notifications = bot.notifications,
            color = field(bot.color),
            unread = false,
            modelSelection = cachedModel(bot.modelSelection),
            createdAt = bot.createdAt,
            avatarUrl = bot.avatarUrl?.takeIf { it.length <= MAX_FIELD && avatarPath.matches(it) },
            avatarCrop = bot.avatarCrop,
            pinned = bot.pinned,
            hidden = bot.hidden,
            section = optionalField(bot.section),
            chiefOfStaff = bot.chiefOfStaff,
            mascotExpression = optionalField(bot.mascotExpression),
            mascotBody = optionalField(bot.mascotBody),
            tasks = cachedTasks(bot.tasks, setOfNotNull(bot.threadId, mainThread), projects.orEmpty().mapTo(hashSetOf(), BotProject::id)),
            projects = projects,
            mainThreadId = mainThread,
        )
    }

    private fun cachedRoom(room: Room, botIds: Set<String>) = Room(
        id = room.id,
        threadId = room.threadId,
        name = field(room.name),
        memberIds = room.memberIds.filter { it in botIds }.distinct(),
        defaultResponder = GroupResponder(
            kind = field(room.defaultResponder.kind),
            botId = room.defaultResponder.botId?.takeIf { it in botIds },
        ),
        bulletin = field(room.bulletin),
        unread = false,
        createdAt = room.createdAt,
        dm = room.dm,
        section = optionalField(room.section),
        tasks = cachedTasks(room.tasks, setOf(room.threadId), emptySet()),
    )

    private fun cachedTasks(tasks: List<BotTask>?, preferred: Set<String>, projectIds: Set<String>): List<BotTask>? {
        return tasks?.asSequence()
            ?.filter { validId(it.threadId) && it.routineRunId == null }
            ?.sortedWith(compareByDescending<BotTask> { it.threadId in preferred }
                .thenByDescending { it.pinned == true }.thenByDescending { it.listStamp })
            ?.take(MAX_TASKS)
            ?.map {
                BotTask(
                    threadId = it.threadId,
                    title = field(it.title),
                    createdAt = it.createdAt,
                    modelSelection = it.modelSelection?.let(::cachedModel),
                    projectId = it.projectId?.takeIf { id -> id in projectIds },
                    archivedAt = it.archivedAt,
                    pinned = it.pinned,
                    updatedAt = it.updatedAt,
                    snoozedUntil = it.snoozedUntil,
                )
            }
            ?.toList()
    }

    private fun cachedModel(model: ModelSelection) =
        ModelSelection(field(model.instanceId), field(model.model), optionalField(model.effort))

    private fun validId(value: String): Boolean = value.isNotBlank() && value.length <= MAX_FIELD
    private fun field(value: String): String = value.take(MAX_FIELD)
    private fun optionalField(value: String?): String? = value?.let(::field)
}
