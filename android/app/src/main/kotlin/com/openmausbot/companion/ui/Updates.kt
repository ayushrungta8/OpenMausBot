package com.openmausbot.companion.ui

import androidx.compose.runtime.Immutable
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.InboxRow
import com.openmausbot.companion.core.InboxView
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.OptionCard
import com.openmausbot.companion.core.PendingApproval
import com.openmausbot.companion.core.forTask
import com.openmausbot.companion.core.takeLastCharacters
import com.openmausbot.companion.core.visibleTasks

/**
 * What the Updates pill shows: only the chats doing something — the port of
 * `ios/App/Updates.swift`.
 *
 * Three kinds, in the order a person cares about them — a bot that has stopped
 * and needs an answer, a bot mid-turn, and a bot that finished with something you
 * have not read. A bot that is idle and read is not an update and never appears
 * here; that is what the roster below is for.
 */
internal enum class UpdateKind { NEEDS_YOU, WORKING, TO_REVIEW }

@Immutable
internal data class ChatUpdate(
    val chat: Chat,
    val kind: UpdateKind,
    /** One line under the name — the question, what it is doing, or what it said. */
    val line: String,
    /** The card to answer, when [kind] is [UpdateKind.NEEDS_YOU]. */
    val card: OptionCard? = null,
    val queued: Boolean = false,
    val messageId: String? = null,
    val inboxId: String? = null,
    val sourceName: String = chat.name,
    val routineName: String? = null,
    val routineQuestion: Boolean = false,
    val waitLabel: String? = null,
) {
    val id: String get() = chat.conversationId
    private val namedThread: String?
        get() = chat.threadTitle.takeUnless {
            it.equals("Main chat", ignoreCase = true) || it.equals("Main thread", ignoreCase = true) ||
                it == "Untitled thread" || it == "Conversation"
        }
    val displayTitle: String get() = namedThread ?: chat.name
    val attentionSource: String
        get() = listOfNotNull(sourceName, routineName ?: namedThread, waitLabel.takeUnless { routineQuestion })
            .distinct().joinToString(" · ")
    val sheetSource: String
        get() = listOfNotNull(sourceName, routineName).distinct().filterNot { it == displayTitle }.joinToString(" · ")
}

internal val CompanionState.updates: List<ChatUpdate>
    get() = updates(pendingApprovals)

/**
 * The same derivation for a caller that already holds the pending approvals.
 * [CompanionState.pendingApprovals] walks every thread's visible transcript, and
 * the roster reads it for its own rows on the frame it draws the pill.
 */
internal fun CompanionState.updates(pending: List<PendingApproval>, inbox: InboxView? = null): List<ChatUpdate> {
    val out = mutableListOf<ChatUpdate>()
    val seen = mutableSetOf<String>()

    inbox?.rows.orEmpty().sortedByDescending { it.at }.forEach { row ->
        val threadId = row.origin?.threadId ?: return@forEach
        val chat = ThreadResolution.chatOrNull(this, threadId) ?: return@forEach
        val update = inboxUpdate(chat, row, inbox?.botId != null) ?: return@forEach
        if (seen.add(chat.conversationId)) out += update
    }

    for (approval in pending) {
        val chat = ThreadResolution.chatOrNull(this, approval.threadId) ?: continue
        if (!isAttentionThread(chat)) continue
        val card = approval.message.card ?: continue
        if (inbox != null && !(card.isPermission && chat.busy)) continue
        if (!seen.add(chat.conversationId)) continue
        out += ChatUpdate(
            chat, UpdateKind.NEEDS_YOU, card.subtitle, card,
            messageId = approval.message.id, waitLabel = card.waitLabel(),
        )
    }

    for (bot in bots) {
        if (bot.hidden == true) continue
        // Old desktops expose only the selected conversation. New desktops
        // expose each task's own runtime flags, including active siblings.
        val conversations = if (bot.tasks == null) listOf(bot)
            else bot.visibleTasks.mapNotNull { bot.forTask(it.threadId) }
        for (conversation in conversations) {
            val chat = Chat.BotChat(conversation)
            if (!seen.add(chat.conversationId)) continue
            val held = pendingQueued[conversation.threadId]?.size ?: 0
            when {
                conversation.activity == "waiting-on-you" && isAttentionThread(chat) ->
                    waitingUpdate(chat, inbox)?.let(out::add)
                held > 0 ->
                    out += ChatUpdate(
                        chat, UpdateKind.WORKING,
                        if (held == 1) "Queued — waiting for an available slot" else "$held messages queued",
                        queued = true,
                    )
                conversation.busy == true ->
                    out += ChatUpdate(chat, UpdateKind.WORKING, workingLine(chat.threadId))
                conversation.unread ->
                    out += ChatUpdate(chat, UpdateKind.TO_REVIEW, lastLine(chat.threadId))
            }
        }
    }

    for (threadId in roomWaitThreads()) {
        val chat = ThreadResolution.chatOrNull(this, threadId) ?: continue
        if (seen.add(chat.conversationId)) waitingUpdate(chat, inbox)?.let(out::add)
    }

    for (room in rooms) {
        val chat = Chat.RoomChat(room)
        if (chat.conversationId in seen) continue
        val held = pendingQueued[room.threadId]?.size ?: 0
        when {
            held > 0 -> out += ChatUpdate(
                chat, UpdateKind.WORKING,
                if (held == 1) "Queued — waiting for an available slot" else "$held messages queued",
                queued = true,
            )
            room.busyBotId != null -> out += ChatUpdate(chat, UpdateKind.WORKING, workingLine(room.threadId))
            room.unread -> out += ChatUpdate(chat, UpdateKind.TO_REVIEW, lastLine(room.threadId))
        }
    }

    // Stable, so what each pass appended survives the grouping: approvals newest
    // first, then bots and rooms in fleet order.
    return out.sortedBy(ChatUpdate::kind)
}

internal fun CompanionState.waitingQuestion(chat: Chat, inbox: InboxView?): ChatUpdate? {
    if (inbox != null) {
        return inbox.rows.asSequence()
            .filter { it.origin?.threadId == chat.threadId }
            .mapNotNull { inboxUpdate(chat, it, inbox.botId != null) }
            .firstOrNull { it.routineQuestion }
    }
    val waiting = when (chat) {
        is Chat.BotChat -> chat.bot.activity == "waiting-on-you"
        is Chat.RoomChat -> chat.room.tasks.orEmpty().any {
            it.threadId == chat.threadId && it.activity == "waiting-on-you"
        }
    }
    return if (waiting && isAttentionThread(chat)) waitingUpdate(chat, inbox)?.takeIf { it.routineQuestion } else null
}

private fun CompanionState.inboxUpdate(chat: Chat, row: InboxRow, team: Boolean): ChatUpdate? {
    val origin = row.origin ?: return null
    val messageId = origin.messageId ?: return null
    if (row.kind != "ask" || row.tab != "needs-you" || !isAttentionThread(chat)) return null
    if (origin.groupId != null && (chat as? Chat.RoomChat)?.room?.id != origin.groupId) return null
    if (chat is Chat.BotChat && chat.bot.id != origin.botId) return null
    val transcript = visibleTranscript(chat.threadId)
    val message = transcript.firstOrNull { it.id == messageId }
    val isRoutine = !team && row.card == null && row.secret == null && row.signIn == null && row.connector == null
    if (isRoutine && (message != null && transcript.routineQuestion()?.id != messageId ||
            transcript.any { it.at > row.at && it.isPersonReply() })) return null
    if (message == null && this.transcript(chat.threadId).any { it.id == messageId }) return null
    val card = row.card
    if (card != null && (!card.isPending || message != null && message.card?.isPending != true)) return null
    return ChatUpdate(
        chat, UpdateKind.NEEDS_YOU, row.text.ifBlank { row.card?.title ?: "Waiting on you" }, row.card,
        messageId = messageId,
        inboxId = row.id,
        sourceName = row.from.name.ifBlank { chat.name },
        routineName = message?.automation?.name?.takeIf(String::isNotBlank),
        routineQuestion = isRoutine,
        waitLabel = when {
            isRoutine -> "Question"
            row.secret != null -> "Password"
            row.signIn != null -> "Sign-in"
            row.connector != null -> "Connection"
            else -> row.card?.waitLabel()
        },
    )
}

private fun OptionCard.waitLabel(): String =
    when {
        skillRequest != null -> "Skill review"
        isPermission && questionRequest == null -> "Approval"
        else -> "Question"
    }

private fun CompanionState.waitingUpdate(chat: Chat, inbox: InboxView?): ChatUpdate? {
    if (inbox != null) return null
    val transcript = visibleTranscript(chat.threadId)
    val question = transcript.routineQuestion()
    if (question != null) {
        return ChatUpdate(
            chat, UpdateKind.NEEDS_YOU, question.text.ifBlank { "Waiting for your reply" },
            messageId = question.id, routineName = question.source,
            routineQuestion = true, waitLabel = "Question",
        )
    }
    val previousQuestion = transcript.lastOrNull {
        val routine = it.automation
        it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && routine?.copyOf == null &&
            (routine?.question != null || routine?.needsYou == true)
    }
    if (previousQuestion != null) return null
    return ChatUpdate(chat, UpdateKind.NEEDS_YOU, "Waiting on you")
}

private fun CompanionState.workingLine(threadId: String): String {
    val live = streaming[threadId]
    if (!live.isNullOrEmpty()) return live.takeLastCharacters(STREAM_TAIL).replace('\n', ' ')
    val last = visibleTranscript(threadId).lastOrNull()
    if (last?.kind == Message.Kind.ACTIVITY) last.tool?.let { return it.name }
    return WORKING_LINE
}

private fun CompanionState.lastLine(threadId: String): String {
    val last = visibleTranscript(threadId).lastOrNull() ?: return ""
    return when (last.kind) {
        Message.Kind.TEXT, Message.Kind.WIDGET, Message.Kind.UNKNOWN -> last.text.orEmpty()
        Message.Kind.OPTIONS -> last.card?.title.orEmpty()
        Message.Kind.ACTIVITY -> last.tool?.name.orEmpty()
        Message.Kind.SCREEN -> "Screenshot"
        Message.Kind.DIGEST -> ""
        Message.Kind.COMPACTION -> last.compaction?.chipText ?: last.text.orEmpty()
    }
}

/** How much of a streaming turn the working line carries. */
private const val STREAM_TAIL = 120

private const val WORKING_LINE = "Working…"

/**
 * The words the pill and the sheet put around a derivation, kept out of the
 * composables so they can be pinned without a device.
 */
internal object UpdatesSummary {
    /** At most this many faces stack in the pill. */
    const val MASCOTS = 3

    const val EMPTY_TITLE = "Nothing needs you"
    const val EMPTY_DESCRIPTION =
        "When a bot stops for an answer, is mid-task, or finishes something, it shows up here."

    /** The pill's first line: who, and what they are doing about it. */
    fun headline(updates: List<ChatUpdate>): String {
        val first = updates.firstOrNull() ?: return "All quiet"
        return when (first.kind) {
            UpdateKind.NEEDS_YOU -> "${first.chat.name} needs you"
            UpdateKind.WORKING -> "${first.chat.name} is working"
            UpdateKind.TO_REVIEW -> "${first.chat.name} has an update"
        }
    }

    /**
     * The pill's second line: the one update's own line while it is alone, and
     * how many others there are once it is not.
     */
    fun subline(updates: List<ChatUpdate>): String {
        val first = updates.firstOrNull() ?: return "Nothing needs you"
        val rest = updates.size - 1
        if (rest == 0) return first.line.ifEmpty { " " }
        return if (rest == 1) "1 more update" else "$rest more updates"
    }

    /** The sheet's header, beside the title. */
    fun count(updates: List<ChatUpdate>): String =
        when (updates.size) {
            0 -> "All quiet"
            1 -> "1 update"
            else -> "${updates.size} updates"
        }

    fun section(kind: UpdateKind): String = when (kind) {
        UpdateKind.NEEDS_YOU -> "Needs you"
        UpdateKind.WORKING -> "Working"
        UpdateKind.TO_REVIEW -> "To review"
    }

    /**
     * The heading as the sheet draws it. Uppercased by the invariant rules, which
     * is what Swift's `uppercased()` does — a reader in `tr-TR` must still read
     * WORKING and not WORKİNG.
     */
    fun sectionLabel(kind: UpdateKind): String = section(kind).uppercase()
}
