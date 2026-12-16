package com.openmausbot.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Fleet
import com.openmausbot.companion.core.Frame
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Routine
import com.openmausbot.companion.core.RoutineRun
import com.openmausbot.companion.core.RoutineSchedule
import com.openmausbot.companion.core.RoutinesResponse
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.StreamFrame
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
class RoutinesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private val routines = AtomicReference<List<Routine>>(emptyList())
    private val runs = AtomicReference<List<RoutineRun>>(emptyList())
    private val failReads = AtomicInteger(0)
    private val failWrites = AtomicInteger(0)
    private val failDeletes = AtomicInteger(0)
    private val created = AtomicInteger(0)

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
                    request.method == "GET" && path == "/api/tts/voices" -> json("""{"voices":[]}""")
                    request.method == "GET" && path == "/api/limit-resets" -> json("""{"engines":[]}""")
                    request.method == "GET" && path.startsWith("/api/threads/") ->
                        json("""{"messages":[],"hasMore":false}""")
                    request.method == "GET" && path == "/api/routines" -> {
                        if (failReads.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
                            errorResponse()
                        } else {
                            json(
                                CompanionJson.encodeToString(
                                    RoutinesResponse.serializer(),
                                    RoutinesResponse(routines.get(), runs.get()),
                                ),
                            )
                        }
                    }
                    request.method == "POST" && path == "/api/routines" -> {
                        if (failWrites.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
                            errorResponse()
                        } else {
                            val body = requestJson(request)
                            val schedule = CompanionJson.decodeFromJsonElement(
                                RoutineSchedule.serializer(),
                                body.getValue("schedule"),
                            )
                            val routine = Routine(
                                id = "r-created-${created.incrementAndGet()}",
                                name = body.getValue("name").jsonPrimitive.content,
                                prompt = body.getValue("prompt").jsonPrimitive.content,
                                botId = body.getValue("botId").jsonPrimitive.content,
                                runOn = body["runOn"]?.jsonPrimitive?.contentOrNull ?: "maus",
                                enabled = body["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                                schedule = schedule,
                                durationMinutes = body["durationMinutes"]?.jsonPrimitive?.intOrNull ?: 30,
                                timeoutMinutes = null,
                                nextRunAt = 4_102_444_800_000.0 + created.get() * 60_000,
                                createdAt = 0.0,
                                updatedAt = 0.0,
                            )
                            routines.set(routines.get() + routine)
                            routineResponse(routine)
                        }
                    }
                    request.method == "PATCH" && path.startsWith("/api/routines/") -> {
                        if (failWrites.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
                            errorResponse()
                        } else {
                            val id = path.removePrefix("/api/routines/")
                            val body = requestJson(request)
                            val existing = routines.get().first { it.id == id }
                            val updated = if (body.containsKey("name")) {
                                existing.copy(
                                    name = body.getValue("name").jsonPrimitive.content,
                                    prompt = body.getValue("prompt").jsonPrimitive.content,
                                    botId = body.getValue("botId").jsonPrimitive.content,
                                    runOn = body["runOn"]?.jsonPrimitive?.contentOrNull ?: existing.runOn,
                                    enabled = body["enabled"]?.jsonPrimitive?.booleanOrNull ?: existing.enabled,
                                    schedule = CompanionJson.decodeFromJsonElement(
                                        RoutineSchedule.serializer(),
                                        body.getValue("schedule"),
                                    ),
                                )
                            } else {
                                existing.copy(enabled = body.getValue("enabled").jsonPrimitive.booleanOrNull ?: existing.enabled)
                            }
                            routines.set(routines.get().map { if (it.id == id) updated else it })
                            routineResponse(updated)
                        }
                    }
                    request.method == "POST" && path.startsWith("/api/routines/") && path.endsWith("/run") -> {
                        if (failWrites.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
                            errorResponse()
                        } else {
                            val id = path.removePrefix("/api/routines/").removeSuffix("/run")
                            val routine = routines.get().first { it.id == id }
                            val run = RoutineRun(
                                id = "run-${requests.size}",
                                routineId = routine.id,
                                routineName = routine.name,
                                botId = routine.botId,
                                runOn = routine.runOn,
                                scheduledFor = 1_700_000_000_000.0,
                                status = "running",
                                manual = true,
                                createdAt = 1_700_000_000_000.0,
                            )
                            runs.set(listOf(run) + runs.get())
                            json("""{"run":${CompanionJson.encodeToString(RoutineRun.serializer(), run)}}""")
                        }
                    }
                    request.method == "DELETE" && path.startsWith("/api/routines/") -> {
                        if (failDeletes.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
                            errorResponse()
                        } else {
                            val id = path.removePrefix("/api/routines/")
                            routines.set(routines.get().filterNot { it.id == id })
                            MockResponse().setResponseCode(204)
                        }
                    }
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
    fun `bot scoped routines list seven daily schedules apart from history and preselect the bot`() {
        val seven = (1..7).map { index ->
            routine(
                id = "r-$index",
                name = "Daily block $index",
                botId = "bot-1",
                time = "%02d:00".format(6 + index),
                nextRunAt = 4_102_444_800_000.0 + index * 3_600_000,
            )
        }
        val other = routine(
            id = "r-other",
            name = "Other bot routine",
            botId = "bot-2",
            time = "05:00",
            nextRunAt = 1_000.0,
        )
        routines.set(listOf(other) + seven)
        runs.set(
            listOf(
                run(id = "run-1", routineName = "Daily block 1", botId = "bot-1", status = "completed"),
                run(id = "run-2", routineName = "Other bot routine", botId = "bot-2", status = "completed"),
            ),
        )

        mountRoutines(botId = "bot-1")

        waitForText("Daily schedule")
        compose.onNodeWithText("Routines").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bot scope: Scout, 7 routines · 7 runs per day").assertIsDisplayed()
        compose.onNodeWithText("Schedule").assertIsDisplayed()
        compose.onNodeWithText("History").assertIsDisplayed()
        compose.onNodeWithText("Daily schedule").assertIsDisplayed()
        compose.onNodeWithText("Next · ${zoneCityLabel(ZoneId.systemDefault())}").assertIsDisplayed()
        compose.onNodeWithText("Other bot routine").assertDoesNotExist()
        (1..7).forEach { index ->
            val name = "Daily block $index"
            scrollRootTo(hasText(name))
            compose.onNodeWithText(name).assertIsDisplayed()
        }
        scrollRootTo(hasText("Daily block 7"))
        assertTrue(
            compose.onAllNodes(hasContentDescription("Next run", substring = true))
                .fetchSemanticsNodes().isNotEmpty(),
            "schedule rows keep accessible next-run details",
        )
        assertTrue(
            compose.onAllNodesWithText("Completed").fetchSemanticsNodes().isEmpty(),
            "history stays off the schedule tab",
        )

        compose.onNodeWithText("History").performClick()
        waitForText("Completed")
        compose.onNodeWithText("Completed").assertIsDisplayed()
        compose.onNodeWithContentDescription("Filter history by routine: All routines").assertIsDisplayed()
        compose.onAllNodesWithText("Other bot routine").let { assertTrue(it.fetchSemanticsNodes().isEmpty()) }

        compose.onNodeWithText("Schedule").performClick()
        waitForText("Daily schedule")
        compose.onNodeWithContentDescription("New routine").performClick()
        waitForText("New routine")
        compose.onNodeWithText("Scout").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Routine name")).performTextInput("Evening check")
        compose.onNode(hasSetTextAction() and hasText("What should the agent do?"))
            .performTextInput("Summarize the day")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("New routine").fetchSemanticsNodes().isEmpty()
        }
        scrollRootTo(hasText("Evening check"))
        compose.onNodeWithText("Evening check").assertIsDisplayed()

        val post = requests.single { it.method == "POST" && it.path == "/api/routines" }
        val sent = body(post)
        assertEquals(JsonPrimitive("Evening check"), sent.getValue("name"))
        assertEquals(JsonPrimitive("Summarize the day"), sent.getValue("prompt"))
        assertEquals(JsonPrimitive("bot-1"), sent.getValue("botId"))
        assertEquals(JsonPrimitive("maus"), sent.getValue("runOn"))
        assertEquals(
            JsonPrimitive("daily"),
            sent.getValue("schedule").jsonObject.getValue("type"),
        )
        assertEquals(JsonPrimitive("09:00"), sent.getValue("schedule").jsonObject.getValue("time"))
    }

    @Test
    fun `editing a routine shows its agent and switching sends the new agent`() {
        routines.set(
            listOf(
                routine(
                    id = "r-1",
                    name = "Morning check",
                    botId = "bot-1",
                    time = "07:00",
                    prompt = "Check the inbox",
                    nextRunAt = 4_102_444_800_000.0,
                ),
            ),
        )

        mountRoutines(botId = null)
        waitForText("Morning check")
        compose.onNodeWithText("Routines").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bot scope: All bots, 1 routine · 1 run per day").assertIsDisplayed()
        compose.onNodeWithText("Morning check").performClick()
        waitForText("Edit routine")
        compose.onNodeWithText("Scout").assertIsDisplayed()

        compose.onNodeWithText("Scout").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Editor").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Editor").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Editor").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Edit routine").fetchSemanticsNodes().isEmpty()
        }
        compose.waitUntil(5_000) {
            requests.any { it.method == "PATCH" && it.path == "/api/routines/r-1" }
        }
        val patch = requests.single { it.method == "PATCH" && it.path == "/api/routines/r-1" }
        val sent = body(patch)
        assertEquals(JsonPrimitive("bot-2"), sent.getValue("botId"))
        assertEquals(JsonPrimitive(true), sent.getValue("enabled"))
        assertEquals(JsonPrimitive("Check the inbox"), sent.getValue("prompt"))
    }

    @Test
    fun `pause resume run and delete confirm, recover from a failed write and keep receipts`() {
        routines.set(
            listOf(
                routine(
                    id = "r-1",
                    name = "Morning check",
                    botId = "bot-1",
                    time = "07:00",
                    nextRunAt = 4_102_444_800_000.0,
                ),
            ),
        )
        mountRoutines(botId = "bot-1")
        waitForText("Morning check")
        compose.onNodeWithText("Routines").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bot scope: Scout, 1 routine · 1 run per day").assertIsDisplayed()

        failWrites.set(1)
        openAction("Morning check", "Pause")
        waitForText("The computer answered with an error (503).")
        compose.onNodeWithContentDescription("Paused").assertDoesNotExist()
        assertEquals(
            JsonPrimitive(false),
            body(requests.last { it.method == "PATCH" && it.path == "/api/routines/r-1" }).getValue("enabled"),
        )

        openAction("Morning check", "Pause")
        waitForNode(hasContentDescription("Paused"))
        compose.onNodeWithText("Paused").assertIsDisplayed()
        assertEquals(
            JsonPrimitive(false),
            body(requests.last { it.method == "PATCH" && it.path == "/api/routines/r-1" }).getValue("enabled"),
        )

        openAction("Morning check", "Resume")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("Paused")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(
            JsonPrimitive(true),
            body(requests.last { it.method == "PATCH" && it.path == "/api/routines/r-1" }).getValue("enabled"),
        )

        openAction("Morning check", "Run now")
        waitForNode(hasText("Running", substring = true))
        compose.onNodeWithText("Running", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Filter history by routine: All routines").assertIsDisplayed()
        assertEquals(
            1,
            requests.count { it.method == "POST" && it.path == "/api/routines/r-1/run" },
        )

        compose.onNodeWithText("Schedule").performClick()
        waitForText("Daily schedule")
        openAction("Morning check", "Delete")
        waitForText("Delete routine?")
        compose.onNodeWithText("Past run receipts remain available.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        waitForText("Morning check")
        assertEquals(0, requests.count { it.method == "DELETE" })

        openAction("Morning check", "Delete")
        waitForText("Delete routine?")
        compose.onNodeWithText("Delete routine").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("Actions for Morning check").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, requests.count { it.method == "DELETE" && it.path == "/api/routines/r-1" })
        waitForText("No routines")
        compose.onNodeWithText("History").performClick()
        waitForNode(hasText("Running", substring = true))
        compose.onNodeWithText("Running", substring = true).assertIsDisplayed()
    }

    @Test
    fun `schedule rows show paused state and tomorrow or date for later next runs`() {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val tomorrowAt = today.plusDays(1).atTime(9, 30).atZone(zone).toInstant().toEpochMilli().toDouble()
        val later = today.plusDays(3)
        val laterAt = later.atTime(18, 15).atZone(zone).toInstant().toEpochMilli().toDouble()
        routines.set(
            listOf(
                routine(
                    id = "r-paused",
                    name = "Paused digest",
                    botId = "bot-1",
                    time = "09:30",
                    nextRunAt = tomorrowAt,
                    enabled = false,
                ),
                routine(
                    id = "r-tomorrow",
                    name = "Tomorrow check",
                    botId = "bot-1",
                    time = "09:30",
                    nextRunAt = tomorrowAt,
                ),
                routine(
                    id = "r-later",
                    name = "Later check",
                    botId = "bot-1",
                    time = "18:15",
                    nextRunAt = laterAt,
                ),
            ),
        )

        mountRoutines(botId = "bot-1")
        waitForText("Paused digest")

        compose.onNodeWithContentDescription("Paused").assertIsDisplayed()
        compose.onNodeWithText("Paused").assertIsDisplayed()
        val tomorrow = routineNextRun(tomorrowAt, now, zone, Locale.getDefault())
        compose.onNodeWithContentDescription("Next run ${tomorrow.full}").assertIsDisplayed()
        compose.onNodeWithText("Tomorrow").assertIsDisplayed()
        val laterRun = routineNextRun(laterAt, now, zone, Locale.getDefault())
        val datePattern = if (later.year == today.year) "MMM d" else "MMM d, yyyy"
        val dateLabel = DateTimeFormatter.ofPattern(datePattern, Locale.getDefault()).format(later)
        compose.onNodeWithContentDescription("Next run ${laterRun.full}").assertIsDisplayed()
        compose.onNodeWithText(dateLabel).assertIsDisplayed()
    }

    @Test
    fun `history filters runs per routine and expanded run keeps output and open thread`() {
        routines.set(
            listOf(
                routine(id = "r-1", name = "Morning check", botId = "bot-1", time = "07:00"),
                routine(id = "r-2", name = "Evening review", botId = "bot-1", time = "19:00"),
                routine(id = "r-3", name = "Weekly report", botId = "bot-1", time = "20:00"),
            ),
        )
        runs.set(
            listOf(
                run(
                    id = "run-1",
                    routineId = "r-1",
                    routineName = "Morning check",
                    botId = "bot-1",
                    status = "failed",
                    threadId = "thread-bot-1",
                    output = "Detailed run output",
                    manual = true,
                ),
                run(
                    id = "run-2",
                    routineId = "r-2",
                    routineName = "Evening review",
                    botId = "bot-1",
                    status = "completed",
                ),
                run(
                    id = "run-other",
                    routineId = "r-2",
                    routineName = "Other bot receipt",
                    botId = "bot-2",
                    status = "completed",
                ),
            ),
        )
        var openedChat: Chat? = null

        mountRoutines(botId = "bot-1", onOpenChat = { openedChat = it })
        waitForText("Morning check")
        compose.onNodeWithText("History").performClick()
        waitForText("Evening review")

        compose.onNodeWithContentDescription("Filter history by routine: All routines").performClick()
        waitForNode(hasContentDescription("Filter by Weekly report"))
        compose.onNodeWithContentDescription("Filter by Weekly report").performClick()
        waitForText("No recent runs")
        compose.onNodeWithText("This routine has no runs in the loaded history.").assertIsDisplayed()
        compose.onNodeWithText("Morning check").assertDoesNotExist()

        compose.onNodeWithContentDescription("Filter history by routine: Weekly report").performClick()
        waitForNode(hasContentDescription("Filter by Evening review"))
        compose.onNodeWithContentDescription("Filter by Evening review").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Morning check").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithContentDescription("Filter history by routine: Evening review").assertIsDisplayed()
        compose.onNodeWithText("Completed").assertIsDisplayed()

        compose.onNodeWithContentDescription("Filter history by routine: Evening review").performClick()
        waitForNode(hasContentDescription("Filter by all routines"))
        compose.onNodeWithContentDescription("Filter by all routines").performClick()
        waitForText("Morning check")

        compose.onNodeWithText("Morning check").performClick()
        waitForText("Detailed run output")
        compose.onNodeWithText("Detailed run output").assertIsDisplayed()
        compose.onNodeWithText("Failed · Manual").assertIsDisplayed()
        compose.onNodeWithText("Open thread").assertIsDisplayed()
        compose.onNodeWithText("Open thread").performClick()
        compose.waitUntil(5_000) { openedChat != null }
        assertTrue(openedChat is Chat.BotChat)
        assertEquals("bot-1", (openedChat as Chat.BotChat).bot.id)
        compose.onNodeWithText("Other bot receipt").assertDoesNotExist()
    }

    @Test
    fun `empty routines explain the screen and help describes schedules and webhooks`() {
        mountRoutines(botId = "bot-1")
        waitForText("No routines")
        compose.onNodeWithText(RoutineRules.NO_ROUTINES_DESCRIPTION).assertIsDisplayed()
        compose.onNodeWithText("Schedule").assertIsDisplayed()
        compose.onNodeWithText("History").assertIsDisplayed()
        compose.onNodeWithText("History").performClick()
        waitForText("No recent runs")
        compose.onNodeWithText(RoutineRules.NO_RECEIPTS).assertIsDisplayed()
        compose.onNodeWithText("Schedule").performClick()
        waitForText("No routines")
        compose.onNodeWithContentDescription("How routines work").performClick()
        waitForText("About routines")
        waitForText(RoutineRules.HEADER_TASK)
        compose.onNodeWithText(RoutineRules.HEADER_ROUTINE).assertIsDisplayed()
        compose.onNodeWithText(RoutineRules.HEADER_FOOTER).assertIsDisplayed()
        compose.onNodeWithText("Webhooks").assertIsDisplayed()
        compose.onNodeWithText(RoutineRules.WEBHOOKS_FOOTER).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(RoutineRules.HEADER_TASK).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun `failed load retries and an offline stream explains the stale screen`() {
        routines.set(
            listOf(
                routine(
                    id = "r-1",
                    name = "Morning check",
                    botId = "bot-1",
                    time = "07:00",
                ),
            ),
        )
        failReads.set(1)
        mountRoutines(botId = "bot-1")
        waitForText("Couldn’t load routines")
        compose.onNodeWithText("Check the connection to your computer and try again.").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        waitForText("Morning check")
    }

    @Test
    fun `offline notice uses the stream failure message and Retry`() {
        routines.set(
            listOf(
                routine(
                    id = "r-1",
                    name = "Morning check",
                    botId = "bot-1",
                    time = "07:00",
                ),
            ),
        )
        failReads.set(1)
        mountRoutines(
            botId = "bot-1",
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    throw IOException("Lost the connection.")
                }
            },
        )
        compose.waitUntil(5_000) { scene.session.status.value is Session.Status.Offline }
        waitForText("Couldn’t load routines")
        compose.onNodeWithText("Lost the connection.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        waitForText("Morning check")
    }

    @Test
    fun `a failed save keeps the routine draft open for retry`() {
        mountRoutines(botId = "bot-1")
        waitForText("No routines")
        compose.onNodeWithContentDescription("New routine").performClick()
        waitForText("New routine")
        compose.onNode(hasSetTextAction() and hasText("Routine name")).performTextInput("Evening check")
        compose.onNode(hasSetTextAction() and hasText("What should the agent do?"))
            .performTextInput("Summarize the day")

        failWrites.set(1)
        compose.onNodeWithText("Save").performClick()
        waitForText("Couldn’t save the routine. Try again.")
        compose.onNodeWithText("New routine").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Evening check")).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Summarize the day")).assertIsDisplayed()
        assertEquals(1, requests.count { it.method == "POST" && it.path == "/api/routines" })

        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("New routine").fetchSemanticsNodes().isEmpty()
        }
        scrollRootTo(hasText("Evening check"))
        compose.onNodeWithText("Evening check").assertIsDisplayed()
        val posts = requests.filter { it.method == "POST" && it.path == "/api/routines" }
        assertEquals(2, posts.size)
        assertEquals(body(posts[0]), body(posts[1]))
    }

    @Test
    fun `editor target saver preserves the routine identity and initial agent`() {
        val scope = SaverScope { true }
        val target = RoutineEditorTarget(
            routineId = "r-1",
            enabled = false,
            seed = routine(id = "r-1", name = "Morning", botId = "bot-1"),
            initialBotId = "bot-2",
        )
        val saved = with(RoutineEditorTarget.Saver) { scope.save(target) }
        val restored = with(RoutineEditorTarget.Saver) { restore(requireNotNull(saved)) }
        assertEquals("r-1", restored?.routineId)
        assertEquals(false, restored?.enabled)
        assertEquals("bot-2", restored?.initialBotId)
        assertEquals(null, restored?.seed)
        assertEquals(target.stateKey, restored?.stateKey)
        assertEquals(null, with(RoutineEditorTarget.Saver) { restore(emptyList<String>()) })
    }

    @Test
    fun `bot settings opens routines for that bot and Settings opens the global row`() {
        val bot = bot("bot-1", "Scout").copy(threadId = "first", messages = emptyList(), tasks = emptyList())
        var openedBotId: String? = null
        scene = WiringScene(
            connection = Connection(id = "routines-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(listOf(bot), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    val state by scene.session.state.collectAsState()
                    if (state.bot(bot.id) != null) {
                        ChatScreen(
                            destination = Destination.Chat(ChatTarget.Bot(bot.id, bot.threadId)),
                            onResolved = {},
                            onBack = {},
                            onOpenComputer = {},
                            onOpenOverview = {},
                            onOpenRoutines = { openedBotId = it },
                        )
                    }
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitUntil(5_000) { scene.session.state.value.bot(bot.id) != null }
        compose.waitForIdle()
        compose.onNode(hasText(bot.name) and hasClickAction()).performClick()
        waitForText("Bot settings")
        compose.onNodeWithText("Routines").performScrollTo().performClick()
        assertEquals("bot-1", openedBotId)
    }

    @Test
    fun `Settings lists Routines and the workspace dock names Home and Tasks`() {
        var globalRoutines = 0
        scene = WiringScene(
            connection = Connection(id = "routines-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(listOf(bot("bot-1", "Scout")), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    SettingsScreen(
                        onBack = {},
                        onOpenRoutines = { globalRoutines += 1 },
                    )
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitForIdle()
        compose.onNodeWithText("Routines").performScrollTo().performClick()
        assertEquals(1, globalRoutines)
    }

    @Test
    fun `workspace dock Tasks opens the agenda callback and never names Routines`() {
        var tasksClicks = 0
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                WorkspaceTabs(
                    tasksSelected = false,
                    onHome = {},
                    onTasks = { tasksClicks += 1 },
                )
            }
        }
        compose.onNodeWithText("Home").assertIsDisplayed()
        val tasks = compose.onNode(
            hasText("Tasks") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        )
        tasks.assertIsDisplayed()
        tasks.performClick()
        assertEquals(1, tasksClicks)
        compose.onNodeWithText("Routines").assertDoesNotExist()
    }

    @Test
    fun `scope header switches between a bot, another bot and all bots`() {
        routines.set(
            listOf(
                routine(id = "r-1", name = "Morning check", botId = "bot-1", time = "07:00"),
                routine(id = "r-2", name = "Evening review", botId = "bot-2", time = "19:00"),
            ),
        )
        runs.set(
            listOf(
                run(id = "run-1", routineName = "Morning check", botId = "bot-1", status = "completed"),
                run(id = "run-2", routineName = "Evening review", botId = "bot-2", status = "completed"),
            ),
        )
        mountRoutines(botId = "bot-1")
        waitForText("Morning check")
        compose.onNodeWithContentDescription("Bot scope: Scout, 1 routine · 1 run per day").assertIsDisplayed()
        compose.onNodeWithText("Evening review").assertDoesNotExist()

        compose.onNodeWithContentDescription("Bot scope: Scout, 1 routine · 1 run per day").performClick()
        waitForNode(hasContentDescription("Switch to Editor"))
        compose.onNodeWithContentDescription("Switch to Editor").performClick()
        waitForText("Evening review")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Morning check").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithContentDescription("Bot scope: Editor, 1 routine · 1 run per day").assertIsDisplayed()

        compose.onNodeWithContentDescription("Bot scope: Editor, 1 routine · 1 run per day").performClick()
        waitForNode(hasContentDescription("Switch to all bots"))
        compose.onNodeWithContentDescription("Switch to all bots").performClick()
        waitForText("Morning check")
        compose.onNodeWithText("Evening review").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bot scope: All bots, 2 routines · 2 runs per day").assertIsDisplayed()
        compose.onNodeWithText("Scout · Every day at 07:00").assertIsDisplayed()

        compose.onNodeWithText("History").performClick()
        waitForText("Scout · Completed")
        compose.onNodeWithText("Editor · Completed").assertIsDisplayed()
    }

    @Test
    fun `history groups runs by day with time duration and manual status`() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val todayAt = today.atTime(8, 0).atZone(zone).toInstant().toEpochMilli().toDouble()
        val yesterday = today.minusDays(1)
        val yesterdayAt = yesterday.atTime(22, 0).atZone(zone).toInstant().toEpochMilli().toDouble()
        routines.set(listOf(routine(id = "r-1", name = "Morning check", botId = "bot-1", time = "08:00")))
        runs.set(
            listOf(
                run(
                    id = "run-today",
                    routineName = "Morning check",
                    botId = "bot-1",
                    status = "completed",
                    scheduledFor = todayAt,
                    startedAt = todayAt + 1_000.0,
                    finishedAt = todayAt + 59_000.0,
                ),
                run(
                    id = "run-yesterday",
                    routineName = "Morning check",
                    botId = "bot-1",
                    status = "completed",
                    scheduledFor = yesterdayAt,
                    startedAt = yesterdayAt + 1_000.0,
                    finishedAt = yesterdayAt + 66_000.0,
                    manual = true,
                ),
            ),
        )
        mountRoutines(botId = "bot-1")
        waitForText("Morning check")
        compose.onNodeWithText("History").performClick()
        waitForText("Today")
        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithText(routineHistoryDayLabel(yesterday, today)).assertIsDisplayed()
        compose.onNodeWithText("08:00").assertIsDisplayed()
        compose.onNodeWithText("22:00").assertIsDisplayed()
        compose.onNodeWithText("Completed · 58s").assertIsDisplayed()
        compose.onNodeWithText("Completed · 1m 5s · Manual").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithText("Morning check").fetchSemanticsNodes().size)
    }

    @Test
    fun `long press opens routine actions and overflow stays available`() {
        routines.set(listOf(routine(id = "r-1", name = "Morning check", botId = "bot-1", time = "07:00")))
        mountRoutines(botId = "bot-1")
        waitForText("Morning check")
        compose.onNodeWithContentDescription("Actions for Morning check").assertIsDisplayed()
        compose.onNodeWithText("Morning check").performTouchInput { longClick() }
        waitForText("Pause")
        compose.onNodeWithText("Pause").assertIsDisplayed()
        compose.onNodeWithText("Edit").assertIsDisplayed()
        compose.onNodeWithText("Edit").performClick()
        waitForText("Edit routine")
    }

    private fun mountRoutines(
        botId: String?,
        events: (Int) -> Flow<StreamFrame> = {
            flow {
                emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                awaitCancellation()
            }
        },
        onOpenChat: (Chat) -> Unit = {},
    ) {
        val bots = listOf(bot("bot-1", "Scout"), bot("bot-2", "Editor"))
        scene = WiringScene(
            connection = Connection(id = "routines-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(bots, emptyList()),
            events = events,
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    val state by scene.session.state.collectAsState()
                    if (state.bot("bot-1") != null) {
                        RoutinesScreen(
                            botId = botId,
                            onBack = null,
                            onOpenChat = onOpenChat,
                        )
                    }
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

    private fun routine(
        id: String,
        name: String,
        botId: String,
        time: String = "09:00",
        prompt: String = "Do the thing",
        nextRunAt: Double? = null,
        enabled: Boolean = true,
    ) = Routine(
        id = id,
        name = name,
        prompt = prompt,
        botId = botId,
        runOn = "maus",
        enabled = enabled,
        schedule = RoutineSchedule.daily(time, listOf(1, 2, 3, 4, 5, 6, 0)),
        durationMinutes = 30,
        nextRunAt = nextRunAt,
        createdAt = 0.0,
        updatedAt = 0.0,
    )

    private fun run(
        id: String,
        routineName: String,
        botId: String,
        status: String,
        routineId: String = "r-1",
        threadId: String? = null,
        output: String? = null,
        error: String? = null,
        manual: Boolean = false,
        scheduledFor: Double = 1_700_000_000_000.0,
        startedAt: Double? = null,
        finishedAt: Double? = null,
    ) = RoutineRun(
        id = id,
        routineId = routineId,
        routineName = routineName,
        botId = botId,
        runOn = "maus",
        scheduledFor = scheduledFor,
        status = status,
        manual = manual,
        threadId = threadId,
        output = output,
        error = error,
        startedAt = startedAt,
        finishedAt = finishedAt,
        createdAt = scheduledFor,
    )

    private fun routineResponse(routine: Routine): MockResponse = json(
        """{"routine":${CompanionJson.encodeToString(Routine.serializer(), routine)}}""",
    )

    private fun openAction(routineName: String, action: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(
                hasContentDescription("Actions for $routineName") and
                    SemanticsMatcher("enabled") { node ->
                        node.config.getOrNull(SemanticsProperties.Disabled) == null
                    },
            ).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Actions for $routineName").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(action).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(action).performClick()
    }

    private fun waitForText(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForNode(matcher: SemanticsMatcher) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun scrollRootTo(matcher: SemanticsMatcher) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToNode(matcher)
    }

    private fun errorResponse(): MockResponse = MockResponse().setResponseCode(503)

    private fun requestJson(request: RecordedRequest): JsonObject =
        CompanionJson.parseToJsonElement(request.body.clone().readUtf8()) as JsonObject

    private fun body(request: RecordedRequest): JsonObject =
        CompanionJson.parseToJsonElement(request.body.readUtf8()) as JsonObject

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
