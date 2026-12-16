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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isToggleable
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
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Frame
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
    private var mutation: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(500) }
    private val connectedAppsOpens = mutableListOf<String>()
    private var agendaErrorCode: Int? = null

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
                    request.method == "GET" && path.startsWith("/api/agenda") -> {
                        agendaErrorCode?.let { return MockResponse().setResponseCode(it) }
                        val from = request.requestUrl?.queryParameter("from") ?: today
                        val to = request.requestUrl?.queryParameter("to") ?: AgendaRules.addDays(from, 6)!!
                        val response = agenda(from, to)
                        json(CompanionJson.encodeToString(AgendaResponse.serializer(), response))
                    }
                    path.startsWith("/api/agenda/") -> mutation(request)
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
        compose.onNodeWithText("Primary · Room 2").assertIsDisplayed()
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
        waitForText("No events")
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
    fun `read-only and disconnected sources connect without bot wording`() {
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
        waitForText("No events")
        waitForText("Read-only")
        compose.onAllNodesWithText("Read-only · Google Calendar").assertCountEquals(0)
        compose.onAllNodesWithText("Google Calendar is read-only for this bot.").assertCountEquals(0)
        compose.onAllNodesWithText("Connected Apps").assertCountEquals(0)
        compose.onAllNodesWithText("bot", substring = true, ignoreCase = true).assertCountEquals(0)
        scrollToNode(hasContentDescription("Connect Google Tasks"))
        compose.onNodeWithContentDescription("Connect Google Tasks").assertIsDisplayed().performClick()
        assertEquals(listOf("Google Tasks"), connectedAppsOpens)

        val before = requests.count { it.method == "GET" && it.path?.startsWith("/api/agenda") == true }
        compose.onNodeWithContentDescription("Refresh tasks").performClick()
        compose.waitUntil(5_000) {
            requests.count { it.method == "GET" && it.path?.startsWith("/api/agenda") == true } > before
        }
        assertTrue(requests.any { it.method == "GET" && it.path?.startsWith("/api/agenda") == true })
        assertTrue(requests.none { it.path?.startsWith("/api/bots/") == true })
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
        waitForText("Read-only")
        compose.onAllNodesWithText("All lists").assertCountEquals(0)
        compose.onAllNodesWithText("bot", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onNodeWithText("Holiday").assertIsDisplayed()
        compose.onAllNodesWithText("Add event").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Edit Holiday").assertCountEquals(0)

        compose.onNodeWithText("Holiday").performClick()
        waitForNode(hasText("Holiday") and hasAnyAncestor(isDialog()))
        val holiday = baseAgenda(today, weekEnd).events.first { it.id == "e-holiday" }
        compose.onNode(hasText("Read-only") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNode(hasText("Holiday") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText(AgendaRules.eventDetailWhen(holiday, serverZone)).assertIsDisplayed()
        compose.onNode(hasText("Home") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onAllNodesWithText("Save").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel").assertCountEquals(0)
        compose.onNodeWithContentDescription("Close").performClick()
        waitForNoDialog()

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
        compose.onNodeWithText("Google Tasks is read-only.").assertIsDisplayed()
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
    fun `read-only timed event details show one date range and hide missing metadata`() {
        val zone = ZoneId.of(serverZone)
        val start = todayDate.atTime(9, 0).atZone(zone).toOffsetDateTime()
        val end = start.plusHours(1)
        val email = "owner@example.com"
        val event = AgendaEvent(
            id = "e-readonly-timed",
            title = "Focus block",
            allDay = false,
            start = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            end = end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            timeZone = serverZone,
            startMs = start.toInstant().toEpochMilli().toDouble(),
            endMs = end.toInstant().toEpochMilli().toDouble(),
            location = null,
            calendarId = "primary",
            calendarName = email,
        )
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
                    googletasks = AgendaSourceStatus(state = AgendaSourceState.UNAVAILABLE),
                ),
                events = listOf(event),
                tasks = emptyList(),
                taskLists = emptyList(),
            )
        }
        mount()
        waitForText("Focus block")
        compose.onNodeWithText("Focus block").performClick()
        waitForNode(hasText("Focus block") and hasAnyAncestor(isDialog()))
        compose.onNode(hasText("Read-only") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNode(hasText("Focus block") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText(AgendaRules.eventDetailWhen(event, serverZone)).assertIsDisplayed()
        compose.onNodeWithText("2026-12-16").assertDoesNotExist()
        compose.onAllNodesWithText("Location").assertCountEquals(0)
        compose.onAllNodesWithText(email).assertCountEquals(0)
        compose.onNodeWithText(AgendaRules.shortTimeZone(serverZone) + " time").assertIsDisplayed()
        compose.onAllNodesWithText("Title").assertCountEquals(0)
        compose.onAllNodesWithText("End date").assertCountEquals(0)
        compose.onAllNodesWithText("Save").assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithContentDescription("Close").performClick()
        waitForNoDialog()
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
        waitForText("Google Calendar")
        compose.onNodeWithText("See your events here.").assertIsDisplayed()
        compose.onAllNodesWithText("Google Calendar is unavailable").assertCountEquals(0)
        compose.onAllNodesWithText("Google Calendar is off for this bot.").assertCountEquals(0)
        scrollToNode(hasText("Couldn’t load Google Tasks"))
        compose.onNodeWithText("Try again in a moment.").assertIsDisplayed()
        compose.onAllNodesWithText("Tasks did not answer.").assertCountEquals(0)
        compose.onAllNodesWithText("bot", substring = true, ignoreCase = true).assertCountEquals(0)
        recovered = true
        compose.onNodeWithText("Retry").performClick()
        waitForText("Holiday")
        compose.onNodeWithText("Couldn’t load Google Tasks").assertDoesNotExist()
    }
    @Test
    fun `an old server asks for an update without falling back to a bot`() {
        agendaErrorCode = 404
        mount()
        waitForText("Update MausBot on your computer to see your personal calendar and tasks.")
        assertFalse(requests.any { it.path.orEmpty().matches(Regex("/api/bots/.+/agenda.*")) })
    }

    @Test
    fun `loss of agenda access removes cached personal data`() {
        mount()
        waitForText("Holiday")
        agendaErrorCode = 403
        compose.onNodeWithContentDescription("Refresh tasks").performClick()
        waitForText("This phone doesn’t have access to your personal calendar and tasks. Check your pairing on the computer.")
        compose.onNodeWithText("Holiday").assertDoesNotExist()
    }

    @Test
    fun `a failed agenda load offers Retry and recovers`() {
        var first = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when {
                    request.path?.startsWith("/api/agenda") == true && request.method == "GET" && first -> {
                        first = false
                        MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json")
                            .setBody("""{"error":"unavailable"}""")
                    }
                    request.method == "GET" && request.path == "/api/config" -> json("{}")
                    request.method == "GET" && request.path == "/api/instances" -> json("""{"instances":[]}""")
                    request.method == "GET" && request.path?.startsWith("/api/agenda") == true -> {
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
                    request.method == "GET" && request.path?.startsWith("/api/agenda") == true ->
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
    fun `calendars and task lists filter independently with three calendars and three lists`() {
        agenda = { from, to -> multiAgenda(from, to) }
        mount()
        waitForText("Holiday")
        waitForText("Work sync")
        waitForText("Family dinner")

        openCalendarsAndLists()
        waitForText("Calendars")
        waitForText("Task lists")
        listOf("Primary", "Work", "Family", "My Tasks", "Projects", "Errands").forEach { label ->
            waitForText(label)
            compose.onNode(sheetChoiceRow(label)).assertIsDisplayed().assertIsOn()
        }
        compose.onNode(sheetChoiceRow("Work")).performClick()
        compose.onNode(sheetChoiceRow("Work")).assertIsOff()
        compose.onNode(sheetChoiceRow("Projects")).performClick()
        compose.onNode(sheetChoiceRow("Projects")).assertIsOff()
        compose.onNode(sheetChoiceRow("Primary")).assertIsOn()
        compose.onNode(sheetChoiceRow("My Tasks")).assertIsOn()
        closeCalendarsAndLists()

        waitForAbsent("Work sync")
        compose.onNodeWithText("Holiday").assertIsDisplayed()
        compose.onNodeWithText("Family dinner").assertIsDisplayed()
        scrollToNode(hasText("2 left"))
        compose.onNodeWithText("2 left").assertIsDisplayed()
        compose.onNodeWithText("Send report").assertIsDisplayed()
        scrollToNode(hasText("Buy milk"))
        compose.onNodeWithText("Buy milk").assertIsDisplayed()
        compose.onAllNodesWithText("Design review").assertCountEquals(0)
        compose.onAllNodesWithText("All lists").assertCountEquals(0)
        compose.onAllNodesWithText("bot", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun `chosen calendars and task lists persist when returning to tasks`() {
        agenda = { from, to -> multiAgenda(from, to) }
        var showTasks by mutableStateOf(true)
        mount(content = {
            if (showTasks) {
                TasksAgendaScreen(
                    onBack = null,
                    onOpenConnectedApps = { connectedAppsOpens += it },
                )
            } else {
                Text("Away")
            }
        })
        waitForText("Holiday")
        openCalendarsAndLists()
        compose.onNode(sheetChoiceRow("Work")).performClick()
        compose.onNode(sheetChoiceRow("Projects")).performClick()
        closeCalendarsAndLists()
        waitForAbsent("Work sync")

        compose.runOnIdle { showTasks = false }
        waitForText("Away")
        compose.runOnIdle { showTasks = true }
        waitForText("Holiday")
        compose.onAllNodesWithText("Work sync").assertCountEquals(0)
        openCalendarsAndLists()
        compose.onNode(sheetChoiceRow("Work")).assertIsOff()
        compose.onNode(sheetChoiceRow("Projects")).assertIsOff()
        compose.onNode(sheetChoiceRow("Family")).assertIsOn()
        closeCalendarsAndLists()
        scrollToNode(hasText("2 left"))
        compose.onNodeWithText("2 left").assertIsDisplayed()
    }
    @Test
    fun `empty agenda distinguishes missing calendars and lists from empty days`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                calendars = emptyList(),
                events = emptyList(),
                taskLists = emptyList(),
                tasks = emptyList(),
            )
        }
        mount()
        waitForText(AgendaRules.NO_CALENDARS_TITLE)
        compose.onNodeWithText(AgendaRules.NO_CALENDARS_DESCRIPTION).assertIsDisplayed()
        compose.onAllNodesWithText(AgendaRules.NO_EVENTS_TITLE).assertCountEquals(0)
        scrollToNode(hasText(AgendaRules.NO_TASK_LISTS_TITLE))
        compose.onNodeWithText(AgendaRules.NO_TASK_LISTS_DESCRIPTION).assertIsDisplayed()
        compose.onAllNodesWithText(AgendaRules.NO_TASKS_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("All done").assertCountEquals(0)
        compose.onAllNodesWithText("0 left").assertCountEquals(0)
    }

    @Test
    fun `hiding every calendar and list shows distinct selected empty states`() {
        agenda = { from, to -> multiAgenda(from, to) }
        mount()
        waitForText("Holiday")
        openCalendarsAndLists()
        listOf("Primary", "Work", "Family", "My Tasks", "Projects", "Errands").forEach { label ->
            compose.onNode(sheetChoiceRow(label)).performClick()
            compose.onNode(sheetChoiceRow(label)).assertIsOff()
        }
        closeCalendarsAndLists()
        waitForText(AgendaRules.NO_CALENDARS_SELECTED_TITLE)
        compose.onNodeWithText(AgendaRules.NO_CALENDARS_SELECTED_DESCRIPTION).assertIsDisplayed()
        compose.onAllNodesWithText(AgendaRules.NO_EVENTS_TITLE).assertCountEquals(0)
        scrollToNode(hasText(AgendaRules.NO_TASK_LISTS_SELECTED_TITLE))
        compose.onNodeWithText(AgendaRules.NO_TASK_LISTS_SELECTED_DESCRIPTION).assertIsDisplayed()
        compose.onAllNodesWithText(AgendaRules.NO_TASKS_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("2 left").assertCountEquals(0)
    }

    @Test
    fun `missing services each offer a Connect action`() {
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                sources = AgendaSources(
                    googlecalendar = AgendaSourceStatus(
                        state = AgendaSourceState.NEEDS_CONNECTION,
                        canRead = false,
                        canWrite = false,
                    ),
                    googletasks = AgendaSourceStatus(
                        state = AgendaSourceState.NOT_CONFIGURED,
                        canRead = false,
                        canWrite = false,
                    ),
                ),
                events = emptyList(),
                tasks = emptyList(),
            )
        }
        mount()
        waitForText("Google Calendar")
        waitForText("Google Tasks")
        scrollToNode(hasContentDescription("Connect Google Calendar"))
        compose.onNodeWithContentDescription("Connect Google Calendar").performClick()
        scrollToNode(hasContentDescription("Connect Google Tasks"))
        compose.onNodeWithContentDescription("Connect Google Tasks").performClick()
        assertEquals(listOf("Google Calendar", "Google Tasks"), connectedAppsOpens)
        compose.onAllNodesWithText(AgendaRules.NO_EVENTS_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText(AgendaRules.NO_TASKS_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText(AgendaRules.NO_CALENDARS_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText(AgendaRules.NO_TASK_LISTS_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("bot", substring = true, ignoreCase = true).assertCountEquals(0)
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
            if (request.method == "PATCH" && request.path == "/api/agenda/tasks/t-1") {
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
            it.method == "PATCH" && it.path == "/api/agenda/tasks/t-1"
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
            if (request.method == "PATCH" && request.path == "/api/agenda/tasks/t-1") {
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
            requests.single { it.method == "PATCH" && it.path == "/api/agenda/tasks/t-1" },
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
            if (request.method == "POST" && request.path == "/api/agenda/tasks") {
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

        val bodies = requests.filter { it.method == "POST" && it.path == "/api/agenda/tasks" }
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
            if (request.method == "POST" && request.path == "/api/agenda/events") {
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
        compose.onNodeWithText("Primary · Clinic").assertIsDisplayed()

        val bodies = requests.filter { it.method == "POST" && it.path == "/api/agenda/events" }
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
            if (request.method == "POST" && request.path == "/api/agenda/events") {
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

        val event = body(requests.single { it.method == "POST" && it.path == "/api/agenda/events" })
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
            if (request.method == "PATCH" && request.path == "/api/agenda/events/e-evening") {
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
            requests.single { it.method == "PATCH" && it.path == "/api/agenda/events/e-evening" },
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
            if (request.method == "POST" && request.path == "/api/agenda/events") {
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

        val event = body(requests.single { it.method == "POST" && it.path == "/api/agenda/events" })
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
    fun `truncated sources stay quiet while still listing items`() {
        agenda = { from, to -> baseAgenda(from, to).copy(truncatedSources = listOf("googlecalendar")) }
        mount()
        waitForText("Holiday")
        compose.onAllNodesWithText("Some items were not shown", substring = true).assertCountEquals(0)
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
            if (request.method == "PATCH" && request.path == "/api/agenda/tasks/t-4") {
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
            requests.single { it.method == "PATCH" && it.path == "/api/agenda/tasks/t-4" },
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
            if (request.method == "PATCH" && request.path == "/api/agenda/tasks/t-1") {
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
            requests.single { it.method == "PATCH" && it.path == "/api/agenda/tasks/t-1" },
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
            if (request.method == "POST" && request.path == "/api/agenda/tasks") {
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

        val created = body(requests.single { it.method == "POST" && it.path == "/api/agenda/tasks" })
        assertEquals(JsonPrimitive("Undated task"), created.getValue("title"))
        assertFalse("dueDate" in created)
    }

    @Test
    fun `hiding a task list keeps a pending completion when it returns`() {
        val workTask = task(id = "t-1", title = "Send report", dueDate = today, listId = "work")
        val homeTask = task(id = "t-2", title = "Book flight", dueDate = today)
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("work", "Projects"), AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(workTask, homeTask),
            )
        }
        mutation = { request ->
            if (request.method == "PATCH" && request.path == "/api/agenda/tasks/t-1") {
                val saved = workTask.copy(status = "completed", completed = "2026-12-15T12:00:00.000Z")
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
        openCalendarsAndLists()
        compose.onNode(sheetChoiceRow("Projects")).performClick()
        compose.onNode(sheetChoiceRow("Projects")).assertIsOff()
        closeCalendarsAndLists()
        TimeUnit.MILLISECONDS.sleep(900)
        compose.waitForIdle()
        openCalendarsAndLists()
        compose.onNode(sheetChoiceRow("Projects")).performClick()
        compose.onNode(sheetChoiceRow("Projects")).assertIsOn()
        closeCalendarsAndLists()
        scrollToNode(hasContentDescription("Reopen Send report"))
        compose.onNode(hasContentDescription("Reopen Send report")).assertIsDisplayed()
        compose.onNodeWithText("Send report").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Complete Send report").assertCountEquals(0)
        assertTrue(requests.any { it.method == "PATCH" && it.path == "/api/agenda/tasks/t-1" })
    }
    @Test
    fun `another list's task can be toggled while the first completion is pending`() {
        val workTask = task(id = "t-1", title = "Send report", dueDate = today, listId = "work")
        val homeTask = task(id = "t-2", title = "Book flight", dueDate = today)
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                events = emptyList(),
                taskLists = listOf(AgendaTaskList("work", "Projects"), AgendaTaskList("@default", "My Tasks")),
                tasks = listOf(workTask, homeTask),
            )
        }
        mutation = { request ->
            when {
                request.method == "PATCH" && request.path == "/api/agenda/tasks/t-1" -> {
                    val saved = workTask.copy(status = "completed", completed = "2026-12-15T12:00:00.000Z")
                    json(
                        """{"task":${CompanionJson.encodeToString(AgendaTask.serializer(), saved)}}""",
                    ).setBodyDelay(600, TimeUnit.MILLISECONDS)
                }
                request.method == "PATCH" && request.path == "/api/agenda/tasks/t-2" -> {
                    val saved = homeTask.copy(status = "completed", completed = "2026-12-15T12:05:00.000Z")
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
        scrollToNode(hasContentDescription("Complete Book flight"))
        compose.onNodeWithContentDescription("Complete Book flight").performClick()
        waitForNode(hasContentDescription("Reopen Book flight"))
        TimeUnit.MILLISECONDS.sleep(900)
        compose.waitForIdle()
        waitForNode(hasContentDescription("Reopen Send report"))
        compose.onAllNodesWithContentDescription("Complete Send report").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Complete Book flight").assertCountEquals(0)
        assertTrue(requests.any { it.method == "PATCH" && it.path == "/api/agenda/tasks/t-1" })
        assertTrue(requests.any { it.method == "PATCH" && it.path == "/api/agenda/tasks/t-2" })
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

        openCalendarsAndLists()
        compose.onNode(sheetChoiceRow("My Tasks")).performClick()
        compose.onNode(sheetChoiceRow("My Tasks")).assertIsOff()
        compose.onNode(sheetChoiceRow("Work")).assertIsOn()
        closeCalendarsAndLists()
        scrollToNode(hasText("Design review"))
        waitForText("Design review")
        compose.onNodeWithText("1 left").assertIsDisplayed()
        compose.onAllNodesWithText("Inbox sweep").assertCountEquals(0)
        compose.onAllNodesWithText("All lists").assertCountEquals(0)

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
        compose.onNodeWithText("Primary · Google Meet").assertIsDisplayed()
        compose.onNodeWithText("Primary").assertIsDisplayed()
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
    fun `date picker and sheet close without refreshing tasks`() {
        mount()
        waitForText("Holiday")
        compose.onAllNodesWithContentDescription("Choose date").assertCountEquals(0)
        val heading = plannerDateHeading(todayDate, today)
        compose.onNodeWithText(heading).performClick()
        waitForText("OK")
        compose.onNodeWithText("Cancel").performClick()
        waitForAbsent("OK")
        openCalendarsAndLists()
        compose.onAllNodesWithText("Done").assertCountEquals(1)
        closeCalendarsAndLists()
    }
    @Test
    fun `date heading opens the date picker and refresh lives on Tasks`() {
        mount()
        waitForText("Holiday")
        compose.onAllNodesWithContentDescription("Choose date").assertCountEquals(0)
        val heading = plannerDateHeading(todayDate, today)
        compose.onNodeWithText(heading).performClick()
        waitForText("OK")
        compose.onNodeWithText("Cancel").performClick()
        waitForAbsent("OK")

        openCalendarsAndLists()
        compose.onNodeWithText("Done").performClick()
        waitForAbsent("Calendars and lists")

        val before = requests.count { it.method == "GET" && it.path?.startsWith("/api/agenda") == true }
        compose.onNodeWithContentDescription("Refresh tasks").performClick()
        compose.waitUntil(5_000) {
            requests.count { it.method == "GET" && it.path?.startsWith("/api/agenda") == true } > before
        }
    }
    @Test
    fun `calendars and lists sheet groups choices and removes old filter wording`() {
        mount()
        waitForText("Holiday")
        compose.onAllNodesWithContentDescription("Calendar and task sources").assertCountEquals(0)
        openCalendarsAndLists()
        compose.onNodeWithText("Calendars").assertIsDisplayed()
        compose.onNodeWithText("Task lists").assertIsDisplayed()
        compose.onNode(sheetChoiceRow("Primary")).assertIsDisplayed()
        compose.onNode(sheetChoiceRow("Work")).assertIsDisplayed()
        compose.onNode(sheetChoiceRow("My Tasks")).assertIsDisplayed()
        compose.onNode(sheetChoiceRow("Primary")).assertIsOn()
        compose.onNode(sheetChoiceRow("Work")).assertIsOn()
        compose.onNode(sheetChoiceRow("My Tasks")).assertIsOn()
        listOf("Filters", "Both", "Calendar only", "Tasks only", "Connected through", "All lists", "Show").forEach { old ->
            compose.onAllNodesWithText(old).assertCountEquals(0)
        }
        compose.onAllNodesWithText("bot", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.waitForIdle()
        assertTrue(requests.none { it.path?.startsWith("/api/bots/") == true })
        closeCalendarsAndLists()
    }
    @Test
    fun `sheet uses real calendar and list names and hides account emails`() {
        val email = "owner@example.com"
        agenda = { from, to ->
            baseAgenda(from, to).copy(
                calendars = listOf(
                    AgendaCalendar("primary", email, primary = true, writable = true, owned = true),
                    AgendaCalendar("work", "Work ($email)", writable = true, owned = true),
                    AgendaCalendar("family", "Family", writable = true, owned = true),
                ),
                events = baseAgenda(from, to).events + AgendaEvent(
                    id = "e-email",
                    title = "Email event",
                    allDay = true,
                    start = today,
                    end = tomorrow,
                    calendarId = "primary",
                    calendarName = email,
                ),
                taskLists = listOf(
                    AgendaTaskList("@default", email),
                    AgendaTaskList("work", "Projects ($email)"),
                    AgendaTaskList("errands", "Errands"),
                ),
            )
        }
        mount()
        waitForText("Holiday")
        waitForText("Email event")
        compose.onAllNodesWithText(email, substring = true).assertCountEquals(0)
        openCalendarsAndLists()
        listOf("Primary", "Work", "Family", "Tasks", "Projects", "Errands").forEach { label ->
            waitForText(label)
            compose.onNode(sheetChoiceRow(label)).assertIsDisplayed().assertIsOn()
        }
        compose.onAllNodesWithText(email, substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Work ($email)").assertCountEquals(0)
        compose.onAllNodesWithText("Projects ($email)").assertCountEquals(0)
        closeCalendarsAndLists()
        compose.onAllNodesWithText(email, substring = true).assertCountEquals(0)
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
                onOpenConnectedApps = { connectedAppsOpens += it },
            )
        },
    ) {
        scene = WiringScene(
            connection = Connection(id = "agenda-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            events = events,
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    content()
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitUntil(5_000) {
            scene.streamStarts.get() >= 1 && scene.session.connection.value != null
        }
        compose.waitForIdle()
    }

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

    private fun multiAgenda(from: String, to: String): AgendaResponse {
        val base = baseAgenda(from, to)
        return base.copy(
            calendars = base.calendars + listOf(
                AgendaCalendar(id = "work", name = "Work", writable = true, owned = true),
                AgendaCalendar(id = "family", name = "Family", writable = true, owned = true),
            ),
            events = base.events + listOf(
                AgendaEvent(
                    id = "e-work",
                    title = "Work sync",
                    allDay = true,
                    start = today,
                    end = tomorrow,
                    location = "Office",
                    calendarId = "work",
                    calendarName = "Work",
                ),
                AgendaEvent(
                    id = "e-family",
                    title = "Family dinner",
                    allDay = true,
                    start = today,
                    end = tomorrow,
                    location = "Kitchen",
                    calendarId = "family",
                    calendarName = "Family",
                ),
            ),
            taskLists = listOf(
                AgendaTaskList("@default", "My Tasks"),
                AgendaTaskList("work", "Projects"),
                AgendaTaskList("errands", "Errands"),
            ),
            tasks = listOf(
                task("t-1", "Send report", dueDate = today, notes = "Before noon"),
                task("t-2", "Book flight", dueDate = today, status = "completed"),
                task("t-3", "Design review", dueDate = today, listId = "work"),
                task("t-4", "Inbox sweep", dueDate = null),
                task("t-5", "Future task", dueDate = tomorrow),
                task("t-6", "Buy milk", dueDate = today, listId = "errands"),
            ),
        )
    }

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

    private fun openCalendarsAndLists() {
        compose.onNodeWithContentDescription(AgendaRules.SHEET_TITLE).performClick()
        waitForText(AgendaRules.SHEET_TITLE)
    }

    private fun closeCalendarsAndLists() {
        compose.onNodeWithText("Done").performClick()
        waitForAbsent(AgendaRules.SHEET_TITLE)
    }

    private fun sheetChoiceRow(label: String): SemanticsMatcher =
        hasText(label) and isToggleable()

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

    private fun waitForNoDialog() {
        compose.waitUntil(5_000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()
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
