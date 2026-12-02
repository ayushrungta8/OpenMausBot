package com.openmausbot.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Fleet
import com.openmausbot.companion.core.Frame
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.RuntimeEvent
import com.openmausbot.companion.core.StreamFrame
import com.openmausbot.companion.core.target
import java.util.Calendar
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real Compose controls and Session requests, confined to an offline loopback fixture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalTestApi::class)
class AndroidThreadNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        // The header mascot normally requests frames continuously. Exercise
        // its native reduce-motion path so autoAdvance can reach idle without
        // generating an unbounded Robolectric trace queue.
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private var answerAction: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(503) }
    private var answerHistory: () -> MockResponse = { json("""{"messages":[],"hasMore":false}""") }
    private val unavailable = "The computer answered with an error (503)."
    private val fixture = bot().copy(
        threadId = "first",
        messages = emptyList(),
        tasks = listOf(
            BotTask(threadId = "first", title = "First thread", createdAt = 0.0),
            BotTask(threadId = "second", title = "Second thread", createdAt = 0.0),
        ),
    )

    @Before
    fun startServer() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when {
                    request.method != "GET" -> answerAction(request)
                    request.path == "/api/instances" -> json("""{"instances":[]}""")
                    request.path?.startsWith("/api/threads/") == true -> answerHistory()
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun stopServer() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun `the idle computer shows a static explanation`() {
        mount(bot = fixture.copy(busy = false)) {
            ComputerScreen(fixture.id, onBack = {})
        }

        compose.onNodeWithText("Computer is idle").assertIsDisplayed()
        compose.onNodeWithText("A preview appears while this bot is working.").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertDoesNotExist()
    }

    @Test
    fun `the working computer shows progress while waiting for its first frame`() {
        mount(bot = fixture.copy(busy = true)) {
            ComputerScreen(fixture.id, onBack = {})
        }

        compose.onNodeWithText("Waiting for a preview…").assertIsDisplayed()
        compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate),
        ).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `bot chat keeps Computer in the header and Call beside dictation`() {
        var computerBotId: String? = null
        mount {
            CompanionTheme(darkTheme = true) {
                ChatScreen(
                    Destination.Chat(Chat.BotChat(fixture).target),
                    onResolved = {}, onBack = {},
                    onOpenComputer = { computerBotId = it },
                    onOpenOverview = {},
                )
            }
        }

        compose.onNodeWithContentDescription("Conversation actions").assertDoesNotExist()
        compose.onNodeWithText("First thread").assertDoesNotExist()
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot
        val identity = compose.onNodeWithText(fixture.name).fetchSemanticsNode().boundsInRoot
        val computer = compose.onNodeWithContentDescription("Computer")
        val computerBounds = computer.fetchSemanticsNode().boundsInRoot
        assertEquals(back.height, computerBounds.height)
        assertEquals(back.height, identity.height)

        val call = compose.onNodeWithContentDescription("Start Live call").fetchSemanticsNode().boundsInRoot
        val mic = compose.onNodeWithContentDescription("Start dictation").fetchSemanticsNode().boundsInRoot
        assertEquals(mic.center.y, call.center.y)
        assertTrue(call.right <= mic.left)
        assertTrue(call.top > computerBounds.bottom)
        computer.performClick()
        assertEquals(fixture.id, computerBotId)
        openBotThreadSettings()
        compose.onNodeWithText("Share transcript").performScrollTo().performClick()
        compose.onNodeWithText("Markdown", substring = false).assertIsDisplayed()
        compose.onNodeWithText("JSON", substring = false).assertIsDisplayed()
        assertTrue(requests.none { it.path?.contains("/export") == true })
    }

    @Test
    fun `bot settings switches exact threads and restores each typed draft until Back`() {
        val initial = Destination.Chat(Chat.BotChat(fixture).target)
        val navigator = CompanionNavigator(listOf(Destination.Roster, initial))
        mount {
            when (val destination = navigator.current) {
                is Destination.Conversation -> ChatScreen(
                    destination = destination,
                    onResolved = { navigator.selectTask(destination, it) },
                    onBack = navigator::pop,
                    onOpenComputer = {},
                    onOpenOverview = {},
                    retainsDraft = navigator::retainsChatDraft,
                )
                else -> Text("Fixture Home")
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("Draft for the first thread")
        openBotThreadSettings()
        compose.onNodeWithText("Threads").performScrollTo().performClick()
        compose.onNodeWithText("Second thread").performTouchInput { click() }
        compose.waitUntil(5_000) { (navigator.current as? Destination.Chat)?.target?.threadId == "second" }
        compose.onNode(hasSetTextAction()).assertTextEquals("")
        compose.onNode(hasSetTextAction()).performTextInput("Draft for the second thread")
        openBotThreadSettings()
        compose.onNodeWithText("Threads").performScrollTo().performClick()
        compose.onNodeWithText("First thread").performTouchInput { click() }
        compose.waitUntil(5_000) { (navigator.current as? Destination.Chat)?.target?.threadId == "first" }
        compose.onNode(hasSetTextAction()).assertTextEquals("Draft for the first thread")
        assertEquals("Draft for the second thread", scene.environment.chatDrafts.get("second")?.text)
        assertEquals("first", scene.session.state.value.bot(fixture.id)?.threadId)
        assertTrue(requests.none { it.method == "POST" && it.path?.contains("/tasks/") == true })

        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Fixture Home").assertIsDisplayed()
        assertNull(scene.environment.chatDrafts.get("first"))
        assertNull(scene.environment.chatDrafts.get("second"))
    }

    @Test
    fun `home history opens the exact thread without switching the desktop`() {
        val navigator = CompanionNavigator()
        mount { RosterScreen(navigator) }

        compose.onNodeWithText("History").assertIsDisplayed()
        val card = compose.onNodeWithContentDescription("Second thread, ${fixture.name}", substring = true)
        card.performScrollTo().assertIsDisplayed()
        val dockTop = compose.onNodeWithText("Home", substring = false).fetchSemanticsNode().boundsInRoot.top
        assertTrue(card.fetchSemanticsNode().boundsInRoot.bottom <= dockTop)
        card.performTouchInput { click() }

        compose.waitUntil(5_000) {
            (navigator.current as? Destination.Chat)?.target == ChatTarget.Bot(fixture.id, "second")
        }
        assertEquals("first", scene.session.state.value.bot(fixture.id)?.threadId)
        assertTrue(requests.none { it.method == "POST" })
    }

    @Test
    fun `home history drops an archived active thread and restores it on unarchive`() {
        val frames = MutableSharedFlow<StreamFrame>(extraBufferCapacity = 8)
        mount(events = {
            flow {
                emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                emitAll(frames)
            }
        }) {
            val navigator = androidx.compose.runtime.remember { CompanionNavigator() }
            RosterScreen(navigator)
        }

        val active = compose.onNodeWithContentDescription("First thread, ${fixture.name}", substring = true)
        val sibling = compose.onNodeWithContentDescription("Second thread, ${fixture.name}", substring = true)
        active.performScrollTo().assertIsDisplayed()
        compose.waitUntil(5_000) { frames.subscriptionCount.value > 0 }

        val archived = fixture.copy(tasks = fixture.tasks!!.map { task ->
            if (task.threadId == fixture.threadId) task.copy(archivedAt = 1.0) else task
        })
        compose.runOnIdle { assertTrue(frames.tryEmit(StreamFrame(Frame.Bot(archived), seq = 2))) }
        compose.waitUntil(5_000) { scene.session.state.value.bot(fixture.id) == archived }
        active.assertDoesNotExist()
        sibling.performScrollTo().assertIsDisplayed()

        compose.runOnIdle { assertTrue(frames.tryEmit(StreamFrame(Frame.Bot(fixture), seq = 3))) }
        compose.waitUntil(5_000) { scene.session.state.value.bot(fixture.id) == fixture }
        active.performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `reopening a bot from the roster keeps the thread chosen on this phone`() {
        val navigator = CompanionNavigator()
        mount {
            when (val destination = navigator.current) {
                is Destination.Conversation -> ChatScreen(
                    destination, onResolved = { navigator.selectTask(destination, it) },
                    onBack = navigator::pop, onOpenComputer = {}, onOpenOverview = {},
                )
                else -> RosterScreen(navigator)
            }
        }
        compose.onNodeWithText(fixture.name).performClick()
        openBotThreadSettings()
        compose.onNodeWithText("Threads").performScrollTo().performClick()
        compose.onNodeWithText("Second thread").performClick()
        compose.waitUntil(5_000) { (navigator.current as? Destination.Chat)?.target?.threadId == "second" }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText(fixture.name).performClick()
        openBotThreadSettings()
        compose.onNodeWithText("Threads").performScrollTo().performClick()
        compose.onNode(hasText("Second thread") and isSelected()).assertIsDisplayed()
        assertEquals("first", scene.session.state.value.bot(fixture.id)?.threadId)
        assertTrue(requests.none { it.method == "POST" })
    }

    @Test
    fun `chat renders a version one widget table with its title and cells`() {
        answerHistory = {
            json(
                """
                {"messages":[{"id":"widget-1","role":"bot","kind":"widget","at":1,"text":"Widget fallback",
                  "widget":{"v":1,"root":{"type":"Card","id":"n1","title":"Release report","children":[
                    {"type":"Table","id":"n2","children":[
                      {"type":"Table.Row","id":"n3","header":true,"children":[
                        {"type":"Table.Cell","id":"n4","children":[{"type":"Text","id":"n5","value":"Status"}]}]},
                      {"type":"Table.Row","id":"n6","children":[
                        {"type":"Table.Cell","id":"n7","children":[{"type":"Text","id":"n8","value":"Ready for review"}]}]}
                    ]}
                  ]}}}],"hasMore":false}
                """.trimIndent(),
            )
        }
        mount {
            ChatScreen(
                Destination.Chat(ChatTarget.Bot(fixture.id, "second")),
                onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {},
            )
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Release report").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Release report").assertIsDisplayed()
        compose.onNodeWithText("Status").assertIsDisplayed()
        compose.onNodeWithText("Ready for review").assertIsDisplayed()
        compose.onNodeWithText("Widget fallback").assertDoesNotExist()
    }

    @Test
    fun `widget chart exposes the underlying values`() {
        answerHistory = {
            json(
                """
                {"messages":[{"id":"chart-1","role":"bot","kind":"widget","at":1,
                  "widget":{"v":1,"root":{"type":"Card","id":"n1","children":[{
                    "type":"Chart","id":"n2","xAxis":{"dataKey":"week"},
                    "data":[{"week":"Week 1","total":12},{"week":"Week 2","total":-5}],
                    "series":[{"type":"bar","dataKey":"total","label":"Total"}]
                  }]}}}],"hasMore":false}
                """.trimIndent(),
            )
        }
        mount {
            ChatScreen(
                Destination.Chat(ChatTarget.Bot(fixture.id, "second")),
                onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {},
            )
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("View chart data").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("View chart data").performClick()
        compose.onNodeWithText("Week 2: Total -5.0").assertIsDisplayed()
    }

    @Test
    fun `widget confirmation retries the same press on the open sibling thread`() {
        answerHistory = {
            json(
                """
                {"messages":[{"id":"widget-1","role":"bot","kind":"widget","at":1,
                  "widget":{"v":1,"rev":2,"root":{"type":"Card","id":"n1","title":"Release report",
                    "children":[{"type":"Form","id":"n2","onSubmitAction":{"type":"confirm_report"},
                      "children":[{"type":"Input","id":"n3","name":"note","label":"Report note"},
                        {"type":"Checkbox","id":"n4","name":"summary","label":"Include summary"},
                        {"type":"Button","id":"n5","submit":true,"label":"Confirm report"}]}]}}}],
                  "hasMore":false}
                """.trimIndent(),
            )
        }
        val route = "/api/bots/${fixture.id}/messages"
        val attempts = AtomicInteger()
        answerAction = { request ->
            if (request.path == route && attempts.incrementAndGet() > 1) {
                json("""{"ok":true}""").setResponseCode(202)
            } else {
                MockResponse().setResponseCode(503)
            }
        }
        mount {
            ChatScreen(
                Destination.Chat(ChatTarget.Bot(fixture.id, "second")),
                onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {},
            )
        }
        val confirm = hasText("Confirm report") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        val button = compose.onNode(confirm)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Confirm report").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText("Report note") and hasSetTextAction()).performTextInput("Ready")
        compose.onNodeWithText("Include summary").performClick()
        button.performClick()
        val error = "Couldn’t send the response. Try again."
        compose.waitUntil(5_000) { compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty() }
        button.performClick()
        compose.waitUntil(5_000) { attempts.get() == 2 }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Confirm report").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(confirm).fetchSemanticsNodes().isEmpty()
        }
        val writes = requests.filter { it.path == route }.map { request ->
            CompanionJson.parseToJsonElement(request.body.readUtf8()) as JsonObject
        }
        assertEquals(2, writes.size)
        assertEquals(writes[0], writes[1])
        assertEquals(JsonPrimitive("second"), writes[0]["threadId"])
        assertEquals(
            CompanionJson.parseToJsonElement(
                """{"messageId":"widget-1","ref":"n5","rev":2,"values":{"note":"Ready","summary":true}}""",
            ),
            writes[0]["widgetAction"],
        )
    }

    @Test
    fun `composer stop only interrupts the open thread and keeps the draft`() {
        answerAction = { MockResponse().setResponseCode(204) }
        val working = fixture.copy(tasks = fixture.tasks.orEmpty().map { task ->
            if (task.threadId == "second") task.copy(busy = true) else task
        })
        mount(bot = working) {
            ChatScreen(
                Destination.Chat(ChatTarget.Bot(fixture.id, "second")),
                onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {},
            )
        }
        compose.onNode(hasSetTextAction()).performTextInput("Keep this draft")
        compose.onNodeWithContentDescription("Send message").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop response").performClick()
        val path = "/api/bots/${fixture.id}/interrupt"
        compose.waitUntil(5_000) { requests.any { it.path == path } }
        assertEquals("""{"threadId":"second"}""", requests.single { it.path == path }.body.readUtf8())
        compose.onNode(hasSetTextAction()).assertTextEquals("Keep this draft")
    }

    @Test
    fun `an open nonactive thread reloads its history after a full reconnect`() {
        val reads = AtomicInteger()
        answerHistory = {
            val text = if (reads.incrementAndGet() == 1) "Before reconnect" else "Recovered after reconnect"
            json("""{"messages":[{"id":"reply","role":"bot","kind":"text","at":1,"text":"$text"}],"hasMore":false}""")
        }
        val destination = Destination.Chat(ChatTarget.Bot(fixture.id, "second"))
        mount {
            ChatScreen(destination, onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {})
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Before reconnect").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Before reconnect").assertIsDisplayed()
        compose.runOnIdle {
            scene.session.disconnect()
            scene.session.connect()
        }
        // The new Hello cannot resume: fleet hydration only contains the
        // desktop-active first thread. Keep the second chat on screen throughout.
        compose.waitUntil(5_000) { scene.streamStarts.get() == 2 }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Recovered after reconnect").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Recovered after reconnect").assertIsDisplayed()
        assertEquals(2, reads.get())
        assertTrue(requests.filter { it.path?.startsWith("/api/threads/") == true }
            .all { it.path?.startsWith("/api/threads/second/messages") == true })
        assertEquals("first", scene.session.state.value.bot(fixture.id)?.threadId)
    }

    @Test
    fun `streaming keeps the reader in history until they jump to the latest reply`() {
        val history = (1..32).map { index ->
            Message("line-$index", Message.Role.BOT, Message.Kind.TEXT, index.toDouble(), "Release notes item $index")
        }
        val messages = history.joinToString(",") { CompanionJson.encodeToString(Message.serializer(), it) }
        answerHistory = { json("""{"messages":[$messages],"hasMore":false}""") }
        val updates = MutableSharedFlow<StreamFrame>(extraBufferCapacity = 4)
        mount(events = {
            flow {
                emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                emitAll(updates)
            }
        }) {
            ChatScreen(
                Destination.Chat(ChatTarget.Bot(fixture.id, "second")),
                onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {},
            )
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Release notes item 32").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        val jump = compose.onNodeWithContentDescription("Jump to latest message")
        jump.assertIsDisplayed()

        val reply = "The build is ready for review"
        compose.runOnIdle {
            val delta = RuntimeEvent("content.delta", "second", reply, "assistant_text")
            assertTrue(updates.tryEmit(StreamFrame(Frame.Runtime(delta), seq = 2)))
        }
        compose.waitUntil(5_000) { scene.session.state.value.streaming["second"] == reply }
        jump.assertIsDisplayed()
        compose.onNodeWithText(reply, substring = true).assertDoesNotExist()
        jump.performClick()
        compose.onNodeWithText(reply, substring = true).assertIsDisplayed()
        jump.assertDoesNotExist()
    }

    @Test
    fun `a busy bot can select another thread locally from the picker`() {
        val busy = fixture.copy(busy = true, tasks = fixture.tasks!!.map {
            if (it.threadId == "first") it.copy(busy = true, activity = "working") else it
        })
        var selected: ChatTarget? = null
        var dismissed = 0
        mount(busy) {
            TaskSheet(Chat.BotChat(busy), onDismiss = { dismissed++ }, onSelectTask = { selected = it })
        }
        compose.onNodeWithText("Second thread").performClick()
        compose.waitUntil(5_000) { selected != null }
        assertEquals(ChatTarget.Bot(fixture.id, "second"), selected)
        assertEquals(1, dismissed)
        assertEquals("first", scene.session.state.value.bot(fixture.id)?.threadId)
        assertTrue(requests.none { it.method == "POST" })
    }

    @Test
    fun `failed thread creation leaves the picker open with a retryable error`() {
        var dismissed = 0
        var selected: ChatTarget? = null
        mount {
            TaskSheet(Chat.BotChat(fixture), onDismiss = { dismissed++ }, onSelectTask = { selected = it })
        }
        compose.onNodeWithContentDescription("New thread").performClick()
        waitForError()
        compose.onNodeWithText("${fixture.name}'s threads").assertIsDisplayed()
        compose.onNodeWithText(unavailable).assertIsDisplayed()
        assertEquals(0, dismissed)
        assertNull(selected)
        assertEquals(1, requests.count { it.method == "POST" && it.path == "/api/bots/${fixture.id}/tasks" })
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `thread titles have room on a narrow phone`() {
        val title = "Location check before the afternoon review"
        val narrowBot = fixture.copy(
            name = "Field notes",
            tasks = fixture.tasks!!.map { task ->
                if (task.threadId == "first") task.copy(title = title, unread = true)
                else task.copy(title = "Last week's notes", archivedAt = 1.0)
            },
        )
        mount(bot = narrowBot) {
            CompanionTheme(darkTheme = true) {
                TaskSheet(Chat.BotChat(narrowBot), onDismiss = {}, onSelectTask = {})
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        val titleNode = compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(titleNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
        assertTrue(layouts.single().lineCount <= 2 && !layouts.single().hasVisualOverflow)
        compose.onNodeWithText("Unread", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Last week's notes", useUnmergedTree = true).assertIsDisplayed()
        val add = compose.onNodeWithContentDescription("New thread").fetchSemanticsNode().boundsInRoot
        val actions = compose.onNodeWithContentDescription("Actions for $title")
        val overflow = actions.fetchSemanticsNode().boundsInRoot
        val done = compose.onNodeWithText("Done").fetchSemanticsNode().boundsInRoot
        assertEquals(add.center.x, overflow.center.x, absoluteTolerance = 1f)
        assertEquals(add.center.x, done.center.x, absoluteTolerance = 1f)
        actions.performClick()
        compose.onNodeWithText("Rename", substring = false).assertIsDisplayed()
        compose.onNodeWithText("Delete", substring = false).assertIsDisplayed()
    }

    @Test
    fun `a failed rename preserves the edited title in the dialog`() {
        mount { TaskSheet(Chat.BotChat(fixture), onDismiss = {}, onSelectTask = {}) }
        chooseThreadAction("Second thread", "Rename")
        compose.onNode(hasSetTextAction()).performTextReplacement("Keep these release notes")
        compose.onNodeWithText("Save").performClick()
        waitForError()
        compose.onNodeWithText("Rename thread").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextContains("Keep these release notes")
        val request = requests.single { it.method == "PATCH" }
        assertEquals("/api/bots/${fixture.id}/tasks/second", request.path)
        assertEquals("""{"title":"Keep these release notes"}""", request.body.readUtf8())
        assertEquals("Second thread", scene.session.state.value.bot(fixture.id)?.tasks?.get(1)?.title)
    }

    @Test
    fun `archiving a thread patches a timestamp and the sheet reports failure`() {
        mount { TaskSheet(Chat.BotChat(fixture), onDismiss = {}, onSelectTask = {}) }
        chooseThreadAction("First thread", "Archive")
        compose.waitUntil(5_000) {
            requests.any { it.method == "PATCH" && it.path == "/api/bots/${fixture.id}/tasks/first" }
        }
        val body = requests.single {
            it.method == "PATCH" && it.path == "/api/bots/${fixture.id}/tasks/first"
        }.body.readUtf8()
        assertTrue(Regex("""\{"archivedAt":\d+(\.\d+)?}""").matches(body), body)
        waitForError()
        compose.onNodeWithText("${fixture.name}'s threads").assertIsDisplayed()
    }

    @Test
    fun `delete requires confirmation and a failed current deletion can be retried`() {
        val attempts = AtomicInteger()
        answerAction = { request ->
            if (request.method == "DELETE" && attempts.incrementAndGet() > 1) {
                val surviving = fixture.copy(threadId = "second", tasks = fixture.tasks!!.drop(1))
                json("""{"bot":${CompanionJson.encodeToString(Bot.serializer(), surviving)}}""")
            } else MockResponse().setResponseCode(503)
        }
        var dismissed = 0
        var deletedCurrent = 0
        var selected: ChatTarget? = null
        mount {
            TaskSheet(
                Chat.BotChat(fixture), onDismiss = { dismissed++ },
                onSelectTask = { selected = it }, onDeletedCurrent = { deletedCurrent++ },
            )
        }

        chooseThreadAction("First thread", "Delete")
        compose.onNodeWithText("Delete thread?").assertIsDisplayed()
        compose.onNodeWithText("First thread").assertIsDisplayed()
        compose.onNodeWithText("This conversation will be deleted. Generated files are kept.").assertIsDisplayed()
        assertTrue(requests.none { it.method == "DELETE" })
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(requests.none { it.method == "DELETE" })
        chooseThreadAction("First thread", "Delete")
        compose.onNodeWithText("Delete", substring = false).performClick()
        waitForError()
        assertEquals(0, deletedCurrent)
        assertEquals(0, dismissed)
        compose.onNodeWithText("Delete thread?").assertIsDisplayed()
        compose.onNodeWithText("First thread").assertIsDisplayed()
        compose.onNodeWithText("This conversation will be deleted. Generated files are kept.").assertIsDisplayed()
        compose.onNodeWithText("Delete", substring = false).performClick()
        compose.waitUntil(5_000) { deletedCurrent == 1 }
        assertEquals(1, dismissed)
        assertNull(selected, "deleting the open bot conversation should leave it, not select a sibling")
        assertEquals(listOf("second"), scene.session.state.value.bot(fixture.id)?.tasks?.map { it.threadId })
        assertEquals(2, requests.count { it.method == "DELETE" && it.path == "/api/bots/${fixture.id}/tasks/first" })
    }

    @Test
    fun `snooze deadline uses the click time when its menu stays open across six pm`() {
        fun at(day: Int, hour: Int, minute: Int = 0) = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.SEPTEMBER, day, hour, minute, 0)
        }.timeInMillis
        var clock = at(14, 17, 59)
        mount {
            TaskSheet(Chat.BotChat(fixture), onDismiss = {}, onSelectTask = {}, nowMillis = { clock })
        }
        chooseThreadAction("First thread", "Snooze")
        compose.onNodeWithText(SnoozeRules.UNTIL_SIX_PM).assertIsDisplayed()
        // This is deliberately not Compose state: time passes without a
        // server event or recomposition while the dialog remains open.
        compose.runOnIdle { clock = at(14, 18, 1) }
        compose.onNodeWithText(SnoozeRules.UNTIL_SIX_PM).performClick()
        waitForError()
        val request = requests.single { it.method == "PATCH" }
        assertEquals("/api/bots/${fixture.id}/tasks/first", request.path)
        assertEquals("""{"snoozedUntil":${at(15, 18)}}""", request.body.readUtf8())
    }

    @Test
    fun `a task that starts working under an open snooze dialog loses its presets`() {
        // The tapped snapshot was idle; the SSE frame lands afterwards, and
        // the dialog must follow the live task rather than that snapshot.
        val frames = MutableSharedFlow<StreamFrame>(extraBufferCapacity = 8)
        mount(events = {
            flow {
                emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                emitAll(frames)
            }
        }) {
            TaskSheet(Chat.BotChat(fixture), onDismiss = {}, onSelectTask = {})
        }

        chooseThreadAction("First thread", "Snooze")
        compose.onNodeWithText("Until new activity").assertIsDisplayed()

        val working = fixture.copy(tasks = fixture.tasks!!.map {
            if (it.threadId == "first") it.copy(busy = true, activity = "working") else it
        })
        compose.waitUntil(5_000) { frames.subscriptionCount.value > 0 }
        compose.runOnIdle { frames.tryEmit(StreamFrame(Frame.Bot(working), seq = 2)) }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Stop this thread before snoozing it.").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithText("Until new activity").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Until 6 PM").fetchSemanticsNodes().isEmpty())
        assertTrue(requests.none { it.method == "PATCH" })
    }

    @Test
    fun `the snooze target resolves the live task, never a routine run or a deleted thread`() {
        val routine = BotTask(threadId = "run", title = "Run", createdAt = 0.0, routineRunId = "internal")
        val bot = fixture.copy(tasks = fixture.tasks!! + routine)
        assertEquals("first", snoozeTarget(bot, "first")?.threadId)
        assertNull(snoozeTarget(bot, "run"), "routine executions were never rows")
        assertNull(snoozeTarget(fixture.copy(tasks = listOf(fixture.tasks!![1])), "first"))
    }

    private fun mount(
        bot: Bot = fixture,
        events: (Int) -> Flow<StreamFrame> = {
            flow {
                emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                awaitCancellation()
            }
        },
        content: @Composable () -> Unit,
    ) {
        scene = WiringScene(
            connection = Connection(id = "thread-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(listOf(bot), emptyList()),
            events = events,
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    val state by scene.session.state.collectAsState()
                    if (state.bot(bot.id) != null) content()
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitUntil(5_000) { scene.session.state.value.bot(bot.id) != null }
        compose.waitForIdle()
    }

    private fun openBotThreadSettings() {
        compose.onNode(hasText(fixture.name) and hasClickAction()).performClick()
    }

    private fun chooseThreadAction(thread: String, action: String) {
        compose.onNodeWithContentDescription("Actions for $thread").performClick()
        compose.onNodeWithText(action, substring = false).performClick()
    }

    private fun waitForError() {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(unavailable).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
