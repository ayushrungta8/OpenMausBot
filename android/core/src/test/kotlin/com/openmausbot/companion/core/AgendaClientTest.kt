package com.openmausbot.companion.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgendaClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        client = CompanionClient(connection, "paired-token")
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `agenda reads a week, keeping all-day dates, timezone and source states intact`() = runBlocking {
        server.enqueue(
            json(
                """
                {
                  "timeZone":"America/Los_Angeles",
                  "from":"2026-12-14",
                  "to":"2026-12-20",
                  "sources":{
                    "googlecalendar":{"state":"read_only","canRead":true,"canWrite":false,"retryable":false,"message":"Calendar is read-only for this bot."},
                    "googletasks":{"state":"error","canRead":false,"canWrite":false,"retryable":true,"message":"Tasks did not answer."}
                  },
                  "calendars":[
                    {"id":"primary","name":"Primary","primary":true,"writable":false,"owned":true,"readable":true}
                  ],
                  "events":[
                    {"id":"e-all-day","title":"Holiday","allDay":true,"start":"2026-12-15","end":"2026-12-16","startMs":1797331200000,"endMs":1797417600000,"location":"Home","calendarId":"primary","calendarName":"Primary","status":"confirmed"},
                    {"id":"e-timed","title":"Standup","allDay":false,"start":"2026-12-15T09:30:00-08:00","end":"2026-12-15T10:00:00-08:00","timeZone":"America/Los_Angeles","startMs":1797432600000,"endMs":1797434400000,"calendarId":"primary","status":"tentative"}
                  ],
                  "taskLists":[{"id":"@default","title":"My Tasks"}],
                  "tasks":[
                    {"id":"t-1","listId":"@default","title":"Send report","notes":"Before noon","due":"2026-12-15T00:00:00.000Z","dueDate":"2026-12-15","status":"needsAction"},
                    {"id":"t-2","listId":"@default","title":"Book flight","dueDate":"2026-12-17","status":"completed","completed":"2026-12-14T12:00:00.000Z"}
                  ],
                  "truncatedSources":["googlecalendar"]
                }
                """.trimIndent(),
            ),
        )

        val agenda = client.agenda("bot-1", from = "2026-12-14", to = "2026-12-20")

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/bots/bot-1/agenda?from=2026-12-14&to=2026-12-20", request.path)
        assertEquals("Bearer paired-token", request.getHeader("Authorization"))

        assertEquals("America/Los_Angeles", agenda.timeZone)
        assertEquals("2026-12-14", agenda.from)
        assertEquals("2026-12-20", agenda.to)
        assertEquals(AgendaSourceState.READ_ONLY, agenda.sources.googlecalendar.state)
        assertFalse(agenda.sources.googlecalendar.canWrite)
        assertEquals(AgendaSourceState.ERROR, agenda.sources.googletasks.state)
        assertTrue(agenda.sources.googletasks.retryable)

        val allDay = agenda.events.single { it.id == "e-all-day" }
        assertTrue(allDay.allDay)
        assertEquals("2026-12-15", allDay.start)
        assertEquals("2026-12-16", allDay.end)
        assertEquals("Home", allDay.location)

        val timed = agenda.events.single { it.id == "e-timed" }
        assertEquals("America/Los_Angeles", timed.timeZone)
        assertEquals("2026-12-15T09:30:00-08:00", timed.start)

        assertEquals("2026-12-15", agenda.tasks.single { it.id == "t-1" }.dueDate)
        assertTrue(agenda.tasks.single { it.id == "t-2" }.isCompleted)
        assertEquals(listOf("googlecalendar"), agenda.truncatedSources)
    }

    @Test
    fun `missing agenda fields decode with safe defaults and unknown states stay unsupported`() = runBlocking {
        server.enqueue(json("""{"sources":{"googlecalendar":{"state":"newer_state"},"googletasks":{}}}"""))

        val agenda = client.agenda("bot-1")

        assertEquals("UTC", agenda.timeZone)
        assertEquals(AgendaSourceState.UNKNOWN, agenda.sources.googlecalendar.state)
        assertFalse(agenda.sources.googlecalendar.canRead)
        assertEquals(AgendaSourceState.ERROR, agenda.sources.googletasks.state)
        assertTrue(agenda.calendars.isEmpty())
        assertTrue(agenda.events.isEmpty())
        assertTrue(agenda.tasks.isEmpty())
        assertTrue(agenda.truncatedSources.isEmpty())
        assertEquals("/api/bots/bot-1/agenda", server.takeRequest().path)
    }

    @Test
    fun `event and task mutations send the narrow wire bodies`() = runBlocking {
        server.enqueue(json(eventResponse()))
        server.enqueue(json(eventResponse(id = "e-1", title = "Updated")))
        server.enqueue(json(taskResponse()))
        server.enqueue(json(taskResponse(title = "Updated task", status = "completed")))

        val created = client.createAgendaEvent(
            "bot-1",
            AgendaEventInput(
                title = "Holiday",
                date = "2026-12-15",
                allDay = true,
                endDate = "2026-12-16",
                timeZone = "America/Los_Angeles",
                location = "Home",
                calendarId = "primary",
            ),
        )
        assertEquals("e-all-day", created.id)
        client.updateAgendaEvent(
            "bot-1",
            "e-all-day",
            AgendaEventInput(
                title = "Updated",
                date = "2026-12-15",
                allDay = false,
                start = "09:30",
                end = "10:00",
                timeZone = "America/Los_Angeles",
                calendarId = "primary",
            ),
        )
        client.createAgendaTask(
            "bot-1",
            AgendaTaskInput(title = "Send report", dueDate = "2026-12-15", notes = "Before noon", listId = "@default"),
        )
        client.updateAgendaTask(
            "bot-1",
            "t-1",
            title = "Updated task",
            clearDue = true,
            notes = "",
            status = "completed",
            listId = "list-2",
        )

        val requests = List(4) { server.takeRequest() }
        assertEquals(
            listOf(
                "POST /api/bots/bot-1/agenda/events",
                "PATCH /api/bots/bot-1/agenda/events/e-all-day",
                "POST /api/bots/bot-1/agenda/tasks",
                "PATCH /api/bots/bot-1/agenda/tasks/t-1",
            ),
            requests.map { "${it.method} ${it.path}" },
        )
        val createEvent = body(requests[0])
        assertEquals("Holiday", createEvent.getValue("title").jsonPrimitive.content)
        assertEquals("2026-12-15", createEvent.getValue("date").jsonPrimitive.content)
        assertEquals("true", createEvent.getValue("allDay").jsonPrimitive.content)
        assertEquals("2026-12-16", createEvent.getValue("endDate").jsonPrimitive.content)
        assertEquals("America/Los_Angeles", createEvent.getValue("timeZone").jsonPrimitive.content)
        assertEquals("Home", createEvent.getValue("location").jsonPrimitive.content)
        assertFalse("start" in createEvent)

        val updateEvent = body(requests[1])
        assertEquals("false", updateEvent.getValue("allDay").jsonPrimitive.content)
        assertEquals("09:30", updateEvent.getValue("start").jsonPrimitive.content)
        assertEquals("10:00", updateEvent.getValue("end").jsonPrimitive.content)
        assertFalse("endDate" in updateEvent)

        val createTask = body(requests[2])
        assertEquals("Send report", createTask.getValue("title").jsonPrimitive.content)
        assertEquals("2026-12-15", createTask.getValue("dueDate").jsonPrimitive.content)
        assertEquals("Before noon", createTask.getValue("notes").jsonPrimitive.content)
        assertEquals("@default", createTask.getValue("listId").jsonPrimitive.content)

        val patchTask = body(requests[3])
        assertEquals("Updated task", patchTask.getValue("title").jsonPrimitive.content)
        assertEquals(JsonNull, patchTask.getValue("dueDate"))
        assertEquals("", patchTask.getValue("notes").jsonPrimitive.content)
        assertEquals("completed", patchTask.getValue("status").jsonPrimitive.content)
        assertEquals("list-2", patchTask.getValue("listId").jsonPrimitive.content)
    }

    @Test
    fun `undated task creation omits dueDate and updating without clearDue leaves it out`() = runBlocking {
        server.enqueue(json(taskResponse()))
        server.enqueue(json(taskResponse(title = "Undated task")))
        server.enqueue(json(taskResponse(title = "Undated task")))

        client.createAgendaTask("bot-1", AgendaTaskInput(title = "No due"))
        client.createAgendaTask("bot-1", AgendaTaskInput(title = "Blank due", dueDate = "   "))
        client.updateAgendaTask("bot-1", "t-1", title = "Undated task", notes = "Still undated")

        val requests = List(3) { server.takeRequest() }
        val noDue = body(requests[0])
        assertEquals("No due", noDue.getValue("title").jsonPrimitive.content)
        assertFalse("dueDate" in noDue)
        val blankDue = body(requests[1])
        assertEquals("Blank due", blankDue.getValue("title").jsonPrimitive.content)
        assertFalse("dueDate" in blankDue)
        val patch = body(requests[2])
        assertEquals("Undated task", patch.getValue("title").jsonPrimitive.content)
        assertEquals("Still undated", patch.getValue("notes").jsonPrimitive.content)
        assertFalse("dueDate" in patch)
    }

    @Test
    fun `mutation failures surface the server message and status code`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(403).setHeader("Content-Type", "application/json")
                .setBody("""{"error":"Google Calendar is read-only for this bot.","code":"read_only","source":"googlecalendar","retryable":false}"""),
        )
        server.enqueue(
            MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
                .setBody("""{"error":"The end time must be after the start time."}"""),
        )

        val failure = assertFailsWith<APIError.Status> {
            client.createAgendaEvent("bot-1", AgendaEventInput("Title", "2026-12-15"))
        }
        assertEquals(403, failure.code)
        assertEquals("Google Calendar is read-only for this bot.", failure.message)

        val validation = assertFailsWith<APIError.Status> {
            client.createAgendaTask("bot-1", AgendaTaskInput("Title", "2026-12-15"))
        }
        assertEquals(400, validation.code)
        assertEquals("The end time must be after the start time.", validation.message)
    }

    @Test
    fun `routine and conversation task clients keep their existing routes`() = runBlocking {
        server.enqueue(json("""{"routines":[],"runs":[]}"""))
        server.enqueue(json("""{"bot":{"id":"bot-1","threadId":"t-1","name":"Scout","title":"","description":"","notifications":true,"color":"green","unread":false,"modelSelection":{"instanceId":"i","model":"m"},"createdAt":0.0}}"""))

        client.routines()
        client.renameTask("bot-1", "t-1", "Renamed")

        val requests = List(2) { server.takeRequest() }
        assertEquals("GET /api/routines", "${requests[0].method} ${requests[0].path}")
        assertEquals("PATCH /api/bots/bot-1/tasks/t-1", "${requests[1].method} ${requests[1].path}")
        assertEquals("Renamed", body(requests[1]).getValue("title").jsonPrimitive.content)
    }

    private fun body(request: okhttp3.mockwebserver.RecordedRequest) =
        CompanionJson.parseToJsonElement(request.body.readUtf8()).jsonObject

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun eventResponse(id: String = "e-all-day", title: String = "Holiday"): String = """{
        "event":{
          "id":"$id",
          "title":"$title",
          "allDay":true,
          "start":"2026-12-15",
          "end":"2026-12-16",
          "startMs":1797331200000,
          "endMs":1797417600000,
          "calendarId":"primary",
          "status":"confirmed"
        }
    }""".trimIndent()

    private fun taskResponse(title: String = "Send report", status: String = "needsAction"): String = """{
        "task":{
          "id":"t-1",
          "listId":"@default",
          "title":"$title",
          "dueDate":"2026-12-15",
          "status":"$status"
        }
    }""".trimIndent()
}
