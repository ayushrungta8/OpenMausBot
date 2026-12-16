package com.openmausbot.companion.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.target

/**
 * Where the app can be. Five places, one stack, no dependency.
 *
 * `androidx.navigation-compose` would add a library, a graph DSL and an argument
 * encoding to express roster ⇄ chat ⇄ settings ⇄ routines — CONTRIBUTING asks not
 * to add a dependency where a short module will do, and this is the short module.
 *
 * A chat is addressed by its owner rather than by a captured `Chat`: the record
 * has to be re-read from `Session.state` on every frame anyway so busy/unread
 * stay current (iOS `ChatView.current` does the same). The owner is what makes
 * the address survive: a bot keeps its id when the desktop moves it to another
 * task, and it keeps it when the task that was open is deleted — a thread does
 * not.
 */
enum class ChatOrigin {
    ENTRY,
    PICKER,
    DESTINATION,
}

sealed interface Destination {
    data object Roster : Destination
    data object Settings : Destination

    /** A bot's routines, usually opened from Bot settings; null shows every visible bot. */
    data class Routines(val botId: String? = null) : Destination

    /** Workspace → Tasks: the calendar and Google Tasks agenda. */
    data object Tasks : Destination

    /** Settings → Workspace → Connected Apps. */
    data object ConnectedApps : Destination
    /** Settings → Voice: the computer's voice key, set from the phone. */
    data object Voice : Destination

    /** A bot's computer, watch-only. Addressed by bot id for the same reason. */
    data class Computer(val botId: String) : Destination

    /**
     * A bot's read-only "What this bot does" — who it is, what it does, what it
     * can reach, what it won't, and its most recent changes. Addressed by bot id
     * for the same reason as [Computer]: the server-authored copy is re-read
     * fresh rather than carried in the destination.
     */
    data class Overview(val botId: String) : Destination

    /**
     * A conversation, in one of the two ways something can name one.
     *
     * [Chat] is the addressed form: what the screens produce, and what a
     * notification tap becomes after Session resolves the exact task. [Thread]
     * remains for an address that still only knows a thread id — it becomes a
     * [Chat] the moment the fleet names the owner.
     */
    sealed interface Conversation : Destination

    data class Chat(val target: ChatTarget, val messageId: String? = null) : Conversation

    data class Thread(val threadId: String) : Conversation
}

@Stable
class CompanionNavigator(initial: List<Destination> = listOf(Destination.Roster)) {
    private val initialStack = initial.ifEmpty { listOf(Destination.Roster) }
    var stack: List<Destination> by mutableStateOf(initialStack)
        private set
    private var origins: List<ChatOrigin> = List(initialStack.size) { ChatOrigin.ENTRY }

    val current: Destination get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1
    val currentOrigin: ChatOrigin get() = origins.lastOrNull() ?: ChatOrigin.ENTRY

    fun originOf(destination: Destination): ChatOrigin {
        val index = stack.indexOfLast { it == destination }
        return if (index >= 0) origins.getOrElse(index) { ChatOrigin.ENTRY } else ChatOrigin.ENTRY
    }

    fun push(destination: Destination) {
        if (stack.last() == destination) return
        stack = stack + destination
        origins = origins + ChatOrigin.ENTRY
    }

    /** The chat behind [chat], addressed by its owner. */
    fun open(chat: Chat) {
        push(Destination.Chat(chat.target))
    }

    /** A direct link, notification, search result, history row or quote. */
    fun openDestination(chat: Chat) {
        pushWithOrigin(Destination.Chat(chat.target), ChatOrigin.DESTINATION)
    }

    internal fun openUpdate(chat: Chat, messageId: String?) {
        pushWithOrigin(Destination.Chat(chat.target, messageId), ChatOrigin.DESTINATION)
    }

    /** A thread chosen from a picker or tree: remembered for the next entry. */
    fun openPicked(chat: Chat) {
        pushWithOrigin(Destination.Chat(chat.target), ChatOrigin.PICKER)
    }

    private fun pushWithOrigin(destination: Destination, origin: ChatOrigin) {
        if (stack.last() == destination) {
            origins = origins.dropLast(1) + origin
            return
        }
        stack = stack + destination
        origins = origins + origin
    }

    fun pop() {
        if (!canGoBack) return
        stack = stack.dropLast(1)
        origins = origins.dropLast(1)
    }

    /**
     * Whether a composer draft for [chatId] should survive the current
     * destination leaving composition.
     *
     * True while a [Destination.Chat] for that id is still on the stack —
     * including under [Destination.Computer]. False after a pop back to the
     * roster (or any stack rewrite that dropped the chat). That is the
     * push-vs-pop distinction: Computer removes `ChatScreen` but keeps the
     * chat entry underneath; roster pop does not.
     */
    fun retainsChatDraft(chatId: String): Boolean =
        stack.any { destination ->
            destination is Destination.Chat && when (val target = destination.target) {
                is ChatTarget.Bot -> target.botId == chatId
                is ChatTarget.Room -> target.roomId == chatId
            }
        }

    fun resetToRoster() {
        stack = listOf(Destination.Roster)
        origins = listOf(ChatOrigin.ENTRY)
    }

    /** A notification tap lands on the thread, with the roster behind it. */
    fun openThread(threadId: String) {
        val destination = Destination.Thread(threadId)
        stack = listOf(Destination.Roster, destination)
        origins = listOf(ChatOrigin.ENTRY, ChatOrigin.DESTINATION)
    }

    /**
     * A notification tap that Session has already resolved to a chat — roster
     * behind it, same shape as [openThread], addressed by the stable owner.
     */
    fun openFromNotification(chat: Chat) {
        val destination = Destination.Chat(chat.target)
        stack = listOf(Destination.Roster, destination)
        origins = listOf(ChatOrigin.ENTRY, ChatOrigin.DESTINATION)
    }

    /**
     * The fleet said who owns [threadId]: the entry stops being a thread, in
     * place, so back still leads where it did and the task remains pinned.
     *
     * Guarded on the entry still being that thread — the reader can leave while
     * the fleet is landing, and this must not re-address whatever they left to.
     */
    fun resolveThread(threadId: String, target: ChatTarget) {
        selectTask(Destination.Thread(threadId), target)
    }

    /**
     * Only an explicit successful action replaces the locally selected task.
     *
     * [origin] is for a deliberate picker/main-chat choice; resolving the owner
     * of a [Destination.Thread] keeps the existing destination origin so its
     * banner survives the address becoming concrete.
     */
    fun selectTask(
        from: Destination.Conversation,
        target: ChatTarget,
        origin: ChatOrigin? = null,
    ) {
        if (stack.last() != from) return
        val next = Destination.Chat(target)
        val resolvedOrigin = origin
            ?: if (from is Destination.Thread && currentOrigin == ChatOrigin.DESTINATION) {
                ChatOrigin.DESTINATION
            } else {
                ChatOrigin.PICKER
            }
        stack = stack.dropLast(1) + next
        origins = origins.dropLast(1) + resolvedOrigin
    }

    companion object {
        private const val ROSTER = "roster"
        private const val SETTINGS = "settings"
        private const val ROUTINES = "routines"
        private const val ROUTINES_BOT = "routines:"
        private const val TASKS = "tasks"
        private const val CONNECTED_APPS = "connected-apps"
        private const val VOICE = "voice"
        private const val THREAD = "thread:"
        private const val COMPUTER = "computer:"
        private const val OVERVIEW = "overview:"
        private const val BOT_MESSAGE = "botmessage:"
        private const val ROOM_MESSAGE = "roommessage:"
        private const val BOT_CHAT = "botchat:"
        private const val ROOM_CHAT = "roomchat:"
        private const val STACK_FORMAT = "stack:v2"
        private const val ORIGIN_ENTRY = "e"
        private const val ORIGIN_PICKER = "p"
        private const val ORIGIN_DESTINATION = "d"

        fun encode(stack: List<Destination>): List<String> = stack.map(::encodeDestination)

        private fun encodeDestination(it: Destination): String = when (it) {
            Destination.Roster -> ROSTER
            Destination.Settings -> SETTINGS
            is Destination.Routines -> it.botId?.let { id -> ROUTINES_BOT + id } ?: ROUTINES
            Destination.Tasks -> TASKS
            Destination.ConnectedApps -> CONNECTED_APPS
            Destination.Voice -> VOICE
            is Destination.Thread -> THREAD + it.threadId
            is Destination.Computer -> COMPUTER + it.botId
            is Destination.Overview -> OVERVIEW + it.botId
            is Destination.Chat -> when (val target = it.target) {
                is ChatTarget.Bot -> it.messageId?.let { id -> BOT_MESSAGE + join(target.botId, join(target.threadId, id)) }
                    ?: (BOT_CHAT + join(target.botId, target.threadId))
                is ChatTarget.Room -> it.messageId?.let { id -> ROOM_MESSAGE + join(target.roomId, join(target.threadId, id)) }
                    ?: (ROOM_CHAT + join(target.roomId, target.threadId))
            }
        }

        fun decode(raw: List<String>): List<Destination> = raw.mapNotNull(::decodeDestination)

        private fun decodeDestination(it: String): Destination? = when {
            it == ROSTER -> Destination.Roster
            it == SETTINGS -> Destination.Settings
            it == ROUTINES -> Destination.Routines()
            it.startsWith(ROUTINES_BOT) -> Destination.Routines(it.removePrefix(ROUTINES_BOT).ifEmpty { null })
            it == TASKS -> Destination.Tasks
            it == CONNECTED_APPS -> Destination.ConnectedApps
            it == VOICE -> Destination.Voice
            it.startsWith(THREAD) -> Destination.Thread(it.removePrefix(THREAD))
            it.startsWith(COMPUTER) -> Destination.Computer(it.removePrefix(COMPUTER))
            it.startsWith(OVERVIEW) -> Destination.Overview(it.removePrefix(OVERVIEW))
            it.startsWith(BOT_MESSAGE) -> split(it.removePrefix(BOT_MESSAGE))?.let { (owner, rest) ->
                split(rest)?.let { (thread, message) -> Destination.Chat(ChatTarget.Bot(owner, thread), message) }
            }
            it.startsWith(ROOM_MESSAGE) -> split(it.removePrefix(ROOM_MESSAGE))?.let { (owner, rest) ->
                split(rest)?.let { (thread, message) -> Destination.Chat(ChatTarget.Room(owner, thread), message) }
            }
            it.startsWith(BOT_CHAT) -> split(it.removePrefix(BOT_CHAT))
                ?.let { (owner, thread) -> Destination.Chat(ChatTarget.Bot(owner, thread)) }
            it.startsWith(ROOM_CHAT) -> split(it.removePrefix(ROOM_CHAT))
                ?.let { (owner, thread) -> Destination.Chat(ChatTarget.Room(owner, thread)) }
            else -> null
        }

        private fun originCode(origin: ChatOrigin): String = when (origin) {
            ChatOrigin.ENTRY -> ORIGIN_ENTRY
            ChatOrigin.PICKER -> ORIGIN_PICKER
            ChatOrigin.DESTINATION -> ORIGIN_DESTINATION
        }

        private fun originFromCode(code: String): ChatOrigin? = when (code) {
            ORIGIN_ENTRY -> ChatOrigin.ENTRY
            ORIGIN_PICKER -> ChatOrigin.PICKER
            ORIGIN_DESTINATION -> ChatOrigin.DESTINATION
            else -> null
        }

        private fun encodeWithOrigins(
            stack: List<Destination>,
            origins: List<ChatOrigin>,
        ): List<String> = listOf(STACK_FORMAT) + stack.mapIndexed { index, destination ->
            val origin = origins.getOrElse(index) { ChatOrigin.ENTRY }
            "${originCode(origin)}:${encodeDestination(destination)}"
        }

        private fun decodeWithOrigins(
            entries: List<String>,
        ): Pair<List<Destination>, List<ChatOrigin>> {
            val destinations = mutableListOf<Destination>()
            val origins = mutableListOf<ChatOrigin>()
            entries.forEach { entry ->
                val mark = entry.indexOf(':')
                if (mark <= 0) return@forEach
                val origin = originFromCode(entry.substring(0, mark)) ?: return@forEach
                val destination = decodeDestination(entry.substring(mark + 1)) ?: return@forEach
                destinations += destination
                origins += origin
            }
            return destinations to origins
        }

        private fun alignOrigins(
            stack: List<Destination>,
            origins: List<ChatOrigin>,
        ): List<ChatOrigin> = stack.indices.map { index ->
            origins.getOrElse(index) { ChatOrigin.ENTRY }
        }

        /**
         * Two ids in one string. Length-prefixed rather than separated, because
         * the harness's ids are opaque and a chosen separator is a guess about
         * what they cannot contain.
         */
        private fun join(owner: String, threadId: String): String =
            "${owner.length}:$owner$threadId"

        private fun split(raw: String): Pair<String, String>? {
            val mark = raw.indexOf(':')
            if (mark <= 0) return null
            val length = raw.substring(0, mark).toIntOrNull() ?: return null
            val start = mark + 1
            if (length < 0 || start + length > raw.length) return null
            return raw.substring(start, start + length) to raw.substring(start + length)
        }

        /**
         * First entry of a bonded save. Carrying the generation inside the
         * saved value — not only as a [rememberSaveable] input — is what lets
         * a restore from a previous bond be recognised and rejected: after
         * recreation the registry key is still call position, so inputs alone
         * cannot compare against a generation that was never written.
         */
        private const val BOND_MARKER = "bond:"

        /**
         * Saver keyed to [bondGeneration]. Restoring a value whose saved
         * generation differs (or that has no marker) returns null so
         * [rememberSaveable] runs its init and the next bond starts on roster.
         */
        fun saver(bondGeneration: Int): Saver<CompanionNavigator, List<String>> = Saver(
            save = { encodeWithBond(it.stack, bondGeneration, it.origins) },
            restore = { restoreForGeneration(it, bondGeneration) },
        )

        /**
         * Pure restore path for JVM tests: returns null when [raw] was saved
         * under a different bond generation (or is not a bonded save).
         */
        fun restoreForGeneration(raw: List<String>, expectedGeneration: Int): CompanionNavigator? {
            val header = raw.firstOrNull() ?: return null
            if (!header.startsWith(BOND_MARKER)) return null
            val saved = header.removePrefix(BOND_MARKER).toIntOrNull() ?: return null
            if (saved != expectedGeneration) return null
            val body = raw.drop(1)
            if (body.firstOrNull() != STACK_FORMAT) return CompanionNavigator(decode(body))
            val (destinations, origins) = decodeWithOrigins(body.drop(1))
            return CompanionNavigator(destinations).also {
                it.origins = alignOrigins(it.stack, origins)
            }
        }

        /** Encode a stack together with the bond generation that owns it. */
        fun encodeWithBond(
            stack: List<Destination>,
            bondGeneration: Int,
            origins: List<ChatOrigin> = List(stack.size) { ChatOrigin.ENTRY },
        ): List<String> = listOf(BOND_MARKER + bondGeneration) + encodeWithOrigins(stack, origins)
    }
}

/**
 * @param bondGeneration bumped whenever the bond is left ([NotificationTapCoordinator.leavesBond]).
 *   Written into the saver value and passed as a [rememberSaveable] input: a
 *   configuration change that captured `Roster → Chat` while Unauthorized /
 *   Unpaired was landing cannot materialise that chat after sign-out → pair
 *   again (§6 / single computer), because restore rejects a mismatched
 *   generation.
 */
@Composable
fun rememberCompanionNavigator(bondGeneration: Int = 0): CompanionNavigator =
    rememberSaveable(bondGeneration, saver = CompanionNavigator.saver(bondGeneration)) {
        CompanionNavigator()
    }
