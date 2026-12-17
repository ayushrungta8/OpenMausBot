package com.openmausbot.companion.ui

import android.view.KeyCharacterMap
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openmausbot.companion.R
import com.openmausbot.companion.core.AttachmentPolicy
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatMode
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.ConversationRouting
import com.openmausbot.companion.core.LocalMessageLink
import com.openmausbot.companion.core.PendingMessageAttachment
import com.openmausbot.companion.core.QueuedSend
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.Dictation
import com.openmausbot.companion.core.DisplayedMessageAttachment
import com.openmausbot.companion.core.DownloadedFile
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.QuoteReturnState
import com.openmausbot.companion.core.ThreadRef
import com.openmausbot.companion.core.TranscriptRow
import com.openmausbot.companion.core.target
import com.openmausbot.companion.core.transcriptRows
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One conversation: the transcript, the approval cards, and the composer — the
 * port of `ios/App/ChatView.swift`.
 *
 * The transcript is whatever the harness folded — settled text, tool chips,
 * option cards, screenshots. This renders those and nothing else; it does not
 * re-derive anything from provider events, because the server already did that
 * and having two folds is how two clients start disagreeing.
 *
 * The chrome floats: back and the bot's computer on a strip that fades into the
 * transcript, the bot's face and name over it, and the composer below. Everything
 * else scrolls underneath, which is what makes the conversation the screen.
 */
@Composable
fun ChatScreen(
    destination: Destination.Conversation,
    onResolved: (ChatTarget) -> Unit,
    onBack: () -> Unit,
    onOpenComputer: (String) -> Unit,
    onOpenOverview: (String) -> Unit,
    /**
     * True while this conversation is still on the navigator stack (including
     * under Computer). Used on dispose to keep the in-memory draft across a
     * push and drop it after a pop that removed the chat.
     */
    retainsDraft: (chatId: String) -> Boolean = { false },
    /** An "Opened thread" chip pointing at another bot pushes that chat. */
    onOpenChat: (Chat) -> Unit = {},
    /** An "Opened thread" chip pointing at this bot switches to that thread as a destination. */
    onSelectDestination: (ChatTarget) -> Unit = onResolved,
    /** How this chat was reached; explicit destinations show a return-to-main banner. */
    origin: ChatOrigin = ChatOrigin.ENTRY,
    /** Bot settings → Routines for the given bot. */
    onOpenRoutines: (String) -> Unit = {},
    /** Switches the open destination to the bot's main chat. */
    onReturnToMain: (ChatTarget) -> Unit = {},
) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()

    // A notification tap at a cold start arrives before the fleet is hydrated,
    // and so does a navigation stack restored after the process was killed: wait
    // for it rather than concluding the chat is gone and bouncing back to the
    // roster, which would make the tap open nothing.
    val resolution = remember(state, destination) {
        ThreadResolution.resolve(state, destination)
    }
    when (resolution) {
        ThreadResolution.Result.Waiting -> OpeningThread(onBack)
        ThreadResolution.Result.Gone -> LaunchedEffect(destination) { onBack() }
        // The live chat record, so busy/unread stay current as frames land.
        is ThreadResolution.Result.Open -> {
            // Resolve the owner without changing the task named by the destination.
            val resolved = (destination as? Destination.Thread)?.let { resolution.chat.target }
            LaunchedEffect(resolved) { if (resolved != null) onResolved(resolved) }
            LoadedChat(
                resolution.chat,
                state,
                onBack,
                onOpenComputer,
                onOpenOverview,
                retainsDraft,
                onResolved,
                onOpenChat,
                onSelectDestination,
                origin,
                onOpenRoutines,
                onReturnToMain,
                (destination as? Destination.Chat)?.messageId,
            )
        }
    }
}

/** The transcript is on its way. Leaving is still possible while it is. */
@Composable
private fun OpeningThread(onBack: () -> Unit) {
    val palette = studioPalette()
    Column(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatBackButton(unreadElsewhere = 0, onBack = onBack)
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = palette.sub,
            )
        }
    }
}

@Composable
private fun LoadedChat(
    chat: Chat,
    state: CompanionState,
    onBack: () -> Unit,
    onOpenComputer: (String) -> Unit,
    onOpenOverview: (String) -> Unit,
    retainsDraft: (chatId: String) -> Boolean,
    onSelectTask: (ChatTarget) -> Unit,
    onOpenChat: (Chat) -> Unit,
    onSelectDestination: (ChatTarget) -> Unit,
    origin: ChatOrigin,
    onOpenRoutines: (String) -> Unit,
    onReturnToMain: (ChatTarget) -> Unit,
    attentionMessageId: String?,
) {
    // This screen's selected task, independent of the desktop's selection.
    val threadId = chat.threadId
    val chatId = chat.id
    val draftKey = chat.threadId
    val environment = LocalCompanion.current
    val session = environment.session
    val savedChat by session.showingSavedChats.collectAsState()
    val suggestionsEnabled by session.suggestedRepliesEnabled.collectAsState()
    val connection by session.connection.collectAsState()
    val chatModeFlow = remember(environment.chatPreferences, connection?.id, chatId) {
        environment.chatPreferences.chatModeFlow(connection?.id, chatId)
    }
    val chatMode by chatModeFlow.collectAsState()
    val dictation = environment.dictation
    val chatDrafts = environment.chatDrafts
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var threadOpenJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(threadId) {
        onDispose {
            threadOpenJob?.cancel()
            session.closeQuotePreview()
        }
    }
    LaunchedEffect(threadId) { session.closeQuotePreview() }
    val lifecycleOwner = LocalLifecycleOwner.current
    // Words this computer is holding until the running turn settles.
    val queuedSends = state.pendingQueued[threadId].orEmpty()
    val steeringInstanceIds by session.steeringInstanceIds.collectAsState()
    // Whether this bot's engine can take a message INTO the running turn.
    // Unknown reads as false, which is the promise that is always safe to
    // make: the message will be sent, just not necessarily right now.
    val steerTarget = (chat as? Chat.BotChat)?.bot
    val engineCanSteer = steerTarget?.modelSelection?.instanceId
        ?.let { it in steeringInstanceIds }
        ?: false
    // A Steer is in flight. Cleared when the queue drains or the turn ends,
    // whichever the engine gets to first — and after twenty seconds even if
    // neither frame ever arrives, because a control that spins for ever is
    // worse than one that admits it does not know.
    var steering by remember(threadId) { mutableStateOf(false) }
    LaunchedEffect(queuedSends.size, chat.busy) {
        if (queuedSends.isEmpty() || !chat.busy) steering = false
    }
    LaunchedEffect(steering) {
        if (steering) {
            delay(20_000)
            steering = false
        }
    }
    val steerNow: (() -> Unit)? = steerTarget?.let { target ->
        {
            haptics.play(HapticCue.SELECT)
            dictation.stop()
            steering = true
            scope.launch { session.interrupt(target) }
        }
    }
    var showingTasks by remember { mutableStateOf(false) }
    var showingShare by remember(threadId) { mutableStateOf(false) }
    var creatingThread by remember(chatId) { mutableStateOf(false) }
    // Saveable: the profile form is a form, and a rotation must not throw away
    // what was typed into it — the sheet has to come back for that to matter.
    var showingProfile by rememberSaveable { mutableStateOf(false) }
    var showingPlus by remember(threadId) { mutableStateOf(false) }
    // The bot on the line. Not saveable: a call does not survive a rotation's
    // teardown of the audio session any better than a phone call would.
    var showingCall by remember(threadId) { mutableStateOf(false) }
    var showingLiveCall by remember(threadId) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val attachmentDraft = remember(draftKey, chatDrafts) {
        chatDrafts.register(chatId, draftKey)
        chatDrafts.attachments(draftKey)
    }
    val attachments = attachmentDraft.items
    var preparingAttachments by attachmentDraft.preparing
    var sendingMessage by attachmentDraft.sending
    var attachmentError by attachmentDraft.error
    // A notification can change owners while the system picker is open.
    // Its result still belongs to the draft that launched it.
    var pickerDraft by remember { mutableStateOf(attachmentDraft) }
    // A bot-linked file on its way from the computer, and where it landed.
    var openingFileName by remember(threadId) { mutableStateOf<String?>(null) }
    var fileOpenError by remember(threadId) { mutableStateOf<String?>(null) }
    var sendError by remember(threadId) { mutableStateOf<String?>(null) }
    var filePreview by remember(threadId) { mutableStateOf<FilePreviewItem?>(null) }
    var fileDownloadJob by remember(threadId) { mutableStateOf<Job?>(null) }
    val filePreviews = remember(context) { FilePreviews(context) }
    DisposableEffect(filePreviews) {
        onDispose {
            fileDownloadJob?.cancel()
            filePreviews.clear()
        }
    }
    DisposableEffect(filePreviews, threadId) {
        onDispose {
            // LoadedChat follows the bot when its task changes. Invalidate the
            // old request and its published preview as one lifecycle step; a
            // late completion can no longer write into the next task's UI.
            filePreviews.invalidateCurrent()
            fileDownloadJob?.cancel()
        }
    }
    val canAddAttachment = AttachmentImportRules.canAdd(attachments.size, preparingAttachments, sendingMessage)

    suspend fun importInto(target: ChatDraftHolder.Attachments, count: Int, read: suspend (Int, Int) -> PendingMessageAttachment) {
        if (target.preparing.value || target.sending.value) return
        val existing = target.items.toList()
        if (count > AttachmentPolicy.MAXIMUM_ITEMS - existing.size) {
            target.error.value = AttachmentImportRules.TOO_MANY
            return
        }
        target.preparing.value = true
        target.error.value = null
        try {
            val imported = mutableListOf<PendingMessageAttachment>()
            for (index in 0 until count) {
                val remaining = AttachmentImportRules.remainingBytes(existing + imported)
                val candidate = withContext(Dispatchers.IO) { read(index, remaining) }
                AttachmentPolicy.validate(existing + imported + candidate)
                imported += candidate
            }
            target.items += imported
            haptics.play(HapticCue.SELECT)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            target.error.value = error.message ?: "Couldn't add that attachment."
        } finally {
            target.preparing.value = false
        }
    }

    val pickPhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AttachmentPolicy.MAXIMUM_ITEMS),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val target = pickerDraft
        scope.launch {
            importInto(target, uris.size) { index, remaining ->
                AttachmentImport.readPhoto(context.contentResolver, uris[index], index, uris.size, remaining)
            }
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val target = pickerDraft
        scope.launch {
            importInto(target, uris.size) { index, remaining ->
                AttachmentImport.readDocument(context.contentResolver, uris[index], remaining)
            }
        }
    }

    /** Every computer-local attachment takes the authenticated message-file route. */
    fun openFile(
        path: String,
        message: Message,
        prepared: DownloadedFile? = null,
        preferredName: String? = null,
        cacheResult: Boolean = false,
    ) {
        val requestGeneration = filePreviews.beginRequest()
        val requestedThreadId = threadId
        fileDownloadJob?.cancel()
        fileOpenError = null
        openingFileName = preferredName ?: prepared?.filename ?: FilePreviewRules.nameForOpening(path)
        fileDownloadJob = scope.launch {
            val fetched = prepared ?: session.downloadFile(
                requestedThreadId,
                message.id,
                path,
                cacheResult = cacheResult,
            )
            if (!filePreviews.isCurrent(requestGeneration)) return@launch
            openingFileName = null
            if (fetched == null) {
                fileOpenError = session.actionError ?: "Couldn't open that file. Try again."
                session.actionError = null
                return@launch
            }
            val item = try {
                // The tag's display name labels the card only. Materialising
                // and sharing must use the canonical Content-Disposition name
                // returned by the scoped download route.
                withContext(Dispatchers.IO) { filePreviews.store(fetched, requestGeneration) }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Throwable) {
                if (!filePreviews.isCurrent(requestGeneration)) return@launch
                fileOpenError = "The downloaded file couldn't be previewed."
                return@launch
            } ?: return@launch
            if (!filePreviews.isCurrent(requestGeneration)) return@launch
            filePreview = item
        }
    }

    // A tapped link in a bot reply: the web goes to the system, a desktop path
    // comes back through the computer, anything else is refused out loud.
    fun openLink(url: String, message: Message) {
        when (val target = LocalMessageLink.resolve(url)) {
            is LocalMessageLink.Web -> runCatching { uriHandler.openUri(target.url) }
                .onFailure { fileOpenError = "This link can't be opened on this phone." }
            is LocalMessageLink.DesktopFile -> openFile(target.path, message)
            null -> fileOpenError = "This link can't be opened securely."
        }
    }

    fun openAttachment(
        attachment: DisplayedMessageAttachment,
        message: Message,
        downloaded: DownloadedFile?,
    ) = openFile(
        attachment.path,
        message,
        downloaded,
        preferredName = attachment.name,
        cacheResult = true,
    )

    // A chip that opened a thread on this bot switches this screen in place,
    // the way a thread row does; one that opened a thread on a teammate pushes
    // that chat.
    fun openThread(ref: ThreadRef) {
        threadOpenJob?.cancel()
        threadOpenJob = scope.launch {
            val bot = session.openThread(ref) ?: return@launch
            if (bot.id == chatId) {
                onSelectDestination(ChatTarget.Bot(bot.id, bot.threadId))
            } else {
                onOpenChat(Chat.BotChat(bot))
            }
        }
    }
    val focusedMessageId by session.focusedMessageId.collectAsState()
    val quotePreview by session.quotePreview.collectAsState()

    val dictationListening by dictation.isListening.collectAsState()
    val dictationStarting by dictation.isStarting.collectAsState()
    val dictationError by dictation.error.collectAsState()
    val dictationLocked = dictationListening || dictationStarting

    val rawTranscript = remember(state, threadId) { state.visibleTranscript(threadId) }
    val inbox = LocalWaitingInbox.current
    val inboxView = inbox?.view
    val waitingQuestion = remember(rawTranscript, state.activeLeafIds[threadId], inboxView, chat) {
        state.waitingQuestion(chat, inboxView)
    }
    val composerFocus = remember(threadId) { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var highlighting by remember(threadId) { mutableStateOf<String?>(null) }
    var dismissing by remember(threadId, waitingQuestion?.inboxId) { mutableStateOf(false) }
    var missingAttention by remember(threadId, attentionMessageId) { mutableStateOf(false) }
    var openedAttention by rememberSaveable(threadId, attentionMessageId) { mutableStateOf(false) }

    suspend fun revealAttention(messageId: String) {
        missingAttention = !session.focusMessage(threadId, messageId)
        if (!missingAttention) highlighting = messageId
    }

    val highlightTarget = highlighting
    DisposableEffect(threadId, highlightTarget) {
        onDispose { highlightTarget?.let(session::consumeFocus) }
    }
    LaunchedEffect(highlighting) {
        if (highlighting != null) {
            delay(4_000)
            highlighting = null
        }
    }
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val quickReplies by environment.chatPreferences.quickReplies.collectAsState()
    // The source transcript stays intact for approvals, mascot state and
    // pagination. Only the rendered rows fold activity according to the local
    // preference, so changing the choice never mutates server state.
    val transcript = remember(rawTranscript, activityDetail) {
        transcriptRows(rawTranscript, activityDetail)
    }
    var expandedTurns by remember(threadId) { mutableStateOf(emptySet<String>()) }
    var revealedTurnMessageId by remember(threadId) { mutableStateOf<String?>(null) }
    val predictiveChips = remember(quickReplies) {
        quickReplies.map { PredictiveChip(title = it.title, prompt = it.prompt, icon = it.icon) }
    }
    val streaming = state.streaming[threadId]
    val reasoning = state.reasoning[threadId]
    // Stream, then reasoning, then the bare fact of being busy — the order in
    // `ChatView.swift`, and the reason it is a rule rather than three `if`s here.
    val tail = LiveTail.of(streaming = streaming, reasoning = reasoning, busy = chat.busy, detail = activityDetail)
    val liveText = streaming?.takeIf { tail == TranscriptTail.STREAM }
    val liveReasoning = reasoning?.takeIf { tail == TranscriptTail.REASONING }
    val hasMore = state.hasMore[threadId] == true
    // What stops the predictive chips from covering the one question on screen
    // that only a person can answer.
    val pendingApproval = remember(rawTranscript) {
        ComposerAccessories.hasPendingApproval(rawTranscript)
    }

    // One live composer per thread, including when an upload finishes after
    // switching away and back. Only typed text enters saved instance state;
    // dictation and attachments remain memory-only. Back clears this owner's
    // drafts, while a Computer push retains them.
    val heldOnEntry = remember(draftKey, chatDrafts) { chatDrafts.get(draftKey) }
    // Hoist the saver: building it inline in rememberSaveable reallocates the
    // Saver + both lambdas on every LoadedChat recomposition (partials included).
    val composerSaver = remember(draftKey, chatDrafts) {
        ChatComposerDraft.saver(draftKey, chatDrafts)
    }
    val composer = rememberSaveable(draftKey, chatDrafts, saver = composerSaver) {
        chatDrafts.composer(
            draftKey,
            initialSaveable = heldOnEntry?.typedSnapshot.orEmpty(),
        )
    }
    val draft = composer.text
    val suggestionExchange = remember(rawTranscript) { SuggestedReplies.lastExchange(rawTranscript) }
    var suggestedReplies by remember(threadId) { mutableStateOf<List<String>>(emptyList()) }
    var suggestionAskedFor by remember(threadId) { mutableStateOf<String?>(null) }
    var suggestionArmed by remember(threadId) { mutableStateOf(false) }
    LaunchedEffect(chat.busy) {
        if (chat.busy == true) suggestionArmed = true
    }
    LaunchedEffect(suggestionExchange?.replyId) {
        suggestedReplies = emptyList()
    }
    val suggestedReplyChips = if (SuggestedReplies.visible(
            enabled = suggestionsEnabled,
            botChat = chat is Chat.BotChat,
            exchange = suggestionExchange,
            draft = draft,
            hasAttachments = attachments.isNotEmpty(),
            busy = chat.busy == true,
            pendingApproval = pendingApproval,
        )
    ) {
        suggestedReplies
    } else {
        emptyList()
    }
    LaunchedEffect(threadId, suggestionExchange?.replyId, suggestionsEnabled, suggestionArmed, chat.busy, pendingApproval, draft.isEmpty(), attachments.size) {
        val exchange = suggestionExchange ?: return@LaunchedEffect
        if (!suggestionsEnabled || chat !is Chat.BotChat || !suggestionArmed) return@LaunchedEffect
        if (suggestionAskedFor == exchange.replyId) return@LaunchedEffect
        if (draft.isNotEmpty() || attachments.isNotEmpty() || chat.busy == true || pendingApproval) return@LaunchedEffect
        delay(400)
        if (draft.isNotEmpty() || attachments.isNotEmpty() || chat.busy == true || pendingApproval) return@LaunchedEffect
        suggestionAskedFor = exchange.replyId
        suggestionArmed = false
        val fetched = session.suggestedReplies(chat.bot.id, threadId, exchange.replyId)
        val current = SuggestedReplies.lastExchange(session.state.value.visibleTranscript(threadId))
        if (current?.replyId == exchange.replyId) suggestedReplies = SuggestedReplies.clean(fetched)
    }
    // The command HUD opens from the button *or* from a draft that starts with a
    // slash — and typing anything else closes it again. iOS drives that from
    // `onChange(of: draft)`, which fires however the draft moved, so the rule
    // lives in the one funnel every draft change goes through rather than in the
    // text field's callback alone.
    //
    // Seeded from the restored draft rather than from `false`: coming back from
    // Computer, or from a process death, is a mount and not an edit, so nothing
    // would ever re-apply the rule to a `/dif` that is already in the field.
    // Closing the HUD by hand still sticks — the seed runs once per mount, and
    // `remember` does not re-run it.
    var hudOpen by remember(draftKey, chatDrafts) {
        mutableStateOf(SlashCommands.openOnEntry(composer.text))
    }

    fun publishFrom(composerDraft: ChatComposerDraft) {
        hudOpen = SlashCommands.opensOnDraft(composerDraft.text)
    }

    // Bind dictation to this chat's lifecycle: leaving the screen (including
    // pushing Computer) and process background both stop capture.
    DisposableEffect(lifecycleOwner, threadId) {
        dictation.bind(lifecycleOwner)
        onDispose { dictation.unbind(lifecycleOwner) }
    }

    // Drop the in-memory entry when the chat leaves the stack (roster pop or
    // stack rewrite). Keep it when Computer is pushed on top.
    DisposableEffect(chatId) {
        onDispose {
            if (!retainsDraft(chatId)) {
                chatDrafts.clearOwner(chatId)
            }
        }
    }

    // Always join against the text frozen at capture start. A newer partial
    // then replaces the older partial instead of duplicating it. Skip the
    // first emission: StateFlow replays a sticky transcript from a prior
    // session, and applying that on open would clobber this chat's draft.
    // Merged text stays in the volatile draft / holder — never in the
    // saveable typed snapshot.
    LaunchedEffect(threadId, dictation) {
        var first = true
        dictation.transcript.collect { next ->
            if (first) {
                first = false
                return@collect
            }
            if (showingCall || showingLiveCall || dictation.isCallTranscript) return@collect
            val merged = Dictation.draft(base = dictation.base, transcript = next)
            composer.onDictation(merged)
            publishFrom(composer)
        }
    }
    LaunchedEffect(dictationListening) {
        if (dictationListening) focusManager.clearFocus()
    }
    // Stop when computer / tasks / profile / plus open — matching ChatView.swift.
    LaunchedEffect(showingPlus) { if (showingPlus) dictation.stop() }
    LaunchedEffect(showingTasks) { if (showingTasks) dictation.stop() }
    LaunchedEffect(showingProfile) { if (showingProfile) dictation.stop() }

    LaunchedEffect(chatId, threadId, connection?.id, origin) {
        if (origin == ChatOrigin.PICKER) {
            environment.chatPreferences.rememberThread(chat, connection?.id)
        }
    }

    // Opening a chat is what marks it read, exactly as on the desktop — and a
    // message can arrive while it is already on screen, so this keys on the bit
    // rather than running once.
    LaunchedEffect(threadId, chat.unread, savedChat) {
        if (!savedChat && chat.unread) session.markRead(chat)
    }
    // A non-resumable reconnect replaces the fleet snapshot and invalidates
    // history for nonactive threads. The open chat's ID has not changed, but
    // it must fetch its page again instead of waiting for the user to reopen it.
    LaunchedEffect(threadId, attentionMessageId, savedChat) {
        if (!savedChat && !openedAttention && attentionMessageId != null) {
            revealAttention(attentionMessageId)
            openedAttention = true
        }
    }
    LaunchedEffect(threadId, state.hasLoadedPage(threadId), openedAttention, savedChat) {
        if (!savedChat && (attentionMessageId == null || openedAttention)) session.loadThreadIfNeeded(threadId)
    }

    val headerCount = if (hasMore) 1 else 0
    // One slot at the bottom, whichever of the three is in it — iOS gives all of
    // them the same `.id(Self.liveBubbleId)` for the same reason: they replace
    // one another, they do not stack.
    val liveCount = if (tail == TranscriptTail.NONE) 0 else 1
    val itemCount = headerCount + transcript.size + liveCount

    var settled by remember(threadId) { mutableStateOf(false) }
    var followingLatest by remember(threadId) { mutableStateOf(true) }
    var restoringQuoteReturn by remember(threadId) { mutableStateOf(false) }
    var viewportHeight by remember(threadId) { mutableStateOf(0) }
    val followEnd = followingLatest && focusedMessageId == null && quotePreview == null && !restoringQuoteReturn
    val listState = rememberTranscriptListState(threadId, itemCount, followEnd)
    val transcriptScroll = remember(listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0 && listState.canScrollBackward) {
                    followingLatest = false
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { settled && !listState.canScrollForward }.collect { atLatest ->
            if (atLatest) followingLatest = true
        }
    }
    // The composer or queued messages can resize the transcript while the
    // reply itself is unchanged. Follow its end through layout changes too.
    LaunchedEffect(
        listState, itemCount, transcript.lastOrNull()?.id, tail, liveText?.length, viewportHeight, followEnd,
    ) {
        if (itemCount == 0 || !followEnd) return@LaunchedEffect
        listState.scrollToItem(itemCount)
        settled = true
    }
    // A search hit lands on its message.
    LaunchedEffect(focusedMessageId, transcript.size, quotePreview == null) {
        if (quotePreview != null || restoringQuoteReturn) return@LaunchedEffect
        val target = focusedMessageId ?: return@LaunchedEffect
        val index = transcript.indexOfFirst { row ->
            row.id == target || row.containsMessage(target)
        }
        if (index < 0) return@LaunchedEffect
        val turn = transcript[index] as? TranscriptRow.AssistantTurn
        if (turn != null) expandedTurns = expandedTurns + turn.turnId
        followingLatest = false
        listState.scrollToItem(headerCount + index)
        if (turn != null) {
            // The fold can span several screens. Its child brings the actual
            // search hit into view before retiring the pending focus.
            revealedTurnMessageId = target
        } else {
            session.consumeFocus(target)
        }
        settled = true
    }

    fun openQuotePreview(message: Message) {
        val quote = message.quote ?: return
        focusManager.clearFocus()
        val firstRowIndex = listState.firstVisibleItemIndex - headerCount
        val anchorMessageId = transcript.getOrNull(firstRowIndex)?.id
        val returnState = QuoteReturnState(
            threadId = threadId,
            anchorMessageId = anchorMessageId,
            firstVisibleItemIndex = listState.firstVisibleItemIndex,
            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
            followingLatest = followingLatest,
        )
        scope.launch {
            session.openQuotePreview(threadId, message.id, quote, returnState)
        }
    }

    fun closeQuotePreview() {
        val returnState = session.closeQuotePreview()
        if (returnState?.threadId != threadId) return
        restoringQuoteReturn = true
        followingLatest = returnState.followingLatest
        scope.launch {
            try {
                val anchorIndex = returnState.anchorMessageId?.let { anchor ->
                    transcript.indexOfFirst { row -> row.id == anchor || row.containsMessage(anchor) }
                } ?: -1
                if (anchorIndex >= 0) {
                    val itemIndex = headerCount + anchorIndex
                    val offset = if (itemIndex == returnState.firstVisibleItemIndex) {
                        returnState.firstVisibleItemScrollOffset
                    } else {
                        0
                    }
                    listState.scrollToItem(itemIndex, offset)
                } else if (itemCount > 0) {
                    listState.scrollToItem(
                        returnState.firstVisibleItemIndex.coerceIn(0, itemCount - 1),
                        returnState.firstVisibleItemScrollOffset,
                    )
                }
                settled = true
            } finally {
                restoringQuoteReturn = false
            }
        }
    }

    val bot = (chat as? Chat.BotChat)?.bot
    val phoneLocation = (context.applicationContext as? com.openmausbot.companion.OpenMausApp)?.phoneLocation
    val chatVisible = bot != null && !showingProfile && !showingTasks && !showingCall && !showingLiveCall &&
        !showingPlus && !showingShare && filePreview == null
    if (chatVisible && phoneLocation != null) {
        androidx.lifecycle.compose.LifecycleResumeEffect(phoneLocation, threadId, connection?.id) {
            phoneLocation.setActiveChat(threadId)
            onPauseOrDispose { phoneLocation.setActiveChat(null) }
        }
    }
    val mainTarget = remember(bot) { bot?.let(ConversationRouting::resolveMainTarget) }
    val destinationTitle = remember(chat, threadId) { chat.threadTitle }
    val showingDestinationBanner = origin == ChatOrigin.DESTINATION && attentionMessageId == null &&
        mainTarget?.threadId != threadId
    val resolvedMain = mainTarget
    // The computer is bot-only; a non-DM room exposes task navigation when the
    // paired desktop supplied a task list. Both answers are constants.
    val commands = SlashCommands.forChat(chat)
    val (attachmentActions, conversationActions) = remember(chat, pendingApproval, canAddAttachment, chatMode) {
        ChatActions.sheet(
            chat,
            hasPendingApproval = pendingApproval,
            canAddAttachment = canAddAttachment,
            threadActions = ChatThreadControls.showsThreadActions(chat, chatMode),
        ).partition { it.id == ChatActionId.PHOTOS || it.id == ChatActionId.FILES }
    }
    val onAction: (ChatActionId) -> Unit = { action ->
        when (action) {
            ChatActionId.TURNS_CALL -> {
                focusManager.clearFocus()
                dictation.stop()
                showingCall = true
            }
            ChatActionId.PHOTOS -> {
                pickerDraft = attachmentDraft
                pickPhotos.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            }
            ChatActionId.FILES -> {
                pickerDraft = attachmentDraft
                pickFiles.launch(
                (AttachmentPolicy.IMAGE_MIME_TYPES + AttachmentPolicy.DOCUMENT_MIME_TYPES).toTypedArray(),
                )
            }
            ChatActionId.NEW_TASK -> if (!creatingThread && TaskRules.canCreate(chat)) {
                creatingThread = true
                scope.launch {
                    try {
                        val created = when (chat) {
                            is Chat.BotChat -> session.createTask(chat.bot, null)?.let(Chat::BotChat)
                            is Chat.RoomChat -> if (chat.supportsTasks) session.createTask(chat.room, null)
                                ?.let(Chat::RoomChat) else null
                        }
                        if (created == null) {
                            attachmentError = session.actionError ?: "Couldn't create this thread. Try again."
                            session.actionError = null
                        } else onSelectTask(created.target)
                    } finally {
                        creatingThread = false
                    }
                }
            }
            ChatActionId.TASKS -> showingTasks = true
            ChatActionId.WATCH_COMPUTER -> {
                // iOS stops on showingComputer; Android leaves ChatScreen when
                // Computer is pushed, but stop here too so capture ends before
                // the navigation frame, not only on dispose.
                dictation.stop()
                if (bot != null) onOpenComputer(bot.id)
            }
            ChatActionId.SETTINGS -> if (bot != null) showingProfile = true
            ChatActionId.SHARE_MARKDOWN -> share(scope, environment, threadId, ShareFormat.MARKDOWN)
            ChatActionId.SHARE_JSON -> share(scope, environment, threadId, ShareFormat.JSON)
            ChatActionId.INTERRUPT -> if (bot != null) scope.launch { session.interrupt(bot) }
        }
        Unit
    }

    // A slash command that navigates clears the draft the way emptying the
    // field does — including its provenance, so a spoken word cannot outlive it.
    fun clearDraft() {
        composer.onTypedChange("")
        publishFrom(composer)
    }

    /**
     * The port of iOS `submit(_ explicitText:)`. A command or a chip sends its
     * own prompt and still clears the composer, exactly as the Swift does: the
     * `/dif` you had half-typed is what you were asking for, and leaving it
     * behind would send it again on the next tap of the send button.
     */
    fun submit(explicitText: String? = null) {
        if (savedChat) return
        // Cancels an in-flight permission prompt before it can open the
        // microphone after the message has already been sent.
        dictation.stop()
        val text = (explicitText ?: draft).trim()
        if (preparingAttachments || sendingMessage || (text.isEmpty() && attachments.isEmpty())) return
        followingLatest = true
        val outgoing = attachments.toList()
        val draftAtSend = composer.text
        sendingMessage = true
        sendError = null
        attachmentError = null
        showingPlus = false
        if (chat is Chat.BotChat) suggestionArmed = true
        scope.launch {
            val sent = try {
                // The draft-aware route reuses its send ID on an explicit retry,
                // including for plain text after an ambiguous network failure.
                session.send(text, outgoing, chat)
            } finally {
                sendingMessage = false
            }
            if (!sent) {
                suggestionArmed = false
                sendError = session.actionError ?: "Try sending the message again."
                session.actionError = null
                return@launch
            }
            // An edit made while the request was in flight stays in the field.
            if (composer.text == draftAtSend) {
                composer.onSend()
                publishFrom(composer)
            }
            attachments.removeAll { item -> outgoing.any { it.id == item.id } }
            haptics.play(HapticCue.SEND)
        }
    }

    fun selectCommand(command: SlashCommand) {
        // Null for a command that sends: `submit` below plays the send cue, and
        // two effects back to back on one gesture are one muddled buzz.
        CompanionHaptics.forCommand(command.effect)?.let { haptics.play(it) }
        when (val effect = command.effect) {
            SlashEffect.OpenComputer -> {
                // Stop before clearing, not after: a partial still in flight
                // would land on the draft this just emptied. iOS stops on
                // `showingComputer`; Android leaves ChatScreen when Computer is
                // pushed, so stop here too — before the navigation frame, not
                // only on dispose.
                dictation.stop()
                clearDraft()
                if (bot != null) onOpenComputer(bot.id)
            }

            SlashEffect.OpenTasks -> {
                dictation.stop()
                clearDraft()
                showingTasks = true
            }

            is SlashEffect.Send -> submit(effect.prompt)
        }
        hudOpen = false
    }

    /**
     * Closing takes back the `/` that opened the HUD and nothing else. Routed
     * around [publishFrom] when the draft did not change, because re-applying
     * the open rule to an unchanged `/dif` would reopen what was just closed.
     */
    fun closeHud() {
        val next = SlashCommands.draftAfterClose(draft)
        if (next != draft) {
            composer.onTypedChange(next)
            publishFrom(composer)
        }
        hudOpen = false
    }

    // Clear draft while still composed so rememberSaveable does not resurrect
    // it after a roster pop. Computer push never takes this path.
    fun leaveToRoster() {
        composer.onLeaveToRoster()
        publishFrom(composer)
        onBack()
    }

    fun openTranscriptShare() {
        dictation.stop()
        focusManager.clearFocus()
        showingShare = true
    }

    BackHandler(enabled = showingPlus) { showingPlus = false }
    // Back dismisses an open panel before it leaves the screen — the platform's
    // own gesture, applied to the HUD the way it already was to the + sheet.
    BackHandler(enabled = !showingPlus && hudOpen) { closeHud() }
    BackHandler(enabled = !showingPlus && !hudOpen) { leaveToRoster() }

    val palette = studioPalette()
    val liveStartsRun = chat is Chat.BotChat && transcript.lastOrNull()?.let { row ->
        row is TranscriptRow.Single &&
            row.message.role == Message.Role.BOT &&
            row.message.kind == Message.Kind.TEXT
    } != true

    Box(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
        Column(modifier = Modifier.fillMaxSize()) {
            ChatHeader(
                chat = chat,
                savedChat = savedChat,
                face = remember(chat, rawTranscript) {
                    MausState.forChat(chat, rawTranscript.lastOrNull())
                },
                unreadElsewhere = remember(state, chat) {
                    (state.unreadCount - if (chat.unread) 1 else 0).coerceAtLeast(0)
                },
                chatMode = chatMode,
                onOpenThreads = {
                    focusManager.clearFocus()
                    dictation.stop()
                    showingTasks = true
                },
                onBack = { leaveToRoster() },
                actions = conversationActions,
                onAction = onAction,
                onOpenShare = ::openTranscriptShare,
                onOpenTitle = {
                    focusManager.clearFocus()
                    if (bot != null) showingProfile = true else showingPlus = true
                },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // Tapping the transcript puts the keyboard away, the way
                    // it does on iOS. `detectTapGestures` and not `clickable`:
                    // the transcript is not a button, so it should not answer
                    // to TalkBack as one, and a tap a row has already taken —
                    // a link, a card button — never reaches this far.
                    .pointerInput(Unit) {
                        detectTapGestures { focusManager.clearFocus() }
                    },
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                        .fillMaxSize()
                        .onSizeChanged { viewportHeight = it.height }
                        .nestedScroll(transcriptScroll),
                    contentPadding = PaddingValues(
                        start = StudioGutter,
                        end = StudioGutter,
                        top = 8.dp,
                        bottom = 16.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (hasMore) {
                        item(key = LOAD_EARLIER_KEY) {
                            TextButton(
                                onClick = {
                                    // Keep the reader where they were: after older
                                    // messages are prepended, sit back on the one
                                    // that used to be at the top.
                                    val anchor = transcript.firstOrNull()?.id
                                    scope.launch {
                                        session.loadOlder(threadId)
                                        if (anchor == null) return@launch
                                        val fresh = session.state.value
                                        val freshRows = transcriptRows(
                                            fresh.visibleTranscript(threadId),
                                            activityDetail,
                                        )
                                        val index = freshRows.indexOfFirst { row ->
                                            row.id == anchor || row.containsMessage(anchor)
                                        }
                                        if (index < 0) return@launch
                                        // The "load earlier" row is item 0 for as
                                        // long as there is still more to fetch.
                                        val offset = if (fresh.hasMore[threadId] == true) 1 else 0
                                        listState.scrollToItem(index + offset)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Load earlier messages", fontSize = 13.sp, lineHeight = 18.sp, color = palette.violet)
                            }
                        }
                    }

                    itemsIndexedKeyed(transcript) { index, message ->
                        Column(
                            modifier = if (message.id == highlighting && message !is TranscriptRow.AssistantTurn) {
                                attentionHighlight()
                            } else Modifier,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            // A gap in time is worth marking; a timestamp on every
                            // message is just noise.
                            if (TranscriptLayout.startsNewRowStretch(transcript, index)) {
                                Text(
                                    text = transcriptStamp(
                                        message.at,
                                        System.currentTimeMillis(),
                                        Locale.getDefault(),
                                    ),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = palette.sub,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp, bottom = 6.dp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                            when (message) {
                                is TranscriptRow.Single -> MessageRow(
                                    chat = chat,
                                    message = message.message,
                                    // One bubble per run keeps the corner, but a new
                                    // cluster brings back the bot's face and name.
                                    endsRun = TranscriptLayout.endsRowRun(transcript, index),
                                    startsRun = index == 0 ||
                                        transcript[index - 1].let { previous ->
                                            previous !is TranscriptRow.Single ||
                                                previous.message.kind != Message.Kind.TEXT ||
                                                TranscriptLayout.endsRowRun(transcript, index - 1)
                                        },
                                    openLink = ::openLink,
                                    openAttachment = ::openAttachment,
                                    openThread = ::openThread,
                                    onOpenQuote = ::openQuotePreview,
                                )
                                is TranscriptRow.ActivityRun -> ActivityRunChip(message.items, ::openThread)
                                is TranscriptRow.Plan -> TurnPlanCard(message, active = chat.busy && message.latestTurn)
                                is TranscriptRow.AssistantTurn -> AssistantTurnChip(
                                    turn = message,
                                    chat = chat,
                                    expanded = message.turnId in expandedTurns,
                                    revealMessageId = revealedTurnMessageId,
                                    highlightedMessageId = highlighting,
                                    onRevealed = { target ->
                                        session.consumeFocus(target)
                                        if (revealedTurnMessageId == target) revealedTurnMessageId = null
                                    },
                                    onToggle = {
                                        expandedTurns = if (message.turnId in expandedTurns) expandedTurns - message.turnId
                                            else expandedTurns + message.turnId
                                    },
                                    openLink = ::openLink,
                                    openAttachment = ::openAttachment,
                                    openThread = ::openThread,
                                    onOpenQuote = ::openQuotePreview,
                                )
                            }
                        }
                    }

                    if (liveCount == 1) {
                        item(key = LIVE_BUBBLE_KEY) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (liveStartsRun) MessageClusterHeader(chat)
                                if (tail == TranscriptTail.WORKING) {
                                    WorkingBubble(name = chat.name, color = chat.color)
                                } else {
                                    StreamingBubble(text = liveText, reasoning = liveReasoning)
                                }
                            }
                        }
                    }
                    item(key = "latest-anchor") { Spacer(Modifier.height(1.dp)) }
                }
                if (settled && !followingLatest && listState.canScrollForward) {
                    TouchTarget(
                        onClick = { followingLatest = true },
                        contentDescription = "Jump to latest message",
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(studioRaised(palette), CircleShape)
                                .border(1.dp, palette.line, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = palette.ink,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                quotePreview?.let { preview ->
                    QuotePreview(
                        preview = preview,
                        contextLabel = QuoteFormatting.sourceContext(state, preview.quote.threadId, chat),
                        onLoadEarlier = { scope.launch { session.loadEarlierPreview() } },
                        onClose = ::closeQuotePreview,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                    .background(palette.canvas),
            ) {
                if (showingDestinationBanner) {
                    DestinationBanner(
                        title = destinationTitle,
                        onReturnToMain = resolvedMain?.let { target ->
                            {
                                focusManager.clearFocus()
                                dictation.stop()
                                onReturnToMain(target)
                            }
                        },
                    )
                }
                waitingQuestion?.let { question ->
                    val source = rawTranscript.firstOrNull { it.id == question.messageId }
                    val inboxId = question.inboxId
                    WaitingQuestionBar(
                        question = question,
                        onOpen = {
                            question.messageId?.let { id -> scope.launch { revealAttention(id) } }
                        },
                        onReply = {
                            composerFocus.requestFocus()
                            keyboard?.show()
                        },
                        onDismiss = if (inbox != null && inboxId != null && source?.automation?.needsYou == true) {
                            {
                                scope.launch {
                                    dismissing = true
                                    try {
                                        inbox.dismiss(session, inboxId)
                                    } finally {
                                        dismissing = false
                                    }
                                }
                            }
                        } else null,
                        dismissing = dismissing,
                    )
                }
                if (missingAttention) {
                    Text(
                        text = "That message is unavailable.",
                        color = palette.sub,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                Composer(
                    modifier = Modifier.fillMaxWidth(),
                    focusRequester = composerFocus,
                    name = chat.name,
                    draft = draft,
                    accessory = ComposerAccessories.accessory(
                        hudOpen = hudOpen,
                        draft = draft,
                        busy = chat.busy,
                        pendingApproval = pendingApproval,
                        hasQuickReplies = predictiveChips.isNotEmpty() && suggestedReplyChips.isEmpty(),
                        hasAttachments = attachments.isNotEmpty(),
                    ),
                    commands = commands,
                    chips = predictiveChips,
                    suggestions = suggestedReplyChips,
                    onSelectSuggestion = { suggestion ->
                        suggestedReplies = emptyList()
                        composer.onTypedChange(suggestion)
                        publishFrom(composer)
                        composerFocus.requestFocus()
                        keyboard?.show()
                    },
                    plusOpen = showingPlus,
                    dictationListening = dictationListening,
                    dictationLocked = dictationLocked,
                    dictationError = dictationError,
                    attachments = attachments,
                    sending = sendingMessage,
                    savedChat = savedChat,
                    preparing = preparingAttachments,
                    busy = chat.busy,
                    engineCanSteer = engineCanSteer,
                    queuedSends = queuedSends,
                    steering = steering,
                    onSteer = steerNow,
                    onCancelQueued = { queued ->
                        scope.launch { session.cancelQueued(queued, chat) }
                    },
                    onEditQueued = { queued ->
                        // The computer drops it from the queue first; only a
                        // confirmed removal hands the words back, so a send that
                        // already joined the turn is never resent. The composer is
                        // this conversation's cached draft, so a thread switch
                        // mid-request still lands the words in the right place.
                        val target = composer
                        scope.launch {
                            if (session.cancelQueued(queued, chat)) {
                                target.onTypedChange(queued.editDraft(keeping = target.text))
                                publishFrom(target)
                            }
                        }
                    },
                    openingFileName = openingFileName,
                    attachmentError = fileOpenError ?: attachmentError,
                    sendError = sendError,
                    onRemoveAttachment = { attachment ->
                        if (!preparingAttachments && !sendingMessage) {
                            attachments.removeAll { it.id == attachment.id }
                            attachmentError = null
                        }
                    },
                    onDismissError = {
                        sendError = null
                        fileOpenError = null
                        attachmentError = null
                    },
                    onTogglePlus = {
                        // iOS drops the composer's focus before the sheet rises; a
                        // keyboard under it would leave the sheet nowhere to go.
                        dictation.stop()
                        if (!showingPlus) focusManager.clearFocus()
                        showingPlus = !showingPlus
                    },
                    onDraftChange = { next ->
                        if (dictationLocked) return@Composer
                        if (suggestedReplies.isNotEmpty() && next != draft) suggestedReplies = emptyList()
                        composer.onTypedChange(next)
                        publishFrom(composer)
                    },
                    onToggleDictation = {
                        focusManager.clearFocus()
                        dictation.toggle(capturing = draft)
                    },
                    onOpenCall = bot?.takeUnless { savedChat }?.let {
                        {
                            focusManager.clearFocus()
                            dictation.stop()
                            showingLiveCall = true
                        }
                    },
                    onSend = { submit() },
                    onStopResponse = if (bot != null && (chat.busy || !streaming.isNullOrEmpty() || !reasoning.isNullOrEmpty())) {
                        { onAction(ChatActionId.INTERRUPT) }
                    } else null,
                    // The button, not the back gesture — `closeHud` is also what the
                    // BackHandler calls, and Android already gives back its own feel.
                    onCloseHud = {
                        haptics.play(HapticCue.SELECT)
                        closeHud()
                    },
                    onSelectCommand = { selectCommand(it) },
                    // A chip is the whole message, sent on the tap.
                    onSelectChip = { submit(it.prompt) },
                )
            }
        }

        PlusSheet(
            open = showingPlus,
            actions = if (bot == null) attachmentActions else
                attachmentActions + ChatAction(ChatActionId.TURNS_CALL, "Turns call", "Speak and listen in turns"),
            onDismiss = { showingPlus = false },
            onAction = {
                showingPlus = false
                onAction(it)
            },
        )
    }

    if (showingShare) {
        TranscriptShareSheet(
            onDismiss = { showingShare = false },
            onSelect = { format ->
                showingShare = false
                onAction(
                    if (format == ShareFormat.MARKDOWN) ChatActionId.SHARE_MARKDOWN
                    else ChatActionId.SHARE_JSON,
                )
            },
        )
    }

    if (showingTasks) {
        if (chat.supportsTasks) TaskSheet(chat = chat, onDismiss = { showingTasks = false }, onSelectTask = { showingProfile = false; onSelectTask(it) }, onDeletedCurrent = onBack)
    }

    if (showingProfile && !showingTasks && bot != null) {
        AgentProfileSheet(
            bot = bot,
            onDismiss = { showingProfile = false },
            onOpenOverview = onOpenOverview,
            onOpenThreads = if (chat.supportsTasks && chatMode == ChatMode.MULTIPLE) {
                { showingTasks = true }
            } else null,
            onOpenRoutines = onOpenRoutines,
            onShareTranscript = {
                showingProfile = false
                openTranscriptShare()
            },
        )
    }

    filePreview?.let { item ->
        FilePreviewSheet(
            item = item,
            onDismiss = {
                filePreview = null
                scope.launch(Dispatchers.IO) { filePreviews.dismiss(item) }
            },
            onShare = { filePreviews.share(item) },
            onOpen = { filePreviews.openWithSystem(item) },
        )
    }

    if (showingLiveCall && bot != null) {
        LiveCallScreen(bot = bot, onDismiss = { showingLiveCall = false })
    }

    if (showingCall && bot != null) {
        CallScreen(
            bot = bot,
            onDismiss = { showingCall = false },
        )
    }
}

private fun share(
    scope: kotlinx.coroutines.CoroutineScope,
    environment: CompanionEnvironment,
    threadId: String,
    format: ShareFormat,
) {
    scope.launch {
        val session = environment.session
        val exported = session.export(threadId, format.wire) ?: return@launch
        environment.shareTranscript(exported, format)?.let { session.actionError = it }
    }
}

@Composable
internal fun rememberTranscriptListState(
    threadId: String,
    latestIndex: Int,
    followEnd: Boolean,
): LazyListState {
    val state = key(threadId, latestIndex > 0) {
        rememberLazyListState(initialFirstVisibleItemIndex = if (followEnd) latestIndex else 0)
    }
    SideEffect {
        if (followEnd && latestIndex > 0 && state.layoutInfo.totalItemsCount != latestIndex + 1) {
            state.requestScrollToItem(latestIndex)
        }
    }
    return state
}

private const val LOAD_EARLIER_KEY = "companion.loadEarlier"
private const val LIVE_BUBBLE_KEY = "companion.live"
private val CHAT_CONTENT_MAX_WIDTH = 840.dp

/** `itemsIndexed` with the message id as the key — one call site, one helper. */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedKeyed(
    messages: List<TranscriptRow>,
    content: @Composable (Int, TranscriptRow) -> Unit,
) {
    items(
        count = messages.size,
        key = { messages[it].id },
        itemContent = { index -> content(index, messages[index]) },
    )
}

@Composable
private fun ChatHeader(
    chat: Chat,
    savedChat: Boolean,
    face: MausState,
    unreadElsewhere: Int,
    chatMode: ChatMode,
    onOpenThreads: () -> Unit,
    actions: List<ChatAction>,
    onBack: () -> Unit,
    onAction: (ChatActionId) -> Unit,
    onOpenShare: () -> Unit,
    onOpenTitle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val savedStatus = if (savedChat) "Saved · Reconnecting…" else null
    var actionsOpen by remember { mutableStateOf(false) }
    val palette = studioPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.canvas)
            .heightIn(min = 64.dp)
            .padding(start = 6.dp, end = 6.dp, top = 9.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatBackButton(unreadElsewhere = unreadElsewhere, onBack = onBack)
        if (chat is Chat.BotChat) {
            if (chatMode == ChatMode.MULTIPLE && chat.supportsTasks) {
                ThreadPickerTitle(chat, face, savedStatus ?: chat.name, onOpenThreads, Modifier.weight(1f))
            } else {
                BotIdentity(chat, face, savedStatus ?: chatStatus(chat, face), onOpenTitle, Modifier.weight(1f))
            }
            Box {
                HeaderIconButton(
                    painter = R.drawable.ic_studio_ellipsis,
                    contentDescription = "Chat actions",
                    onClick = { actionsOpen = true },
                )
                CompanionDropdownMenu(
                    expanded = actionsOpen,
                    onDismissRequest = { actionsOpen = false },
                    modifier = Modifier.width(256.dp),
                ) {
                    if (ChatThreadControls.showsThreadActions(chat, chatMode)) {
                        DropdownMenuItem(
                            text = { Text("Search threads") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = null,
                                    tint = palette.sub,
                                )
                            },
                            onClick = {
                                actionsOpen = false
                                onOpenThreads()
                            },
                        )
                        actions.firstOrNull { it.id == ChatActionId.NEW_TASK }?.let { action ->
                            ConversationMenuItem(action.title, action.id, enabled = action.enabled) {
                                actionsOpen = false
                                onAction(action.id)
                            }
                        }
                    }
                    actions.firstOrNull { it.id == ChatActionId.WATCH_COMPUTER }?.let { action ->
                        ConversationMenuItem(action.title, action.id, enabled = action.enabled) {
                            actionsOpen = false
                            onAction(action.id)
                        }
                    }
                    if (chatMode == ChatMode.MULTIPLE) {
                        DropdownMenuItem(
                            text = { Text("Bot settings") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                    tint = palette.sub,
                                )
                            },
                            onClick = {
                                actionsOpen = false
                                onOpenTitle()
                            },
                        )
                    }
                    ConversationMenuItem("Share transcript", ChatActionId.SHARE_MARKDOWN) {
                        actionsOpen = false
                        onOpenShare()
                    }
                }
            }
        } else {
            ConversationTitle(chat, face, savedStatus ?: chat.subtitle, onOpenTitle, Modifier.weight(1f))
            Box {
                HeaderIconButton(
                    painter = R.drawable.ic_studio_ellipsis,
                    contentDescription = "Conversation actions",
                    onClick = { actionsOpen = true },
                )
                CompanionDropdownMenu(
                    expanded = actionsOpen,
                    onDismissRequest = { actionsOpen = false },
                    modifier = Modifier.width(256.dp),
                ) {
                    ConversationMenuItem("Share transcript", ChatActionId.SHARE_MARKDOWN) {
                        actionsOpen = false
                        onOpenShare()
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderIconButton(
    painter: Int,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val palette = studioPalette()
    TouchTarget(
        onClick = onClick,
        size = MIN_TOUCH_TARGET,
        enabled = enabled,
        contentDescription = contentDescription,
    ) {
        Icon(
            painter = painterResource(painter),
            contentDescription = null,
            tint = palette.ink,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun ChatBackButton(unreadElsewhere: Int, onBack: () -> Unit) {
    val palette = studioPalette()
    Box(
        modifier = Modifier
            .size(MIN_TOUCH_TARGET)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onBack)
            .semantics { contentDescription = "Back" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_studio_arrow_left),
            contentDescription = null,
            tint = palette.ink,
            modifier = Modifier.size(21.dp),
        )
        if (unreadElsewhere > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 3.dp)
                    .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                    .background(palette.violet, CircleShape)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = unreadElsewhere.toString(),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.canvas,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ThreadPickerTitle(
    chat: Chat.BotChat,
    face: MausState,
    subtitle: String,
    onOpenThreads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    val accent = studioAccent(palette, chat.color)
    Row(
        modifier = modifier
            .heightIn(min = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = "Choose thread",
                onClick = onOpenThreads,
            )
            .semantics { contentDescription = "Choose thread" },
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(chat = chat, size = 36.dp, state = face)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = chat.threadTitle,
                color = palette.ink,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = accent,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DestinationBanner(
    title: String,
    onReturnToMain: (() -> Unit)?,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(palette.wash)
            .padding(start = 14.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chat_bubbles),
            contentDescription = null,
            tint = palette.sub,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Viewing $title",
            color = palette.ink,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onReturnToMain != null) {
            TextButton(
                onClick = onReturnToMain,
                modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Text("Return to Main", color = palette.violet, maxLines = 1)
            }
        }
    }
}

private fun chatStatus(chat: Chat.BotChat, face: MausState): String = when {
    chat.busy -> when (face) {
        MausState.THINKING -> "Thinking"
        MausState.SEARCHING -> "Searching"
        else -> "Working"
    }
    face == MausState.NOTIFYING -> "Needs you"
    face == MausState.ALERTING -> "Needs attention"
    else -> chat.subtitle.ifBlank { "Ready" }
}

private fun transcriptStamp(atMillis: Double, nowMillis: Long, locale: Locale): String {
    if (!atMillis.isFinite() || atMillis <= 0.0) return ""
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(atMillis.toLong()).atZone(zone)
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val clock = RelativeStamp.time(atMillis, zone, locale)
    return when {
        at.toLocalDate() == now.toLocalDate() -> "Today · $clock"
        at.toLocalDate() == now.toLocalDate().minusDays(1) -> "Yesterday · $clock"
        else -> "${DateTimeFormatter.ofPattern("EEEE, MMM d", locale).format(at)} · $clock"
    }
}

@Composable
private fun BotIdentity(
    chat: Chat.BotChat,
    face: MausState,
    subtitle: String,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .heightIn(min = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "Open bot settings", onClick = onOpenSettings),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(chat = chat, size = 36.dp, state = face)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = chat.name,
                color = palette.ink,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = palette.sub,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ConversationMenuItem(
    label: String,
    action: ChatActionId,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    val tint = when {
        !enabled -> palette.sub.copy(alpha = 0.45f)
        destructive -> palette.danger
        else -> palette.sub
    }
    DropdownMenuItem(
        text = { Text(label, color = if (destructive) tint else Color.Unspecified) },
        leadingIcon = { ChatActionIcon(action, tint) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun ConversationTitle(
    chat: Chat,
    face: MausState,
    subtitle: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .heightIn(min = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = "Open attachment options",
                onClick = onOpen,
            ),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(chat = chat, size = 36.dp, state = face)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = chat.name,
                color = palette.ink,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank() && subtitle != chat.name) {
                Text(
                    text = subtitle,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Opens attachment sources above the composer. */
@Composable
private fun BoxScope.PlusSheet(
    open: Boolean,
    actions: List<ChatAction>,
    onDismiss: () -> Unit,
    onAction: (ChatActionId) -> Unit,
) {
    val palette = studioPalette()
    val dark = palette.canvas.luminance() < 0.5f
    AnimatedVisibility(
        visible = open,
        enter = fadeIn(tween(PLUS_MILLIS)),
        exit = fadeOut(tween(PLUS_MILLIS)),
        modifier = Modifier.matchParentSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (dark) palette.canvas.copy(alpha = 0.72f) else palette.ink.copy(alpha = 0.35f))
                // The scrim is a dismissal, not a control: no ripple, and the
                // back gesture does the same thing for anyone not using touch.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onDismiss,
                )
                .semantics { contentDescription = "Close" },
        )
    }

    AnimatedVisibility(
        visible = open,
        enter = slideInVertically(tween(PLUS_MILLIS)) { it / 2 } + fadeIn(tween(PLUS_MILLIS)),
        exit = slideOutVertically(tween(PLUS_MILLIS)) { it / 2 } + fadeOut(tween(PLUS_MILLIS)),
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 12.dp, end = 12.dp, bottom = 79.dp),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 288.dp)
                .clip(RoundedCornerShape(PLUS_SHEET_RADIUS))
                .background(studioRaised(palette))
                .border(1.dp, palette.line, RoundedCornerShape(PLUS_SHEET_RADIUS))
                .padding(vertical = 6.dp),
        ) {
            actions.forEach { action ->
                val tint = if (action.destructive) palette.danger else palette.ink
                val alpha = if (action.enabled) 1f else 0.45f
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clickable(
                            enabled = action.enabled,
                            role = Role.Button,
                            onClick = { onAction(action.id) },
                        )
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(palette.wash, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatActionIcon(id = action.id, tint = tint.copy(alpha = alpha))
                    }
                    Text(
                        text = action.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = tint.copy(alpha = alpha),
                    )
                }
            }
        }
    }
}

private const val PLUS_MILLIS = 280
private val PLUS_SHEET_RADIUS = 28.dp

/** The + becomes an ×. */
private const val PLUS_TURN_DEGREES = 45f

/** A quiet progress line above the field — `ProgressView` plus a caption on iOS. */
@Composable
private fun ComposerStatusLine(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .semantics(mergeDescendants = true) { },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val palette = studioPalette()
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.sub)
        Text(text = text, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = palette.sub, maxLines = 1)
    }
}

/**
 * The glyph beside an action. Decorative: the row's own text is the label, and
 * TalkBack reading the icon too would say everything twice.
 */
@Composable
private fun ChatActionIcon(id: ChatActionId, tint: Color) {
    val modifier = Modifier.size(22.dp)
    when (id) {
        ChatActionId.PHOTOS ->
            Icon(painterResource(R.drawable.ic_photo), null, tint = tint, modifier = modifier)
        ChatActionId.FILES ->
            Icon(painterResource(R.drawable.ic_attach_file), null, tint = tint, modifier = modifier)
        ChatActionId.NEW_TASK ->
            Icon(Icons.Filled.Add, null, tint = tint, modifier = modifier)
        ChatActionId.TASKS ->
            Icon(Icons.AutoMirrored.Filled.List, null, tint = tint, modifier = modifier)
        ChatActionId.WATCH_COMPUTER ->
            Icon(painterResource(R.drawable.ic_display), null, tint = tint, modifier = modifier)
        ChatActionId.SETTINGS ->
            Icon(Icons.Filled.Settings, null, tint = tint, modifier = modifier)
        ChatActionId.SHARE_MARKDOWN, ChatActionId.SHARE_JSON ->
            Icon(Icons.Filled.Share, null, tint = tint, modifier = modifier)
        ChatActionId.TURNS_CALL ->
            Icon(painterResource(R.drawable.ic_studio_phone), null, tint = tint, modifier = modifier)
        ChatActionId.INTERRUPT ->
            Icon(Icons.Filled.Close, null, tint = tint, modifier = modifier)
    }
}

@Composable
private fun Composer(
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester,
    name: String,
    draft: String,
    accessory: ComposerAccessory,
    commands: List<SlashCommand>,
    plusOpen: Boolean,
    dictationListening: Boolean,
    dictationLocked: Boolean,
    dictationError: String?,
    onTogglePlus: () -> Unit,
    onDraftChange: (String) -> Unit,
    onToggleDictation: () -> Unit,
    onOpenCall: (() -> Unit)?,
    onSend: () -> Unit,
    onStopResponse: (() -> Unit)?,
    onCloseHud: () -> Unit,
    onSelectCommand: (SlashCommand) -> Unit,
    chips: List<PredictiveChip>,
    onSelectChip: (PredictiveChip) -> Unit,
    suggestions: List<String>,
    onSelectSuggestion: (String) -> Unit,
    attachments: List<PendingMessageAttachment>,
    sending: Boolean,
    savedChat: Boolean,
    preparing: Boolean,
    busy: Boolean,
    engineCanSteer: Boolean,
    queuedSends: List<QueuedSend>,
    steering: Boolean,
    onSteer: (() -> Unit)?,
    onCancelQueued: (QueuedSend) -> Unit,
    onEditQueued: (QueuedSend) -> Unit,
    openingFileName: String?,
    attachmentError: String?,
    sendError: String?,
    onRemoveAttachment: (PendingMessageAttachment) -> Unit,
    onDismissError: () -> Unit,
) {
    val canSend = !savedChat && AttachmentImportRules.canSend(draft, attachments.size, preparing, sending)
    val inFlight = preparing || sending
    val palette = studioPalette()
    val composerFill = studioRaised(palette)
    val composerShape = RoundedCornerShape(28.dp)
    // Held as the state rather than unwrapped with `by`: read inside the layer
    // block, the turn is a new frame, not a new composition of the composer.
    val turn = animateFloatAsState(
        targetValue = if (plusOpen) PLUS_TURN_DEGREES else 0f,
        animationSpec = tween(PLUS_MILLIS),
        label = "plus",
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dictationError != null) {
            Text(
                text = dictationError,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = palette.amber,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        // What is in flight, in the order iOS stacks them: the send or the
        // import, then a file on its way, then whatever went wrong.
        if (inFlight) {
            ComposerStatusLine(if (preparing) "Preparing attachments…" else "Sending…")
        }
        if (openingFileName != null) {
            ComposerStatusLine("Opening $openingFileName…")
        }
        val problem = sendError ?: attachmentError
        if (problem != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.error, RoundedCornerShape(16.dp))
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (sendError != null) "Couldn’t send" else "Attachment issue",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.danger,
                    )
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = palette.ink)
                }
                TouchTarget(onClick = onDismissError, contentDescription = "Dismiss error") {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = null,
                        tint = palette.sub,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        if (queuedSends.isNotEmpty()) {
            Column(
                modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                queuedSends.forEach { queued ->
                    QueuedSendRow(
                        send = queued,
                        onSteer = onSteer,
                        steering = steering,
                        onEdit = { onEditQueued(queued) },
                        onCancel = { onCancelQueued(queued) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (attachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                attachments.forEach { attachment ->
                    PendingAttachmentChip(
                        attachment = attachment,
                        enabled = !inFlight && !savedChat,
                        onRemove = { onRemoveAttachment(attachment) },
                    )
                }
            }
        }
        // One or the other, never both: the HUD is what the composer is doing
        // right now, and a row of send-immediately chips under it would be a
        // second thing to tap by accident.
        if (suggestions.isNotEmpty()) {
            SuggestedRepliesRow(suggestions = suggestions, onSelect = onSelectSuggestion)
        } else when (accessory) {
            ComposerAccessory.HUD -> CommandSkillHud(
                commands = commands,
                draft = draft,
                onSelect = onSelectCommand,
                onClose = onCloseHud,
            )

            ComposerAccessory.CHIPS -> PredictiveChipsRow(chips = chips, onSelect = onSelectChip)

            ComposerAccessory.NONE -> Unit
        }
        var focused by remember { mutableStateOf(false) }
        val inputStyle = MaterialTheme.typography.bodyLarge.copy(
            fontSize = 15.sp,
            lineHeight = 21.sp,
            letterSpacing = (-0.37).sp,
            color = palette.ink,
        )
        Row(
            modifier = Modifier.fillMaxWidth()
                .background(composerFill, composerShape)
                .border(1.dp, if (focused) palette.violet else palette.line, composerShape)
                .heightIn(min = 56.dp)
                .padding(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            ComposerButton(
                onClick = onTogglePlus,
                label = if (plusOpen) "Close attachments" else "Add attachment",
                fill = if (plusOpen) palette.ink else palette.line,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_studio_plus),
                    contentDescription = null,
                    tint = if (plusOpen) palette.canvas else palette.sub,
                    modifier = Modifier.size(21.dp).graphicsLayer { rotationZ = turn.value },
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 6.dp, end = 4.dp, top = 13.dp, bottom = 13.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = if (!busy && !sending && !dictationListening) {
                            "Message $name"
                        } else {
                            ComposerPromise.placeholder(
                                name = name,
                                busy = busy,
                                engineCanSteer = engineCanSteer,
                                sending = sending,
                                listening = dictationListening,
                            )
                        },
                        style = inputStyle,
                        color = palette.sub,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    // Partials rebuild from a frozen base; prevent competing
                    // edits without dimming the text.
                    readOnly = dictationLocked,
                    maxLines = 5,
                    textStyle = inputStyle,
                    cursorBrush = SolidColor(palette.violet),
                    // The software keyboard's Return breaks the line, like
                    // Messages; the arrow button on the bar is the one send.
                    // A hardware Return still sends and Shift+Return breaks
                    // the line. Some soft keyboards deliver their Return as a
                    // key event too, so the rule also asks where it came from.
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            val sends = ComposerReturn.sends(
                                isReturnKey = event.key == Key.Enter || event.key == Key.NumPadEnter,
                                keyDown = event.type == KeyEventType.KeyDown,
                                shift = event.isShiftPressed,
                                fromSoftwareKeyboard =
                                    event.nativeKeyEvent.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD,
                            )
                            if (sends) onSend()
                            sends
                        },
                )
            }

            if (onOpenCall != null || !canSend || dictationListening) {
                ComposerButton(
                    onClick = onToggleDictation,
                    label = if (dictationListening) "Stop dictation" else "Start dictation",
                    fill = if (dictationListening) palette.error else palette.line,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_mic),
                        contentDescription = null,
                        tint = if (dictationListening) palette.danger else palette.sub,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }

            if (onStopResponse != null) {
                ComposerButton(onClick = onStopResponse, label = "Stop response", fill = palette.ink) {
                    Box(
                        Modifier.size(12.dp)
                            .background(palette.canvas, RoundedCornerShape(2.dp)),
                    )
                }
            }

            if (canSend) {
                ComposerButton(onClick = onSend, label = "Send message", fill = palette.ink) {
                    Icon(
                        painter = painterResource(R.drawable.ic_studio_arrow_up),
                        contentDescription = null,
                        tint = palette.canvas,
                        modifier = Modifier.size(21.dp),
                    )
                }
            } else if (onOpenCall != null) {
                ComposerButton(
                    onClick = onOpenCall,
                    label = "Start call",
                    fill = Color(MausPalette.argb("green")),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_studio_audio_lines),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerButton(
    onClick: () -> Unit,
    label: String,
    fill: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    TouchTarget(onClick = onClick, contentDescription = label) {
        Box(
            modifier = Modifier.size(40.dp).background(fill, CircleShape),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}
