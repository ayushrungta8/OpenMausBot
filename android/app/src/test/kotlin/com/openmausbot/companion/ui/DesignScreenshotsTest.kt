package com.openmausbot.companion.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.openmausbot.companion.core.AgendaCalendar
import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaResponse
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaSources
import com.openmausbot.companion.core.AgendaTask
import com.openmausbot.companion.core.AgendaTaskList
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.AutomationLine
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.InboxOrigin
import com.openmausbot.companion.core.InboxRow
import com.openmausbot.companion.core.InboxSender
import com.openmausbot.companion.core.InboxView
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Fleet
import com.openmausbot.companion.core.Frame
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Routine
import com.openmausbot.companion.core.RoutineRun
import com.openmausbot.companion.core.RoutineSchedule
import com.openmausbot.companion.core.RoutinesResponse
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.StreamFrame
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class DesignScreenshotsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val sceneIds = AtomicInteger()
    private var threadMessages: List<Message> = emptyList()

    @BeforeTest
    fun startServer() {
        threadMessages = emptyList()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val route = request.path.orEmpty().substringBefore('?')
                return when {
                    request.method == "GET" && route == "/api/config" -> json("{}")
                    request.method == "GET" && route == "/api/instances" -> json("""{"instances":[]}""")
                    request.method == "GET" && route == "/api/limit-resets" -> json("""{"engines":[]}""")
                    request.method == "GET" && route == "/api/tts/voices" -> json("""{"voices":[]}""")
                    request.method == "GET" && route == "/api/routines" ->
                        json(CompanionJson.encodeToString(RoutinesResponse.serializer(), sampleRoutines()))
                    request.method == "GET" && route == "/api/agenda" -> {
                        val from = request.requestUrl?.queryParameter("from") ?: today
                        val to = request.requestUrl?.queryParameter("to")
                            ?: AgendaRules.addDays(from, 6)
                            ?: from
                        json(CompanionJson.encodeToString(AgendaResponse.serializer(), sampleAgenda(from, to)))
                    }
                    request.method == "GET" && route.startsWith("/api/threads/") && route.endsWith("/messages") -> {
                        val encoded = threadMessages.joinToString(",") {
                            CompanionJson.encodeToString(Message.serializer(), it)
                        }
                        json("""{"messages":[$encoded],"hasMore":false}""")
                    }
                    request.method == "POST" && route == "/api/inbox/ask/done" -> json("""{"rows":[]}""")
                    request.method == "GET" && route == "/api/search" -> json("""{"hits":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @AfterTest
    fun stopServer() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun botSettings() {
        val ryan = ryanBot()
        val dark = mutableStateOf(false)
        mount(Fleet(listOf(ryan), emptyList()), dark) {
            ChatScreen(
                destination = Destination.Chat(ChatTarget.Bot(ryan.id, ryan.threadId)),
                onResolved = {},
                onBack = {},
                onOpenComputer = {},
                onOpenOverview = {},
            )
        }

        waitForText(ryan.name)
        compose.onNode(hasText(ryan.name) and hasClickAction()).performClick()
        waitForText("Bot settings")
        waitForContentDescription("Ryan avatar")

        assertEquals("purple", ryan.color)
        compose.onNodeWithText("Bot settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Ryan avatar").assertIsDisplayed()
        assertWithinScreen(compose.onNodeWithText("Bot settings").fetchSemanticsNode(), "Bot settings title")
        assertWithinScreen(compose.onNodeWithContentDescription("Ryan avatar").fetchSemanticsNode(), "Ryan avatar")

        val avatar = avatarBounds("Ryan avatar")
        val (light, darkBitmap) = capturePair("bot-settings", dark, expectOverlay = true)
        assertPurpleMascot(light, avatar)
        assertPurpleMascot(darkBitmap, avatar)
    }

    @Test
    fun home() {
        val ryan = fixtureBot(
            id = RYAN_ID,
            name = "Ryan",
            title = "Operations lead",
            color = "purple",
            threadId = RYAN_THREAD,
            messages = listOf(
                Message("ryan-1", Message.Role.USER, Message.Kind.TEXT, 1_000.0, text = "Can you get the launch notes ready?"),
                Message("ryan-2", Message.Role.BOT, Message.Kind.TEXT, 2_000.0, text = "Drafted three bullets for review."),
            ),
        ).copy(pinned = true)
        val scout = fixtureBot(
            id = SCOUT_ID,
            name = "Scout",
            title = "Research",
            color = "green",
            messages = listOf(Message("scout-1", Message.Role.BOT, Message.Kind.TEXT, 3_000.0, text = "Found two upstream fixes.")),
        ).copy(unread = true)
        val editor = fixtureBot(
            id = "editor",
            name = "Editor",
            title = "Product writer",
            color = "orange",
            messages = listOf(Message("editor-1", Message.Role.BOT, Message.Kind.TEXT, 2_500.0, text = "The release note is ready to review.")),
        )
        val field = fixtureBot(
            id = "field",
            name = "Field notes",
            title = "Support",
            color = "blue",
            messages = listOf(Message("field-1", Message.Role.BOT, Message.Kind.TEXT, 2_200.0, text = "Condensed the afternoon call notes.")),
        )
        val dark = mutableStateOf(false)
        mount(Fleet(listOf(ryan, scout, editor, field), emptyList()), dark) {
            RosterScreen(CompanionNavigator())
        }

        waitForText("Chats")
        waitForText(ryan.name)
        compose.onNodeWithText("Chats").assertIsDisplayed()
        compose.onNodeWithContentDescription("Search chats").assertIsDisplayed()
        compose.onNode(hasText("Home") and !hasClickAction()).assertIsDisplayed()
        compose.onNodeWithText("Tasks").assertIsDisplayed()
        compose.onNodeWithText(ryan.name).assertIsDisplayed()
        compose.onNodeWithText(scout.name).assertIsDisplayed()
        compose.onNodeWithText(editor.name).assertIsDisplayed()
        compose.onNodeWithText(field.name).assertIsDisplayed()
        assertWithinScreen(compose.onNode(hasText("Home") and !hasClickAction()).fetchSemanticsNode(), "Home title")
        assertWithinScreen(compose.onNodeWithText(ryan.name).fetchSemanticsNode(), "Ryan row")
        assertWithinScreen(compose.onNode(hasText("Home") and hasClickAction()).fetchSemanticsNode(), "Home tab")

        capturePair("home", dark, expectOverlay = false)
    }

    @Test
    fun attention() {
        val question = "Should I move the planning call to Friday?"
        val now = System.currentTimeMillis().toDouble()
        val request = Message(
            "ask", Message.Role.BOT, Message.Kind.TEXT, now,
            text = "Thursday overlaps with the offsite.\n\n$question",
            automation = AutomationLine(
                routineId = "calendar", runId = "run", name = "Calendar review",
                needsYou = true, question = question,
            ),
        )
        threadMessages = listOf(
            Message("first", Message.Role.USER, Message.Kind.TEXT, now - 60_000, text = "Check my calendar for conflicts."),
            request,
        )
        val ryan = ryanBot().copy(
            messages = threadMessages, activity = "waiting-on-you",
            tasks = listOf(BotTask(RYAN_THREAD, "Main chat", 0.0, activity = "waiting-on-you")),
        )
        val inbox = WaitingInbox().apply {
            view = InboxView(listOf(InboxRow(
                request.id, "ask", "needs-you", InboxSender(ryan.name),
                InboxOrigin(ryan.id, RYAN_THREAD, "Main chat", messageId = request.id), question, request.at,
            )))
        }
        val dark = mutableStateOf(false)
        val nav = CompanionNavigator()
        mount(Fleet(listOf(ryan), emptyList()), dark) {
            CompositionLocalProvider(LocalWaitingInbox provides inbox) {
                when (val screen = nav.current) {
                    is Destination.Chat -> ChatScreen(
                        destination = screen, onResolved = {}, onBack = {}, onOpenComputer = {}, onOpenOverview = {},
                    )
                    else -> RosterScreen(nav)
                }
            }
        }
        waitForText(question)
        compose.onNodeWithText(question).assertIsDisplayed()
        capturePair("attention-home", dark, expectOverlay = false)
        compose.onNodeWithContentDescription("Updates, 1 waiting").performClick()
        compose.waitForIdle()
        capturePair("attention-updates", dark, expectOverlay = true)
        compose.onNode(hasText(question) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        waitForContentDescription("Start call")
        assertEquals(request.id, (nav.current as Destination.Chat).messageId)
        capturePair("attention-chat", dark, expectOverlay = false)
        compose.onNodeWithText("Reply").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextReplacement("Friday is fine")
        compose.onNodeWithText("Dismiss").performClick()
        compose.waitUntil(5_000) { inbox.view?.rows?.isEmpty() == true }
        compose.onNodeWithText("Reply").assertDoesNotExist()
        compose.onNodeWithText("Friday is fine").assertIsDisplayed()
    }

    @Test
    fun chat() {
        threadMessages = listOf(
            Message("m1", Message.Role.USER, Message.Kind.TEXT, 1_000.0, text = "Can you prepare the launch notes for tomorrow?"),
            Message("m2", Message.Role.BOT, Message.Kind.TEXT, 2_000.0, text = "I checked the release checklist and drafted a short summary."),
            Message("m3", Message.Role.USER, Message.Kind.TEXT, 3_000.0, text = "Keep it to three bullets and flag anything blocked."),
            Message(
                "m4",
                Message.Role.BOT,
                Message.Kind.TEXT,
                4_000.0,
                text = "Launch notes\n\n• Build 1.2 is signed and ready for review.\n• Store listing copy is complete.\n• Android screenshots still need a final pass.",
            ),
        )
        val ryan = ryanBot().copy(messages = null)
        val dark = mutableStateOf(false)
        mount(Fleet(listOf(ryan), emptyList()), dark) {
            ChatScreen(
                destination = Destination.Chat(ChatTarget.Bot(ryan.id, ryan.threadId)),
                onResolved = {},
                onBack = {},
                onOpenComputer = {},
                onOpenOverview = {},
            )
        }

        waitForText("Android screenshots still need a final pass.", substring = true)
        val inHeader = SemanticsMatcher("in the chat header") { it.boundsInRoot.top < 72f }
        val chatTitle = compose.onNode(hasText(ryan.name) and hasClickAction() and inHeader)
        chatTitle.assertIsDisplayed()
        compose.onNodeWithText("Can you prepare the launch notes for tomorrow?").assertIsDisplayed()
        compose.onNodeWithText("Android screenshots still need a final pass.", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Start call").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        val reply = compose.onNodeWithText("Android screenshots still need a final pass.", substring = true)
            .fetchSemanticsNode().boundsInRoot
        val composer = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        assertTrue(reply.bottom <= composer.top + 1f, "reply should stay above the composer: reply=$reply composer=$composer")
        assertWithinScreen(chatTitle.fetchSemanticsNode(), "Chat title")
        assertWithinScreen(compose.onNode(hasSetTextAction()).fetchSemanticsNode(), "Chat composer")

        capturePair("chat", dark, expectOverlay = false)
    }

    @Test
    fun picker() {
        val ryan = ryanBot().copy(
            threadId = RYAN_THREAD,
            mainThreadId = RYAN_THREAD,
            messages = emptyList(),
            tasks = listOf(
                BotTask(threadId = RYAN_THREAD, title = "Launch notes", createdAt = 4.0, updatedAt = 4.0),
                BotTask(threadId = "release", title = "Release checklist", createdAt = 3.0, updatedAt = 3.0),
                BotTask(threadId = "design", title = "Design notes", createdAt = 2.0, updatedAt = 2.0),
                BotTask(threadId = "memo", title = "Older memo", createdAt = 1.0, updatedAt = 1.0, archivedAt = 1.0),
            ),
        )
        val dark = mutableStateOf(false)
        mount(Fleet(listOf(ryan), emptyList()), dark) {
            TaskSheet(Chat.BotChat(ryan), onDismiss = {}, onSelectTask = {})
        }

        waitForText("Threads")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasSetTextAction() and hasText("Search threads"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val search = compose.onNode(hasSetTextAction() and hasText("Search threads"))
        search.assertIsDisplayed()
        search.performTextReplacement("zzz")
        waitForText("No threads found")
        compose.onNode(hasSetTextAction()).performTextReplacement("notes")
        waitForText("Design notes")
        compose.onNodeWithText("Launch notes").assertIsDisplayed()
        compose.onNodeWithText("Design notes").assertIsDisplayed()
        compose.onNodeWithText("Release checklist").assertDoesNotExist()
        assertWithinScreen(compose.onNodeWithText("Launch notes").fetchSemanticsNode(), "Main thread row")
        assertWithinScreen(compose.onNodeWithText("Design notes").fetchSemanticsNode(), "Filtered thread row")
        assertWithinScreen(compose.onNode(hasSetTextAction()).fetchSemanticsNode(), "Thread search field")

        capturePair("picker", dark, expectOverlay = true)
    }

    @Test
    fun tasks() {
        val dark = mutableStateOf(false)
        val ryan = ryanBot().copy(messages = null)
        val scout = fixtureBot(id = SCOUT_ID, name = "Scout", title = "Research", color = "green")
        mount(Fleet(listOf(ryan, scout), emptyList()), dark) {
            TasksAgendaScreen(onBack = null, onHome = {})
        }

        waitForText("Holiday")
        waitForText("Evening review")
        waitForText("Los Angeles")
        compose.onNodeWithText("Today", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Holiday").assertIsDisplayed()
        compose.onNodeWithText("Evening review").assertIsDisplayed()
        compose.onNodeWithText("Los Angeles").assertIsDisplayed()
        compose.onNodeWithText("Bot:", substring = true).assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("Tasks").fetchSemanticsNodes().isNotEmpty())
        assertWithinScreen(compose.onNodeWithText("Holiday").fetchSemanticsNode(), "Holiday event")
        assertWithinScreen(compose.onNodeWithText("Evening review").fetchSemanticsNode(), "Evening event")

        capturePair("tasks", dark, expectOverlay = false)

        scrollToText("Send report")
        compose.onNodeWithText("Send report").assertIsDisplayed()
    }

    @Test
    fun routines() {
        val dark = mutableStateOf(false)
        val ryan = ryanBot().copy(messages = null)
        val scout = fixtureBot(id = SCOUT_ID, name = "Scout", title = "Research", color = "green")
        mount(Fleet(listOf(ryan, scout), emptyList()), dark) {
            RoutinesScreen(
                botId = ryan.id,
                onBack = {},
                onOpenChat = {},
            )
        }

        waitForText("Routines")
        waitForText("Daily schedule")
        waitForText("Daily block 1")
        compose.onNodeWithText("Routines").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bot scope: ${ryan.name},", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Daily schedule").assertIsDisplayed()
        compose.onNodeWithText("Daily block 1").assertIsDisplayed()
        compose.onNodeWithText("Other bot routine").assertDoesNotExist()
        assertWithinScreen(compose.onNodeWithText("Routines").fetchSemanticsNode(), "Routines title")
        assertWithinScreen(compose.onNodeWithText("Daily block 1").fetchSemanticsNode(), "First routine row")

        capturePair("routines", dark, expectOverlay = false)

        scrollToText("Daily block 7")
        compose.onNodeWithText("Daily block 7").assertIsDisplayed()
        compose.onNodeWithText("History").performClick()
        waitForText("Digest receipt")
        scrollToText("Digest receipt")
        compose.onNodeWithText("Digest receipt").assertIsDisplayed()
    }

    private fun mount(
        fleet: Fleet,
        dark: MutableState<Boolean>,
        content: @Composable () -> Unit,
    ) {
        val connectionId = "design-fixture-${sceneIds.incrementAndGet()}"
        val wiring = WiringScene(
            connection = Connection(
                id = connectionId,
                name = "Offline fixture",
                host = "127.0.0.1",
                port = server.port,
            ),
            fleet = fleet,
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene = wiring
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides wiring.environment) {
                CompanionTheme(darkTheme = dark.value) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        val state by wiring.session.state.collectAsState()
                        if (fleet.bots.all { state.bot(it.id) != null }) content()
                    }
                }
            }
        }
        compose.runOnIdle { wiring.session.connect() }
        compose.waitUntil(5_000) {
            wiring.session.status.value == Session.Status.Live &&
                fleet.bots.all { wiring.session.state.value.bot(it.id) != null }
        }
        compose.waitForIdle()
    }

    private fun capturePair(
        prefix: String,
        dark: MutableState<Boolean>,
        expectOverlay: Boolean,
    ): Pair<Bitmap, Bitmap> {
        setDark(dark, false)
        val light = capture("$prefix-light.png", expectOverlay)
        setDark(dark, true)
        val darkBitmap = capture("$prefix-dark.png", expectOverlay)
        assertTrue(
            averageLuminance(light) > averageLuminance(darkBitmap) + 15.0,
            "$prefix light and dark captures did not differ",
        )
        return light to darkBitmap
    }

    private fun setDark(dark: MutableState<Boolean>, value: Boolean) {
        compose.runOnIdle { dark.value = value }
        compose.waitForIdle()
    }

    private fun capture(name: String, expectOverlay: Boolean): Bitmap {
        compose.waitForIdle()
        lateinit var result: Bitmap
        compose.runOnIdle {
            val activityRoot = compose.activity.window.decorView.rootView
            val views = windowViews().filter { it.width > 0 && it.height > 0 }
            val overlay = views.lastOrNull { it !== activityRoot }
            if (expectOverlay) {
                assertTrue(overlay != null, "$name expected a separate dialog or sheet window")
            }
            val target = overlay ?: activityRoot
            assertEquals(SCREEN_WIDTH_PX, target.width, "$name window width")
            assertEquals(SCREEN_HEIGHT_PX, target.height, "$name window height")

            val bitmap = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val drawable = if (overlay != null) {
                val start = views.indexOfFirst { it === activityRoot }
                if (start >= 0) views.drop(start) else views
            } else {
                listOf(activityRoot)
            }
            drawable.forEach { view ->
                canvas.save()
                view.draw(canvas)
                canvas.restore()
            }

            assertImage(bitmap, name)
            val file = File("build/outputs/design-screenshots/$name")
            file.parentFile?.mkdirs()
            file.outputStream().use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "$name PNG encoding failed")
            }
            assertTrue(file.length() > 0, "$name was not written")
            result = bitmap
        }
        return result
    }

    private fun windowViews(): List<View> {
        val globalClass = Class.forName("android.view.WindowManagerGlobal")
        val global = globalClass.getMethod("getInstance").invoke(null)!!
        val raw = runCatching {
            globalClass.getMethod("getWindowViews").invoke(global)
        }.getOrElse {
            globalClass.getDeclaredField("mViews").apply { isAccessible = true }.get(global)
        }
        @Suppress("UNCHECKED_CAST")
        return (raw as? List<View>).orEmpty()
    }

    private fun assertImage(bitmap: Bitmap, name: String) {
        assertEquals(SCREEN_WIDTH_PX, bitmap.width, "$name bitmap width")
        assertEquals(SCREEN_HEIGHT_PX, bitmap.height, "$name bitmap height")
        val colors = HashSet<Int>()
        var drawn = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (AndroidColor.alpha(pixel) != 0) drawn++
                colors += pixel
                x += 5
            }
            y += 5
        }
        assertTrue(colors.size >= 12, "$name looks blank (${colors.size} sampled colours)")
        assertTrue(drawn > 500, "$name has too few drawn pixels ($drawn)")
    }

    private fun averageLuminance(bitmap: Bitmap): Double {
        var sum = 0.0
        var count = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (AndroidColor.alpha(pixel) != 0) {
                    sum += 0.2126 * AndroidColor.red(pixel) +
                        0.7152 * AndroidColor.green(pixel) +
                        0.0722 * AndroidColor.blue(pixel)
                    count++
                }
                x += 6
            }
            y += 6
        }
        return if (count == 0) 0.0 else sum / count
    }

    private fun assertPurpleMascot(bitmap: Bitmap, bounds: Rect) {
        val left = floor(bounds.left).toInt().coerceIn(0, bitmap.width - 1)
        val top = floor(bounds.top).toInt().coerceIn(0, bitmap.height - 1)
        val right = ceil(bounds.right).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = ceil(bounds.bottom).toInt().coerceIn(top + 1, bitmap.height)
        var purple = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                if (AndroidColor.alpha(pixel) >= 200) {
                    val red = AndroidColor.red(pixel)
                    val green = AndroidColor.green(pixel)
                    val blue = AndroidColor.blue(pixel)
                    if (blue > red + 8 && red > green + 4 && blue > 80) purple++
                }
                x++
            }
            y++
        }
        assertTrue(purple > 50, "expected purple mascot pixels inside $bounds, found $purple")
    }

    private fun avatarBounds(description: String): Rect =
        compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot

    private fun assertWithinScreen(node: SemanticsNode, label: String) {
        val bounds = node.boundsInRoot
        assertTrue(bounds.width > 0f && bounds.height > 0f, "$label has empty bounds: $bounds")
        assertTrue(
            bounds.left >= -1f &&
                bounds.top >= -1f &&
                bounds.right <= SCREEN_WIDTH_PX + 1f &&
                bounds.bottom <= SCREEN_HEIGHT_PX + 1f,
            "$label is clipped: $bounds",
        )
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForContentDescription(description: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun scrollToText(text: String) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToNode(hasText(text))
    }

    private fun ryanBot(): Bot = fixtureBot(
        id = RYAN_ID,
        name = "Ryan",
        title = "Operations lead",
        color = "purple",
        threadId = RYAN_THREAD,
    )

    private fun fixtureBot(
        id: String,
        name: String,
        title: String,
        color: String,
        threadId: String = "$id-main",
        messages: List<Message>? = null,
        tasks: List<BotTask>? = null,
        createdAt: Double = 1_000.0,
    ): Bot = Bot(
        id = id,
        threadId = threadId,
        name = name,
        title = title,
        description = "Synthetic fixture bot for design screenshots.",
        notifications = true,
        color = color,
        unread = false,
        modelSelection = ModelSelection("instance-1", "model-1"),
        createdAt = createdAt,
        messages = messages,
        tasks = tasks,
    )

    private fun sampleRoutines(): RoutinesResponse {
        val schedules = (1..7).map { index ->
            Routine(
                id = "r-$index",
                name = "Daily block $index",
                prompt = "Synthetic check $index",
                botId = RYAN_ID,
                runOn = "maus",
                enabled = true,
                schedule = RoutineSchedule.daily("%02d:00".format(6 + index), listOf(1, 2, 3, 4, 5, 6, 0)),
                durationMinutes = 30,
                nextRunAt = FUTURE_NEXT_RUN + index * 3_600_000.0,
                createdAt = 0.0,
                updatedAt = 0.0,
            )
        }
        val other = Routine(
            id = "r-other",
            name = "Other bot routine",
            prompt = "Synthetic other check",
            botId = SCOUT_ID,
            runOn = "maus",
            enabled = true,
            schedule = RoutineSchedule.daily("05:00", listOf(1, 2, 3, 4, 5, 6, 0)),
            durationMinutes = 30,
            nextRunAt = FUTURE_NEXT_RUN,
            createdAt = 0.0,
            updatedAt = 0.0,
        )
        val runs = listOf(
            RoutineRun(
                id = "run-1",
                routineId = "r-1",
                routineName = "Digest receipt",
                botId = RYAN_ID,
                runOn = "maus",
                scheduledFor = 1_700_000_000_000.0,
                status = "completed",
                manual = false,
                createdAt = 1_700_000_000_000.0,
            ),
            RoutineRun(
                id = "run-2",
                routineId = "r-2",
                routineName = "Other bot receipt",
                botId = SCOUT_ID,
                runOn = "maus",
                scheduledFor = 1_700_100_000_000.0,
                status = "completed",
                manual = false,
                createdAt = 1_700_100_000_000.0,
            ),
        )
        return RoutinesResponse(schedules + other, runs)
    }

    private fun sampleAgenda(from: String, to: String): AgendaResponse {
        val day = LocalDate.parse(today)
        val tomorrow = day.plusDays(1).toString()
        val start = day.atTime(20, 0).atZone(ZoneId.of(SERVER_ZONE)).toOffsetDateTime()
        val end = start.plusHours(1)
        return AgendaResponse(
            timeZone = SERVER_ZONE,
            from = from,
            to = to,
            sources = AgendaSources(
                googlecalendar = AgendaSourceStatus(
                    state = AgendaSourceState.READY,
                    canRead = true,
                    canWrite = true,
                    retryable = false,
                ),
                googletasks = AgendaSourceStatus(
                    state = AgendaSourceState.READY,
                    canRead = true,
                    canWrite = true,
                    retryable = false,
                ),
            ),
            calendars = listOf(
                AgendaCalendar(id = "primary", name = "Primary", primary = true, writable = true, owned = true),
            ),
            events = listOf(
                AgendaEvent(
                    id = "e-holiday",
                    title = "Holiday",
                    allDay = true,
                    start = day.toString(),
                    end = tomorrow,
                    location = "Home",
                    calendarId = "primary",
                    calendarName = "Primary",
                ),
                AgendaEvent(
                    id = "e-evening",
                    title = "Evening review",
                    allDay = false,
                    start = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    end = end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    timeZone = SERVER_ZONE,
                    startMs = start.toInstant().toEpochMilli().toDouble(),
                    endMs = end.toInstant().toEpochMilli().toDouble(),
                    location = "Room 2",
                    calendarId = "primary",
                    calendarName = "Primary",
                ),
            ),
            taskLists = listOf(
                AgendaTaskList("work", "Work"),
                AgendaTaskList("@default", "My Tasks"),
            ),
            tasks = listOf(
                AgendaTask(id = "t-1", title = "Send report", dueDate = day.toString(), notes = "Before noon"),
                AgendaTask(
                    id = "t-2",
                    title = "Book flight",
                    dueDate = day.toString(),
                    status = "completed",
                    completed = "2026-12-15T12:00:00.000Z",
                ),
                AgendaTask(id = "t-3", title = "Design review", dueDate = day.toString(), listId = "work"),
                AgendaTask(id = "t-4", title = "Inbox sweep", dueDate = null),
            ),
        )
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val RYAN_ID = "ryan"
        const val SCOUT_ID = "scout"
        const val RYAN_THREAD = "ryan-main"
        const val SCREEN_WIDTH_PX = 390
        const val SCREEN_HEIGHT_PX = 844
        const val SERVER_ZONE = "America/Los_Angeles"
        const val FUTURE_NEXT_RUN = 4_102_444_800_000.0
        val today: String = AgendaRules.today(SERVER_ZONE)
    }
}
