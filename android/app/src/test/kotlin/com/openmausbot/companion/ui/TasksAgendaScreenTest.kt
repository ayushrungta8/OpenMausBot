package com.openmausbot.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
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
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Fleet
import com.openmausbot.companion.core.Frame
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.StreamFrame
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
@OptIn(ExperimentalTestApi::class)
class TasksAgendaScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private val serverZone = "America/Los_Angeles"
    private val todayDate: LocalDate = LocalDate.parse(AgendaRules.today(serverZone))
    private val today: String = todayDate.toString()
    private val tomorrow: String = todayDate.plusDays(1).toString()
    private val weekStart: String = AgendaRules.weekStart(todayDate).toString()
    private val weekEnd: String = AgendaRules.addDays(weekStart, 6)!!

    private var agenda: (String, String) -> AgendaResponse = { from, to -> baseAgenda(from, to) }
    private var secondAgenda: (String, String) -> AgendaResponse = { from, to -> baseAgenda(from, to) }
    private var mutation: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(500) }
    private var connectedAppsOpens = 0

    @BeforeTest
    fun startServer() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val path = request.path.orEmpty()
                return when {
                    request.method == "GET" && path == "/api/config" -> json("{}")
                    request.method == "GET" && path == "/api/instances" -> json("""{"instances":[]}""")
                    request.method == "GET" && path.startsWith("/api/bots/bot-1/agenda") -> {
                        val from = request.requestUrl?.queryParameter("from") ?: today
                        val to = request.requestUrl?.queryParameter("to") ?: AgendaRules.addDays(from, 6)!!
                        val response = agenda(from, to)
                        json(CompanionJson.encodeToString(AgendaResponse.serializer(), response))
                    }
                    request.method == "GET" && path.startsWith("/api/bots/bot-2/agenda") -> {
                        val from = request.requestUrl?.queryParameter("from") ?: today
                        val to = request.requestUrl?.queryParameter("to") ?: AgendaRules.addDays(from, 6)!!
                        val response = secondAgenda(from, to)
                        json(CompanionJson.encodeToString(AgendaResponse.serializer(), response))
                    }
                    path.startsWith("/api/bots/bot-1/agenda/") || path.startsWith("/api/bots/bot-2/agenda/") -> mutation(request)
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
    fun `agenda groups by server day, keeps all-day dates and navigates weeks with Today`() {
        agenda = { from, to -> baseAgenda(from, to) }
        mutation = { successTaskMutation() }
        mount()
        waitForText("Holiday")

        assertTrue(compose.onAllNodesWithText("Tasks").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Los Angeles").assertIsDisplayed()
        compose.onAllNodesWithText("Times use $serverZone").assertCountEquals(0)
        compose.onNodeWithText("Holiday").assertIsDisplayed()
        compose.onNodeWithText("All day").assertIsDisplayed()
        compose.onNodeWithText("Evening review").assertIsDisplayed()
        compose.onNodeWithText("Room 2").assertIsDisplayed()
        compose.onNodeWithText("20:00").assertIsDisplayed()
        compose.onNodeWithText("21:00").assertIsDisplayed()
        compose.onNodeWithText("Today").assertDoesNotExist()
        compose.onNode(
            hasContentDescription(AgendaRules.accessibleDate(todayDate) + ", today") and isSelected(),
        ).assertIsDisplayed()

        compose.onNodeWithContentDescription(AgendaRules.accessibleDate(todayDate.plusDays(1))).performClick()
        waitForText("Tomorrow planning")
        compose.onNodeWithText("Holiday").assertDoesNotExist()
        compose.onNodeWithText(plannerDateHeading(todayDate.plusDays(1), today)).assertIsDisplayed()
        compose.onNodeWithText("Today").assertIsDisplayed().performClick()
        waitForText("Holiday")
        compose.onNodeWithText("Today").assertDoesNotExist()

        compose.onNodeWithContentDescription("Next week").performClick()
        val nextWeek = todayDate.plusDays(7)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(plannerDateHeading(nextWeek, today)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithText("No events").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous week").performClick()
        waitForText("Holiday")

        scrollToNode(hasText("2 left"))
        compose.onNodeWithText("2 left").assertIsDisplayed()
        scrollToNode(hasContentDescription("Complete Send report"))
        compose.onNodeWithContentDescription("Complete Send report").assertIsDisplayed()
        scrollToNode(hasContentDescription("Reopen Book flight"))
        compose.onNodeWithContentDescription("Reopen Book flight").assertIsDisplayed()
        compose.onAllNodesWithText("Inbox sweep").assertCountEquals(0)
        assertTrue(requests.any { it.path?.contains("/agenda") == true && it.path?.contains("from=") == true })
    }

    @Test
    fun `timed rows show 24-hour times in the displayed calendar zone even for remote events`() {
        val zone = ZoneId.of(serverZone)
        val morningStart = todayDate.atTime(9, 0).atZone(zone).toOffsetDateTime()
        val morningEnd = morningStart.plusHours(1).plusMinutes(15)
        val newYork = ZoneId.of("America/New_York")
        val remoteStart = todayDate.atTime(14, 0).atZone(newYork).toOffsetDateTime()
        val remoteEnd = remoteStart.plusHours(1)
        val morning = AgendaEvent(
            id = "e-morning",
            title = "Morning sync",
            allDay = false,
            start = morningStart.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            end = morningEnd.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            timeZone = serverZone,
            startMs = morningStart.toInstant().toEpochMilli().toDouble(),
            endMs = morningEnd.toInstant().toEpochMilli().toDouble(),
            location = "Room 1",
            calendarId = "primary",
            calendarName = "Primary",
        )
        val remote = AgendaEvent(
            id = "e-remote",
            title = "Remote planning",
            allDay = false,
            start = remoteStart.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            end = remoteEnd.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            timeZone = "America/New_York",
            startMs = remoteStart.toInstant().toEpochMilli().toDouble(),
            endMs = remoteEnd.toInstant().toEpochMilli().toDouble(),
            location = "Google Meet",
            calendarId = "primary",
            calendarName = "Primary",
        )
        agenda = { from, to -> baseAgenda(from, to).copy(events = listOf(morning, remote)) }
        mount()
        waitForText("Morning sync")
        compose.onNodeWithText("09:00").assertIsDisplayed()
        compose.onNodeWithText("10:15").assertIsDisplayed()
        compose.onNodeWithText("Remote planning").assertIsDisplayed()
        compose.onNodeWithText("11:00").assertIsDisplayed()
        compose.onNodeWithText("12:00").assertIsDisplayed()
        compose.onAllNodes(hasText("AM", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("PM", substring = true)).assertCountEquals(0)
        compose.onAllNodesWithText("9:00 AM").assertCountEquals(0)
        compose.onAllNodesWithText("2:00 PM").assertCountEquals(0)
    }

    @Test
    fun `read-only and disconnected sources explain themselves and route to Connected Apps`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                sources = AgendaSources(
                    googlecalendar = AgendaSourceStatus(
                        state = AgendaSourceState.READ_ONLY,
                        canRead = true,
                        canWrite = false,
                        retryable = false,
                        message = "Google Calendar is read-only for this bot.",
                    ),
                    googletasks = AgendaSourceStatus(
                        state = AgendaSourceState.NEEDS_CONNECTION,
                        canRead = false,
                        canWrite = false,
                        retryable = true,
                        message = "Connect Google Tasks on the computer to see it here.",
                    ),
                ),
                events = emptyList(),
                tasks = emptyList(),
            )
        }
        mount()
        waitForText("Read-only · Google Calendar")
        compose.onNodeWithText("Read-only · Google Calendar").performClick()
        waitForText("Google Calendar is read-only")
        compose.onNodeWithText(AgendaRules.READ_ONLY_FOOTER, substring = true).assertIsDisplayed()
        scrollToNode(hasText("Google Tasks needs connection"))
        compose.onNodeWithText("Connect Google Tasks on the computer to see it here.").assertIsDisplayed()

        compose.onAllNodesWithText("Connected Apps")[0].performClick()
        assertEquals(1, connectedAppsOpens)

        val before = requests.count { it.method == "GET" && it.path?.startsWith("/api/bots/bot-1/agenda") == true }
        compose.onNodeWithText("Retry").performClick()
        compose.waitUntil(5_000) {
            requests.count { it.method == "GET" && it.path?.startsWith("/api/bots/bot-1/agenda") == true } > before
        }
        assertTrue(requests.any { it.method == "GET" && it.path?.startsWith("/api/bots/bot-1/agenda") == true })
    }

    @Test
    fun `read-only calendar and tasks still show their rows and open read-only details`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                sources = AgendaSources(
                    googlecalendar = AgendaSourceStatus(
                        state = AgendaSourceState.READ_ONLY,
                        canRead = true,
                        canWrite = false,
                        retryable = false,
                        message = "Google Calendar is read-only for this bot.",
                    ),
                    googletasks = AgendaSourceStatus(
                        state = AgendaSourceState.READ_ONLY,
                        canRead = true,
                        canWrite = false,
                        retryable = false,
                        message = "Google Tasks is read-only for this bot.",
                    ),
                ),
            )
        }
        mount()
        waitForText("Holiday")
        waitForText("Read-only · 2 sources")
        compose.onNodeWithText("Read-only · 2 sources").performClick()
        waitForText("Google Calendar is read-only")
        compose.onNodeWithText("Google Calendar is read-only").assertIsDisplayed()
        compose.onNodeWithText("Holiday").assertIsDisplayed()
        compose.onAllNodesWithText("Add event").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Edit Holiday").assertCountEquals(0)

        compose.onNodeWithText("Holiday").performClick()
        waitForText("Event details")
        compose.onNode(
            hasText("Holiday") and SemanticsMatcher.expectValue(SemanticsProperties.Disabled, Unit),
        ).assertIsDisplayed()
        compose.onAllNodesWithText("Save").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel").assertCountEquals(0)
        compose.onNodeWithText("Close").performClick()
        waitForAbsent("Event details")

        scrollToNode(hasText("Google Tasks is read-only"))
        compose.onNodeWithText("Google Tasks is read-only").assertIsDisplayed()
        scrollToNode(hasText("All lists"))
        compose.onNodeWithText("All lists").assertIsDisplayed()
        scrollToNode(hasText("Send report"))
        compose.onNodeWithText("Send report").assertIsDisplayed()
        compose.onAllNodesWithText("Before noon").assertCountEquals(0)
        compose.onAllNodesWithText("Add task").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Complete Send report").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Reopen Book flight").assertCountEquals(0)
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).assertCountEquals(0)

        compose.onNodeWithText("Send report").performClick()
        waitForText("Task details")
        compose.onNodeWithText("Before noon").assertIsDisplayed()
        compose.onAllNodesWithText("Edit").assertCountEquals(0)
        compose.onAllNodesWithText("Complete").assertCountEquals(0)
        compose.onNodeWithText("Close").performClick()
        waitForAbsent("Task details")

        scrollToNode(hasText("Book flight"))
        compose.onNodeWithText("Book flight").performClick()
        waitForText("Task details")
        compose.onNodeWithText("Completed").assertIsDisplayed()
        compose.onAllNodesWithText("Edit").assertCountEquals(0)
        compose.onAllNodesWithText("Reopen").assertCountEquals(0)
        compose.onNodeWithText("Close").performClick()
        waitForAbsent("Task details")
        assertTrue(requests.none { it.method == "PATCH" || it.method == "POST" || it.method == "DELETE" })
    }

    @Test
    fun `unavailable and failing sources retry and recover`() {
        var recovered = false
        agenda = { from, to ->
            if (recovered) baseAgenda(from, to)
            else baseAgenda(from, to).copy(
                sources = AgendaSources(
                    googlecalendar = AgendaSourceStatus(
                        state = AgendaSourceState.UNAVAILABLE,
                        message = "Google Calendar is off for this bot.",
                    ),
                    googletasks = AgendaSourceStatus(
                        state = AgendaSourceState.ERROR,
                        retryable = true,
                        message = "Tasks did not answer.",
                    ),
                ),
                events = emptyList(),
                tasks = emptyList(),
            )
        }
        mount()
        waitForText("Google Calendar is unavailable")
        compose.onNodeWithText("Google Calendar is off for this bot.").assertIsDisplayed()
        scrollToNode(hasText("Couldn’t load Google Tasks"))
        compose.onNodeWithText("Tasks did not answer.").assertIsDisplayed()
        recovered = true
        compose.onAllNodesWithText("Retry")[0].performClick()
        waitForText("Holiday")
        compose.onNodeWithText("Couldn’t load Google Tasks").assertDoesNotExist()
    }

    @Test
    fun `a failed agenda load offers Retry and recovers`() {
        var first = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when {
                    request.path?.startsWith("/api/bots/bot-1/agenda") == true && request.method == "GET" && first -> {
                        first = false
                        MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json")
                            .setBody("""{"error":"unavailable"}""")
                    }
                    request.method == "GET" && request.path == "/api/config" -> json("{}")
                    request.method == "GET" && request.path == "/api/instances" -> json("""{"instances":[]}""")
                    request.method == "GET" && request.path?.startsWith("/api/bots/bot-1/agenda") == true -> {
                        val from = request.requestUrl?.queryParameter("from") ?: today
                        val to = request.requestUrl?.queryParameter("to") ?: AgendaRules.addDays(from, 6)!!
                        json(CompanionJson.encodeToString(AgendaResponse.serializer(), baseAgenda(from, to)))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mount()
        waitForText("Couldn’t load tasks")
        compose.onNodeWithText("Check the connection to your computer and try again.").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        waitForText("Holiday")
    }

    @Test
    fun `offline notice appears when the stream drops while the agenda cannot load`() {
        agenda = { from, to -> baseAgenda(from, to) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when {
                    request.method == "GET" && request.path == "/api/config" -> json("{}")
                    request.method == "GET" && request.path == "/api/instances" -> json("""{"instances":[]}""")
                    request.method == "GET" && request.path?.startsWith("/api/bots/bot-1/agenda") == true ->
                        MockResponse().setResponseCode(503)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mount(
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    throw IOException("Lost the connection.")
                }
            },
        )
        compose.waitUntil(5_000) { scene.session.status.value is Session.Status.Offline }
        waitForText("Couldn’t load tasks")
        compose.onNodeWithText("Lost the connection.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun `source filter and task list filter narrow the visible sections`() {
        mount()
        waitForText("Holiday")
        scrollToNode(hasText("Send report"))
        compose.onNodeWithText("Send report").assertIsDisplayed()

        chooseSources("Calendar only")
        waitForText("Holiday")
        compose.onNodeWithText("Google Tasks").assertDoesNotExist()
        compose.onAllNodesWithText("Send report").assertCountEquals(0)
        compose.onNodeWithText("Holiday").assertIsDisplayed()

        chooseSources("Tasks only")
        waitForText("Google Tasks")
        compose.onNodeWithText("Google Calendar").assertDoesNotExist()
        compose.onAllNodesWithText("Holiday").assertCountEquals(0)
        scrollToNode(hasText("Send report"))
        compose.onNodeWithText("Send report").assertIsDisplayed()

        chooseSources("All sources")
        waitForText("Google Calendar")
        compose.onNodeWithText("Holiday").assertIsDisplayed()

        scrollToNode(hasText("All lists"))
        compose.onNodeWithText("All lists").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Work").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(
            hasText("Work") and SemanticsMatcher.keyNotDefined(SemanticsProperties.Role),
        ).performClick()
        waitForText("Design review")
        compose.onNodeWithText("1 left").assertIsDisplayed()
        compose.onAllNodesWithText("Send report").assertCountEquals(0)
        compose.onAllNodesWithText("Inbox sweep").assertCountEquals(0)
    }

    @Test
    fun `empty agenda shows empty calendar and tasks with no count`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                calendars = emptyList(),
                events = emptyList(),
                taskLists = emptyList(),
                tasks = emptyList(),
            )
        }
        mount()
        waitForText("No events")
        compose.onNodeWithText(AgendaRules.NO_EVENTS_DESCRIPTION).assertIsDisplayed()
        scrollToNode(hasText("No tasks"))
        compose.onNodeWithText(AgendaRules.NO_TASKS_DESCRIPTION).assertIsDisplayed()
        compose.onAllNodesWithText("All done").assertCountEquals(0)
        compose.onAllNodesWithText("0 left").assertCountEquals(0)
    }

    @Test
    fun `task completion failure offers Retry and reopen sends the task back`() {
        val onlyTask = task(id = "t-1", title = "Send report", dueDate = today, notes = "Before noon")
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(onlyTask),
            )
        }
        var patches = 0
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/tasks/t-1") {
                patches += 1
                when (patches) {
                    1 -> errorResponse(502, "Tasks did not answer.", "error", "googletasks", retryable = true)
                    else -> {
                        val status = if (patches == 2) "completed" else "needsAction"
                        val saved = onlyTask.copy(
                            status = status,
                            completed = if (status == "completed") "2026-12-15T12:00:00.000Z" else null,
                        )
                        json(CompanionJson.encodeToString(com.openmausbot.companion.core.AgendaTaskResponse.serializer(), com.openmausbot.companion.core.AgendaTaskResponse(saved)))
                    }
                }
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasContentDescription("Complete Send report"))
        compose.onNodeWithContentDescription("Complete Send report").performClick()
        waitForText("Tasks did not answer.")
        compose.onNodeWithText("Retry").assertIsDisplayed()
        compose.onNodeWithContentDescription("Complete Send report").assertIsDisplayed()

        compose.onNodeWithText("Retry").performClick()
        waitForNode(hasContentDescription("Reopen Send report"))
        compose.onNodeWithText("All done").assertIsDisplayed()
        compose.onNodeWithContentDescription("Reopen Send report").performClick()
        waitForNode(hasContentDescription("Complete Send report"))
        compose.onNodeWithText("1 left").assertIsDisplayed()

        val bodies = requests.filter {
            it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/tasks/t-1"
        }.map { body(it) }
        assertEquals(3, bodies.size)
        assertEquals(JsonPrimitive("@default"), bodies[0].getValue("listId"))
        assertEquals(JsonPrimitive("completed"), bodies[0].getValue("status"))
        assertEquals(JsonPrimitive("completed"), bodies[1].getValue("status"))
        assertEquals(JsonPrimitive("needsAction"), bodies[2].getValue("status"))
    }

    @Test
    fun `task details open and editing keeps the list and sends the task patch`() {
        val onlyTask = task(id = "t-1", title = "Send report", dueDate = today, notes = "Before noon")
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks"), AgendaTaskList("work", "Work")),
                tasks = listOf(onlyTask),
            )
        }
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/tasks/t-1") {
                val updated = onlyTask.copy(title = "Send final report")
                json(CompanionJson.encodeToString(com.openmausbot.companion.core.AgendaTaskResponse.serializer(), com.openmausbot.companion.core.AgendaTaskResponse(updated)))
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasText("Send report"))
        compose.onNodeWithText("Send report").assertIsDisplayed()
        compose.onAllNodesWithText("Before noon").assertCountEquals(0)
        compose.onNodeWithText("Send report").performClick()
        waitForText("Task details")
        compose.onNodeWithText("Before noon").assertIsDisplayed()
        compose.onNode(hasText("My Tasks") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText("Pending").assertIsDisplayed()
        compose.onNodeWithText("Edit").performClick()
        waitForText("Edit task")
        compose.onNode(hasSetTextAction() and hasText("Send report")).performTextReplacement("Send final report")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Send final report")
        waitForAbsent("Edit task")

        val patch = body(
            requests.single { it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/tasks/t-1" },
        )
        assertEquals(JsonPrimitive("Send final report"), patch.getValue("title"))
        assertEquals(JsonPrimitive(today), patch.getValue("dueDate"))
        assertEquals(JsonPrimitive("@default"), patch.getValue("listId"))
        assertEquals(JsonPrimitive("Before noon"), patch.getValue("notes"))
    }

    @Test
    fun `new task validates, keeps the draft on failure and retries with the same body`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = emptyList(),
            )
        }
        var posts = 0
        mutation = { request ->
            if (request.method == "POST" && request.path == "/api/bots/bot-1/agenda/tasks") {
                posts += 1
                if (posts == 1) {
                    errorResponse(502, "Tasks did not answer.", "error", "googletasks", retryable = true)
                } else {
                    val created = task(
                        id = "t-new",
                        title = "Renew passport",
                        dueDate = today,
                        notes = "Bring photos",
                    )
                    json(
                        """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), created)}}""",
                    ).setResponseCode(201)
                }
            } else MockResponse().setResponseCode(404)
        }
        mount { TasksAgendaScreen(onBack = null, onHome = {}) }
        waitForText("Google Tasks")
        compose.onNodeWithContentDescription("Create").performClick()
        compose.onNodeWithText("Add task").performClick()
        waitForText("New task")

        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Add a title for this task.")
        assertTrue(requests.none { it.method == "POST" })

        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Renew passport")
        fields[2].performTextInput("Bring photos")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Tasks did not answer.")
        compose.onNodeWithText("Retry").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Renew passport")).assertIsDisplayed()
        assertEquals(1, requests.count { it.method == "POST" })

        compose.onNodeWithText("Retry").performScrollTo().performClick()
        waitForText("Renew passport")
        waitForAbsent("New task")
        compose.onNodeWithText("1 left").assertIsDisplayed()

        val bodies = requests.filter { it.method == "POST" && it.path == "/api/bots/bot-1/agenda/tasks" }
            .map { body(it) }
        assertEquals(2, bodies.size)
        val expected: Map<String, kotlinx.serialization.json.JsonElement> = mapOf(
            "title" to JsonPrimitive("Renew passport"),
            "dueDate" to JsonPrimitive(today),
            "notes" to JsonPrimitive("Bring photos"),
            "listId" to JsonPrimitive("@default"),
        )
        assertEquals(expected, bodies[0])
        assertEquals(bodies[0], bodies[1])
    }

    @Test
    fun `new timed event validates, preserves the draft on failure and retries`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                calendars = listOf(AgendaCalendar("primary", "Primary", primary = true, writable = true, owned = true)),
                events = emptyList(),
                taskLists = emptyList(),
                tasks = emptyList(),
            )
        }
        var posts = 0
        mutation = { request ->
            if (request.method == "POST" && request.path == "/api/bots/bot-1/agenda/events") {
                posts += 1
                if (posts == 1) {
                    errorResponse(503, "Calendar did not answer.", "error", "googlecalendar", retryable = true)
                } else {
                    val start = todayDate.atTime(11, 0).atZone(ZoneId.of(serverZone)).toOffsetDateTime()
                    val end = start.plusMinutes(30)
                    val saved = AgendaEvent(
                        id = "e-new",
                        title = "Dentist",
                        allDay = false,
                        start = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                        end = end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                        timeZone = serverZone,
                        startMs = start.toInstant().toEpochMilli().toDouble(),
                        endMs = end.toInstant().toEpochMilli().toDouble(),
                        location = "Clinic",
                        calendarId = "primary",
                        calendarName = "Primary",
                    )
                    json(
                        """{"event":${CompanionJson.encodeToString(AgendaEvent.serializer(), saved)}}""",
                    ).setResponseCode(201)
                }
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("No events")
        scrollToNode(hasText("Add event"))
        compose.onNodeWithText("Add event").performClick()
        waitForText("New event")

        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Add a title for this event.")
        assertTrue(requests.none { it.method == "POST" })

        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Dentist")
        fields[3].performTextReplacement("11:00")
        fields[4].performTextReplacement("10:00")
        fields[5].performTextInput("Clinic")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("The end time must be after the start time.")
        assertTrue(requests.none { it.method == "POST" })

        fields[4].performTextReplacement("11:30")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Calendar did not answer.")
        compose.onNodeWithText("Retry").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Dentist")).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Clinic")).assertIsDisplayed()

        compose.onNodeWithText("Retry").performScrollTo().performClick()
        waitForText("Dentist")
        waitForAbsent("New event")
        compose.onNodeWithText("Clinic").assertIsDisplayed()

        val bodies = requests.filter { it.method == "POST" && it.path == "/api/bots/bot-1/agenda/events" }
            .map { body(it) }
        assertEquals(2, bodies.size)
        val event = bodies[0]
        assertEquals(JsonPrimitive("Dentist"), event.getValue("title"))
        assertEquals(JsonPrimitive(today), event.getValue("date"))
        assertEquals(JsonPrimitive(false), event.getValue("allDay"))
        assertEquals(JsonPrimitive("11:00"), event.getValue("start"))
        assertEquals(JsonPrimitive("11:30"), event.getValue("end"))
        assertEquals(JsonPrimitive(serverZone), event.getValue("timeZone"))
        assertEquals(JsonPrimitive("Clinic"), event.getValue("location"))
        assertEquals(JsonPrimitive("primary"), event.getValue("calendarId"))
        assertFalse("endDate" in event)
        assertEquals(event, bodies[1])
    }

    @Test
    fun `new all-day event sends date strings without shifting the day`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                calendars = listOf(AgendaCalendar("primary", "Primary", primary = true, writable = true, owned = true)),
                events = emptyList(),
                taskLists = emptyList(),
                tasks = emptyList(),
            )
        }
        mutation = { request ->
            if (request.method == "POST" && request.path == "/api/bots/bot-1/agenda/events") {
                val saved = AgendaEvent(
                    id = "e-all-day",
                    title = "Company holiday",
                    allDay = true,
                    start = today,
                    end = AgendaRules.addDays(today, 1)!!,
                    timeZone = serverZone,
                    calendarId = "primary",
                    calendarName = "Primary",
                )
                json(
                    """{"event":${CompanionJson.encodeToString(AgendaEvent.serializer(), saved)}}""",
                ).setResponseCode(201)
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("No events")
        scrollToNode(hasText("Add event"))
        compose.onNodeWithText("Add event").performClick()
        waitForText("New event")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("Company holiday")
        compose.onNodeWithText("All day").performClick()
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Company holiday")
        waitForAbsent("New event")
        compose.onNodeWithText("All day").assertIsDisplayed()

        val event = body(requests.single { it.method == "POST" && it.path == "/api/bots/bot-1/agenda/events" })
        assertEquals(JsonPrimitive("Company holiday"), event.getValue("title"))
        assertEquals(JsonPrimitive(today), event.getValue("date"))
        assertEquals(JsonPrimitive(true), event.getValue("allDay"))
        assertEquals(JsonPrimitive(tomorrow), event.getValue("endDate"))
        assertEquals(JsonPrimitive(serverZone), event.getValue("timeZone"))
        assertFalse("start" in event)
        assertFalse("end" in event)
    }

    @Test
    fun `editing a timed event converts it to the server timezone and preserves the calendar`() {
        val original = timedEvent()
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = listOf(original),
                tasks = emptyList(),
                taskLists = emptyList(),
            )
        }
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/events/e-evening") {
                val saved = original.copy(title = "Evening review updated")
                json(
                    """{"event":${CompanionJson.encodeToString(AgendaEvent.serializer(), saved)}}""",
                )
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Evening review")
        compose.onNodeWithText("Evening review").performClick()
        waitForText("Edit event")
        compose.onNode(hasSetTextAction() and hasText("Evening review")).performTextReplacement("Evening review updated")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Edit event").fetchSemanticsNodes().isEmpty()
        }
        waitForText("Evening review updated")

        val patch = body(
            requests.single { it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/events/e-evening" },
        )
        assertEquals(JsonPrimitive("Evening review updated"), patch.getValue("title"))
        assertEquals(JsonPrimitive(today), patch.getValue("date"))
        assertEquals(JsonPrimitive("20:00"), patch.getValue("start"))
        assertEquals(JsonPrimitive("21:00"), patch.getValue("end"))
        assertEquals(JsonPrimitive(serverZone), patch.getValue("timeZone"))
        assertEquals(JsonPrimitive("primary"), patch.getValue("calendarId"))
        assertFalse("endDate" in patch)
    }

    @Test
    fun `new overnight timed event sends an end date and spans both days`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                calendars = listOf(AgendaCalendar("primary", "Primary", primary = true, writable = true, owned = true)),
                events = emptyList(),
                taskLists = emptyList(),
                tasks = emptyList(),
            )
        }
        mutation = { request ->
            if (request.method == "POST" && request.path == "/api/bots/bot-1/agenda/events") {
                val start = todayDate.atTime(22, 0).atZone(ZoneId.of(serverZone)).toOffsetDateTime()
                val end = todayDate.plusDays(1).atTime(2, 0).atZone(ZoneId.of(serverZone)).toOffsetDateTime()
                val saved = AgendaEvent(
                    id = "e-night",
                    title = "Red eye",
                    allDay = false,
                    start = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    end = end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    timeZone = serverZone,
                    startMs = start.toInstant().toEpochMilli().toDouble(),
                    endMs = end.toInstant().toEpochMilli().toDouble(),
                    calendarId = "primary",
                    calendarName = "Primary",
                )
                json(
                    """{"event":${CompanionJson.encodeToString(AgendaEvent.serializer(), saved)}}""",
                ).setResponseCode(201)
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("No events")
        scrollToNode(hasText("Add event"))
        compose.onNodeWithText("Add event").performClick()
        waitForText("New event")
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Red eye")
        fields[3].performTextReplacement("22:00")
        fields[4].performTextReplacement("02:00")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("The end time must be after the start time.")
        assertTrue(requests.none { it.method == "POST" })

        fields[2].performTextReplacement(tomorrow)
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Red eye")
        waitForAbsent("New event")

        val event = body(requests.single { it.method == "POST" && it.path == "/api/bots/bot-1/agenda/events" })
        assertEquals(JsonPrimitive("Red eye"), event.getValue("title"))
        assertEquals(JsonPrimitive(today), event.getValue("date"))
        assertEquals(JsonPrimitive(tomorrow), event.getValue("endDate"))
        assertEquals(JsonPrimitive("22:00"), event.getValue("start"))
        assertEquals(JsonPrimitive("02:00"), event.getValue("end"))
        assertEquals(JsonPrimitive(serverZone), event.getValue("timeZone"))

        compose.onNodeWithContentDescription(AgendaRules.accessibleDate(todayDate.plusDays(1))).performClick()
        waitForText(plannerDateHeading(todayDate.plusDays(1), today))
        compose.onNodeWithText("Red eye").assertIsDisplayed()
    }

    @Test
    fun `truncated sources show a brief notice while still listing items`() {
        agenda = { from, to -> baseAgenda(from, to).copy(truncatedSources = listOf("googlecalendar")) }
        mount()
        waitForText("Holiday")
        scrollToNode(hasText(AgendaRules.TRUNCATED_NOTICE))
        compose.onNodeWithText(AgendaRules.TRUNCATED_NOTICE).assertIsDisplayed()
    }

    @Test
    fun `editing an undated task keeps it undated when saving notes`() {
        val onlyTask = task(id = "t-4", title = "Inbox sweep", dueDate = null)
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(onlyTask),
            )
        }
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/tasks/t-4") {
                val updated = onlyTask.copy(notes = "Call bank")
                json(
                    """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), updated)}}""",
                )
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Google Tasks")
        compose.onNodeWithText("All open").performClick()
        compose.waitForIdle()
        scrollToNode(hasText("Inbox sweep"))
        compose.onNodeWithText("Inbox sweep").performClick()
        waitForText("Task details")
        compose.onNodeWithText("No due date").assertIsDisplayed()
        compose.onNodeWithText("Edit").performClick()
        waitForText("Edit task")
        compose.onAllNodes(hasSetTextAction() and hasText(today)).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction())[2].performTextInput("Call bank")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForAbsent("Edit task")

        val patch = body(
            requests.single { it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/tasks/t-4" },
        )
        assertEquals(JsonPrimitive("Inbox sweep"), patch.getValue("title"))
        assertEquals(JsonPrimitive("Call bank"), patch.getValue("notes"))
        assertFalse("dueDate" in patch)
    }

    @Test
    fun `clearing a task's due date sends a null due date`() {
        val onlyTask = task(id = "t-1", title = "Send report", dueDate = today, notes = "Before noon")
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(onlyTask),
            )
        }
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/tasks/t-1") {
                val updated = onlyTask.copy(dueDate = null, due = null)
                json(
                    """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), updated)}}""",
                )
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasText("Send report"))
        compose.onNodeWithText("Send report").performClick()
        waitForText("Task details")
        compose.onNodeWithText("Edit").performClick()
        waitForText("Edit task")
        compose.onNode(hasSetTextAction() and hasText(today)).performTextReplacement("")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForAbsent("Edit task")

        val patch = body(
            requests.single { it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/tasks/t-1" },
        )
        assertEquals(JsonPrimitive("Send report"), patch.getValue("title"))
        assertTrue("dueDate" in patch)
        assertEquals(JsonNull, patch.getValue("dueDate"))
    }

    @Test
    fun `new task keeps the prefilled day but can be created without a due date`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = emptyList(),
            )
        }
        mutation = { request ->
            if (request.method == "POST" && request.path == "/api/bots/bot-1/agenda/tasks") {
                val created = task(id = "t-new", title = "Undated task", dueDate = null)
                json(
                    """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), created)}}""",
                ).setResponseCode(201)
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Google Tasks")
        compose.onNodeWithText("All open").performClick()
        compose.waitForIdle()
        scrollToNode(hasText("Add task"))
        compose.onNodeWithText("Add task").performClick()
        waitForText("New task")
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Undated task")
        fields[1].performTextReplacement("")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitForText("Undated task")
        waitForAbsent("New task")

        val created = body(requests.single { it.method == "POST" && it.path == "/api/bots/bot-1/agenda/tasks" })
        assertEquals(JsonPrimitive("Undated task"), created.getValue("title"))
        assertFalse("dueDate" in created)
    }

    @Test
    fun `completion finishing after switching bots does not update the other bot`() {
        val botOneTask = task(id = "t-1", title = "Send report", dueDate = today)
        val botTwoTask = task(id = "t-1", title = "Bot two task", dueDate = today)
        agenda = { from, to ->
            baseAgenda(from, to).copy(events = emptyList(), tasks = listOf(botOneTask))
        }
        secondAgenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(botTwoTask),
            )
        }
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/tasks/t-1") {
                val saved = botOneTask.copy(status = "completed", completed = "2026-12-15T12:00:00.000Z")
                json(
                    """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), saved)}}""",
                ).setBodyDelay(600, TimeUnit.MILLISECONDS)
            } else MockResponse().setResponseCode(404)
        }
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasContentDescription("Complete Send report"))
        compose.onNodeWithContentDescription("Complete Send report").performClick()
        waitForNode(hasText("Saving…"))
        switchBot("Editor")
        waitForText("Bot two task")
        TimeUnit.MILLISECONDS.sleep(900)
        compose.waitForIdle()
        waitForNode(hasContentDescription("Complete Bot two task"))
        compose.onNodeWithText("Bot two task").assertIsDisplayed()
        compose.onAllNodesWithText("Send report").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Reopen Bot two task").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Reopen Send report").assertCountEquals(0)
        assertTrue(requests.any { it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/tasks/t-1" })
    }

    @Test
    fun `another bot's task can be toggled while the first bot's completion is pending`() {
        val botOneTask = task(id = "t-1", title = "Send report", dueDate = today)
        val botTwoTask = task(id = "t-1", title = "Bot two task", dueDate = today)
        val botOneDone = java.util.concurrent.atomic.AtomicBoolean(false)
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                tasks = listOf(
                    if (botOneDone.get()) {
                        botOneTask.copy(status = "completed", completed = "2026-12-15T12:00:00.000Z")
                    } else {
                        botOneTask
                    },
                ),
            )
        }
        secondAgenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(botTwoTask),
            )
        }
        mutation = { request ->
            when {
                request.method == "PATCH" && request.path == "/api/bots/bot-1/agenda/tasks/t-1" -> {
                    botOneDone.set(true)
                    val saved = botOneTask.copy(status = "completed", completed = "2026-12-15T12:00:00.000Z")
                    json(
                        """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), saved)}}""",
                    ).setBodyDelay(600, TimeUnit.MILLISECONDS)
                }
                request.method == "PATCH" && request.path == "/api/bots/bot-2/agenda/tasks/t-1" -> {
                    val saved = botTwoTask.copy(status = "completed", completed = "2026-12-15T12:05:00.000Z")
                    json(
                        """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), saved)}}""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasContentDescription("Complete Send report"))
        compose.onNodeWithContentDescription("Complete Send report").performClick()
        waitForNode(hasText("Saving…"))
        switchBot("Editor")
        waitForText("Bot two task")
        scrollToNode(hasContentDescription("Complete Bot two task"))
        compose.onNodeWithContentDescription("Complete Bot two task").performClick()
        waitForNode(hasContentDescription("Reopen Bot two task"))
        TimeUnit.MILLISECONDS.sleep(900)
        compose.waitForIdle()
        waitForNode(hasContentDescription("Reopen Bot two task"))
        compose.onAllNodesWithContentDescription("Complete Bot two task").assertCountEquals(0)
        compose.onAllNodesWithText("Send report").assertCountEquals(0)

        switchBot("Scout")
        waitForText("Send report")
        waitForNode(hasContentDescription("Reopen Send report"))
        compose.onAllNodesWithContentDescription("Complete Send report").assertCountEquals(0)
        compose.onAllNodesWithText("Bot two task").assertCountEquals(0)
        assertTrue(requests.any { it.method == "PATCH" && it.path == "/api/bots/bot-1/agenda/tasks/t-1" })
        assertTrue(requests.any { it.method == "PATCH" && it.path == "/api/bots/bot-2/agenda/tasks/t-1" })
    }

    @Test
    fun `by date and all open filter tasks while completed tasks stay on their date`() {
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasText("2 left"))
        compose.onNodeWithText("2 left").assertIsDisplayed()
        scrollToNode(hasText("Book flight"))
        compose.onNodeWithText("Book flight").assertIsDisplayed()
        compose.onAllNodesWithText("Inbox sweep").assertCountEquals(0)
        compose.onAllNodesWithText("Future task").assertCountEquals(0)

        scrollToNode(hasText("All open"))
        compose.onNodeWithText("All open").performClick()
        scrollToNode(hasText("4 left"))
        compose.onNodeWithText("4 left").assertIsDisplayed()
        scrollToNode(hasText("Inbox sweep"))
        compose.onNodeWithText("Inbox sweep").assertIsDisplayed()
        compose.onNodeWithText("My Tasks · No date").assertIsDisplayed()
        scrollToNode(hasText("Future task"))
        compose.onNodeWithText("Future task").assertIsDisplayed()
        compose.onAllNodesWithText("Book flight").assertCountEquals(0)
        compose.onAllNodesWithText("Before noon").assertCountEquals(0)

        scrollToNode(hasText("All lists"))
        compose.onNodeWithText("All lists").performClick()
        waitForText("Work")
        compose.onNode(
            hasText("Work") and SemanticsMatcher.keyNotDefined(SemanticsProperties.Role),
        ).performClick()
        waitForText("Design review")
        compose.onNodeWithText("1 left").assertIsDisplayed()
        compose.onAllNodesWithText("Inbox sweep").assertCountEquals(0)

        scrollToNode(hasText("By date"))
        compose.onNodeWithText("By date").performClick()
        waitForText("Design review")
        compose.onNodeWithText("1 left").assertIsDisplayed()
        compose.onAllNodesWithText("Inbox sweep").assertCountEquals(0)
    }

    @Test
    fun `event rows hide raw account emails and show a concise timezone`() {
        val email = "owner@example.com"
        val emailEvent = AgendaEvent(
            id = "e-email",
            title = "Email event",
            allDay = true,
            start = today,
            end = tomorrow,
            calendarId = "primary",
            calendarName = email,
        )
        val meetEvent = AgendaEvent(
            id = "e-meet",
            title = "Meet event",
            allDay = true,
            start = today,
            end = tomorrow,
            location = "Google Meet",
            calendarId = "primary",
            calendarName = email,
        )
        agenda = { from, to -> baseAgenda(from, to).copy(events = listOf(emailEvent, meetEvent)) }
        mount()
        waitForText("Email event")
        waitForText("Meet event")
        compose.onAllNodesWithText(email).assertCountEquals(0)
        compose.onNodeWithText("Google Meet").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Google Calendar").fetchSemanticsNodes().size >= 2)
        compose.onNodeWithText("Los Angeles").assertIsDisplayed()
        compose.onAllNodesWithText("Times use $serverZone").assertCountEquals(0)
    }

    @Test
    fun `long task notes stay out of the list and appear in details`() {
        val longNote = "From a voice note: dilute one part white vinegar to three parts water and soak for 30 to 60 minutes."
        val onlyTask = task(id = "t-1", title = "Vinegar soak", dueDate = today, notes = longNote)
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(onlyTask),
            )
        }
        mount()
        waitForText("Google Tasks")
        scrollToNode(hasText("Vinegar soak"))
        compose.onNodeWithText("Vinegar soak").assertIsDisplayed()
        compose.onAllNodesWithText("From a voice note", substring = true).assertCountEquals(0)
        compose.onNodeWithText("My Tasks").assertIsDisplayed()
        compose.onNodeWithText("Vinegar soak").performClick()
        waitForText("Task details")
        compose.onNodeWithText(longNote).assertExists()
    }

    @Test
    fun `selected bot survives leaving and returning to tasks`() {
        val editorTask = task(id = "t-9", title = "Editor task", dueDate = today)
        secondAgenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(editorTask),
            )
        }
        var showTasks by mutableStateOf(true)
        mount(content = {
            if (showTasks) {
                TasksAgendaScreen(
                    onBack = null,
                    onOpenConnectedApps = { connectedAppsOpens += 1 },
                )
            } else {
                Text("Away")
            }
        })
        waitForText("Holiday")
        switchBot("Editor")
        waitForText("Bot: Editor")
        scrollToNode(hasText("Editor task"))
        compose.onNodeWithText("Editor task").assertIsDisplayed()

        compose.runOnIdle { showTasks = false }
        waitForText("Away")
        compose.runOnIdle { showTasks = true }
        waitForText("Bot: Editor")
        scrollToNode(hasText("Editor task"))
        compose.onNodeWithText("Editor task").assertIsDisplayed()

        switchBot("Scout")
        waitForText("Holiday")
        compose.onNodeWithText("Bot: Scout").assertIsDisplayed()
    }

    private fun mount(
        events: (Int) -> Flow<StreamFrame> = {
            flow {
                emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                awaitCancellation()
            }
        },
        content: @Composable () -> Unit = {
            TasksAgendaScreen(
                onBack = null,
                onOpenConnectedApps = { connectedAppsOpens += 1 },
            )
        },
    ) {
        val bots = listOf(
            bot("bot-1", "Scout"),
            bot("bot-2", "Editor"),
        )
        scene = WiringScene(
            connection = Connection(id = "agenda-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(bots, emptyList()),
            events = events,
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    val state by scene.session.state.collectAsState()
                    if (state.bot("bot-1") != null) content()
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitUntil(5_000) { scene.session.state.value.bot("bot-1") != null }
        compose.waitForIdle()
    }

    private fun bot(id: String, name: String) = Bot(
        id = id,
        threadId = "thread-$id",
        name = name,
        title = "research",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("instance-1", "model-1"),
        createdAt = 0.0,
    )

    private fun baseAgenda(from: String, to: String) = AgendaResponse(
        timeZone = serverZone,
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
                start = today,
                end = tomorrow,
                location = "Home",
                calendarId = "primary",
                calendarName = "Primary",
            ),
            timedEvent(),
            AgendaEvent(
                id = "e-tomorrow",
                title = "Tomorrow planning",
                allDay = false,
                start = todayDate.plusDays(1).atTime(9, 0).atZone(ZoneId.of(serverZone))
                    .toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                end = todayDate.plusDays(1).atTime(10, 0).atZone(ZoneId.of(serverZone))
                    .toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                timeZone = serverZone,
                calendarId = "primary",
                calendarName = "Primary",
            ),
        ),
        taskLists = listOf(
            AgendaTaskList("work", "Work"),
            AgendaTaskList("@default", "My Tasks"),
        ),
        tasks = listOf(
            task("t-1", "Send report", dueDate = today, notes = "Before noon"),
            task("t-2", "Book flight", dueDate = today, status = "completed"),
            task("t-3", "Design review", dueDate = today, listId = "work"),
            task("t-4", "Inbox sweep", dueDate = null),
            task("t-5", "Future task", dueDate = tomorrow),
        ),
    )

    private fun timedEvent(): AgendaEvent {
        val start = todayDate.atTime(LocalTime.of(20, 0)).atZone(ZoneId.of(serverZone)).toOffsetDateTime()
        val end = start.plusHours(1)
        return AgendaEvent(
            id = "e-evening",
            title = "Evening review",
            allDay = false,
            start = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            end = end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            timeZone = serverZone,
            startMs = start.toInstant().toEpochMilli().toDouble(),
            endMs = end.toInstant().toEpochMilli().toDouble(),
            location = "Room 2",
            calendarId = "primary",
            calendarName = "Primary",
        )
    }

    private fun task(
        id: String,
        title: String,
        dueDate: String?,
        listId: String = "@default",
        notes: String? = null,
        status: String = "needsAction",
    ) = AgendaTask(
        id = id,
        listId = listId,
        title = title,
        notes = notes,
        dueDate = dueDate,
        status = status,
        completed = if (status == "completed") "2026-12-15T12:00:00.000Z" else null,
    )

    private fun successTaskMutation(): MockResponse = MockResponse().setResponseCode(404)

    private fun chooseSources(label: String) {
        compose.onNodeWithContentDescription("Calendar and task sources").performClick()
        waitForText("Filters")
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun switchBot(name: String) {
        compose.onNodeWithContentDescription("Calendar and task sources").performClick()
        waitForText("Filters")
        compose.onNodeWithText("Bot: $name").performClick()
        compose.waitForIdle()
    }

    private fun waitForText(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForAbsent(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitForNode(matcher: SemanticsMatcher) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun scrollToNode(matcher: SemanticsMatcher) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToNode(matcher)
    }

    private fun errorResponse(
        status: Int,
        message: String,
        code: String,
        source: String,
        retryable: Boolean,
    ): MockResponse = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody("""{"error":"$message","code":"$code","source":"$source","retryable":$retryable}""")

    private fun body(request: RecordedRequest): JsonObject =
        CompanionJson.parseToJsonElement(request.body.readUtf8()) as JsonObject

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
