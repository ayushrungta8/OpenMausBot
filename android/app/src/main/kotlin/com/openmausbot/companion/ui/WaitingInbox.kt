package com.openmausbot.companion.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.InboxView
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.delay

internal val LocalWaitingInbox = staticCompositionLocalOf<WaitingInbox?> { null }

internal class WaitingInbox {
    var view by mutableStateOf<InboxView?>(null)
    private var revision = 0

    suspend fun refresh(session: Session) {
        val startedAt = revision
        val response = session.loadInbox()
        if (startedAt == revision) view = response
    }

    suspend fun dismiss(session: Session, id: String) {
        val response = session.dismissInboxAsk(id) ?: return
        revision += 1
        view = response
    }
}

@Composable
internal fun rememberWaitingInbox(session: Session, bondGeneration: Int): WaitingInbox {
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val state by session.state.collectAsState()
    val inbox = remember(session, connection?.id, bondGeneration) { WaitingInbox() }
    val waiting = remember(state.bots, state.rooms, state.messages, state.activeLeafIds, state.pendingEdits, inbox.view) {
        state.waitingInboxChanges(inbox.view)
    }
    val teamInboxStamp = remember(state.bots) {
        state.bots.flatMap { it.tasks.orEmpty() }.maxOfOrNull { it.inboxChangedAt ?: 0.0 }
    }
    LaunchedEffect(inbox, status, waiting, teamInboxStamp) {
        if (status != Session.Status.Live) {
            inbox.view = null
            return@LaunchedEffect
        }
        delay(150)
        inbox.refresh(session)
    }
    return inbox
}

private fun CompanionState.waitingInboxChanges(view: InboxView?): Map<String, List<Message>> {
    val threads = buildSet {
        for (bot in bots) {
            if (bot.hidden == true) continue
            if (bot.activity == "waiting-on-you") add(bot.threadId)
            bot.tasks.orEmpty().filter { it.activity == "waiting-on-you" }.forEach { add(it.threadId) }
        }
        for (room in rooms) {
            room.tasks.orEmpty().filter { it.activity == "waiting-on-you" }.forEach { add(it.threadId) }
        }
        pendingApprovals.forEach { add(it.threadId) }
        view?.rows.orEmpty().filter { it.kind == "ask" && it.tab == "needs-you" }
            .mapNotNullTo(this) { it.origin?.threadId }
    }
    return threads.associateWith(::visibleTranscript)
}

internal data class RoutineQuestion(val id: String, val text: String, val source: String?)

internal fun List<Message>.routineQuestion(now: Long = System.currentTimeMillis()): RoutineQuestion? {
    val settled = mutableSetOf<String>()
    for (message in asReversed()) {
        if (message.at < now - 7 * 24 * 60 * 60_000L || message.isPersonReply()) return null
        val routine = message.automation ?: continue
        if (message.role != Message.Role.BOT || message.kind != Message.Kind.TEXT || routine.copyOf != null) continue
        if (routine.needsYou != true) {
            settled += routine.routineId
        } else if (routine.routineId !in settled) {
            val question = routine.question?.takeIf(String::isNotBlank)
                ?: message.text.orEmpty().trim().split(Regex("\\n\\s*\\n")).last()
            return RoutineQuestion(message.id, question, routine.name.takeIf(String::isNotBlank))
        }
    }
    return null
}

internal fun Message.isPersonReply(): Boolean =
    role == Message.Role.USER && automated != true && peerAsk == null && relayed != true && via != "api"

internal fun CompanionState.isAttentionThread(chat: Chat): Boolean {
    val task = when (chat) {
        is Chat.BotChat -> chat.bot.tasks?.find { it.threadId == chat.threadId }
        is Chat.RoomChat -> chat.room.tasks?.find { it.threadId == chat.threadId }
    }
    return task?.closedBy == null && task?.archivedAt == null
}

internal fun CompanionState.roomWaitThreads(): Sequence<String> = rooms.asSequence()
    .flatMap { room -> room.tasks.orEmpty().asSequence() }
    .filter { it.activity == "waiting-on-you" && it.closedBy == null && it.archivedAt == null }
    .map(BotTask::threadId)

internal suspend fun Session.openUpdateChat(chat: Chat): Chat? {
    if (chat !is Chat.RoomChat) return chat
    val room = state.value.roomOwningTask(chat.threadId) ?: return null
    if (room.threadId == chat.threadId) return Chat.RoomChat(room)
    val task = room.tasks.orEmpty().find { it.threadId == chat.threadId } ?: return null
    return switchTask(task, room)?.takeIf { it.threadId == chat.threadId }?.let(Chat::RoomChat)
}
