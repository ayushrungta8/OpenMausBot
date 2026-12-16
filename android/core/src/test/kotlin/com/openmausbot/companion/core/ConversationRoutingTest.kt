package com.openmausbot.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationRoutingTest {
    private lateinit var server: MockWebServer

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun resolvesExplicitMainThreadDistinctFromSelectedThreadAndTasksFirst() {
        val bot = bot(
            id = "scout",
            threadId = "selected-2",
            mainThreadId = "main-3",
            tasks = listOf(
                BotTask("first-1", "First in list", 1.0),
                BotTask("selected-2", "Selected on desktop", 2.0),
                BotTask("main-3", "Main", 3.0, modelSelection = ModelSelection("claude", "main-model")),
            ),
        )

        assertEquals("main-3", ConversationRouting.resolveMainThreadId(bot))
        val mainChat = assertIs<Chat.BotChat>(ConversationRouting.resolveMainChat(bot))
        assertEquals("main-3", mainChat.threadId)
        assertEquals("main-model", mainChat.bot.modelSelection.model)
        assertEquals("main-3", mainChat.bot.mainThreadId)
        assertEquals(ChatTarget.Bot("scout", "main-3"), ConversationRouting.resolveMainTarget(bot))
        assertTrue(ConversationRouting.isMainThread(bot, "main-3"))
        assertFalse(ConversationRouting.isMainThread(bot, "selected-2"))
        assertFalse(ConversationRouting.isMainThread(bot, "first-1"))
    }

    @Test
    fun rejectsMissingBlankOrUnresolvableMainThreadWithoutGuessingFromTasksFirstOrThreadId() {
        val tasks = listOf(
            BotTask("first-1", "First in list", 1.0),
            BotTask("selected-2", "Selected on desktop", 2.0),
        )
        val olderServerBot = bot(id = "legacy", threadId = "selected-2", mainThreadId = null, tasks = tasks)
        val blankMainBot = olderServerBot.copy(mainThreadId = "   ")
        val missingMainBot = olderServerBot.copy(mainThreadId = "deleted-main")

        listOf(olderServerBot, blankMainBot, missingMainBot).forEach { candidate ->
            assertNull(ConversationRouting.resolveMainThreadId(candidate))
            assertNull(ConversationRouting.resolveMainBot(candidate))
            assertNull(ConversationRouting.resolveMainChat(candidate))
            assertNull(ConversationRouting.resolveMainTarget(candidate))
            assertFalse(ConversationRouting.isMainThread(candidate))
            assertFalse(ConversationRouting.isMainThread(candidate, "first-1"))
            assertFalse(ConversationRouting.isMainThread(candidate, "selected-2"))
        }

        val minimalBot = bot(id = "minimal", threadId = "main-only", mainThreadId = "main-only", tasks = null)
        assertEquals("main-only", ConversationRouting.resolveMainThreadId(minimalBot))
        assertEquals("main-only", ConversationRouting.resolveMainChat(minimalBot)?.threadId)
    }

    @Test
    fun forTaskPreservesMainThreadIdAndKeepsSelectionUnchanged() {
        val original = bot(
            id = "scout",
            threadId = "selected-2",
            mainThreadId = "main-3",
            tasks = listOf(
                BotTask("first-1", "First", 1.0),
                BotTask("selected-2", "Selected", 2.0),
                BotTask("main-3", "Main", 3.0),
            ),
        )

        val projectedFirst = requireNotNull(original.forTask("first-1"))
        val projectedMain = requireNotNull(original.forTask("main-3"))

        assertEquals("first-1", projectedFirst.threadId)
        assertEquals("main-3", projectedFirst.mainThreadId)
        assertEquals("main-3", projectedMain.threadId)
        assertEquals("main-3", projectedMain.mainThreadId)
        assertEquals("selected-2", original.threadId)
        assertEquals("main-3", original.mainThreadId)
    }

    @Test
    fun enteringFromHomeRespectsChatModeAndFallsBackWithoutGuessingOnOlderServers() {
        val modern = bot(
            id = "scout",
            threadId = "desktop-2",
            mainThreadId = "main-3",
            tasks = listOf(
                BotTask("first-1", "First", 1.0),
                BotTask("desktop-2", "Desktop active", 2.0),
                BotTask("main-3", "Main", 3.0),
                BotTask("remembered-4", "Remembered", 4.0),
            ),
        )
        assertEquals(
            "main-3",
            ConversationRouting.resolveBotEntry(modern, ChatMode.MAIN, rememberedThreadId = "remembered-4").threadId,
        )
        assertEquals(
            "remembered-4",
            ConversationRouting.resolveBotEntry(modern, ChatMode.MULTIPLE, rememberedThreadId = "remembered-4").threadId,
        )
        assertEquals(
            "desktop-2",
            ConversationRouting.resolveBotEntry(modern, ChatMode.MULTIPLE, rememberedThreadId = "deleted-9").threadId,
        )

        val older = modern.copy(mainThreadId = null)
        assertEquals(
            "remembered-4",
            ConversationRouting.resolveBotEntry(older, ChatMode.MAIN, rememberedThreadId = "remembered-4").threadId,
        )
        assertEquals(
            "desktop-2",
            ConversationRouting.resolveBotEntry(older, ChatMode.MAIN, rememberedThreadId = null).threadId,
        )

        val unresolvable = modern.copy(mainThreadId = "gone-main")
        assertEquals(
            "remembered-4",
            ConversationRouting.resolveBotEntry(unresolvable, ChatMode.MAIN, rememberedThreadId = "remembered-4").threadId,
        )
        assertEquals(
            "desktop-2",
            ConversationRouting.resolveBotEntry(unresolvable, ChatMode.MAIN, rememberedThreadId = null).threadId,
        )

        val roomChat = Chat.RoomChat(
            Room(
                id = "room-1",
                threadId = "room-thread",
                name = "Team",
                memberIds = listOf("scout"),
                defaultResponder = GroupResponder("mentions"),
                bulletin = "",
                unread = false,
                createdAt = 1.0,
            ),
        )
        assertEquals(roomChat, ConversationRouting.resolveEntry(roomChat, ChatMode.MAIN, rememberedThreadId = "other"))
    }

    @Test
    fun mainThreadIdSurvivesHydrationStreamUpdatesAndSessionRefresh() = runTest {
        var currentFleet = Fleet(
            bots = listOf(
                bot(
                    id = "scout",
                    threadId = "desktop-2",
                    mainThreadId = "main-3",
                    tasks = listOf(
                        BotTask("desktop-2", "Desktop", 1.0),
                        BotTask("main-3", "Main", 2.0),
                    ),
                ),
            ),
            groups = emptyList(),
        )
        val session = session(
            hydrate = { currentFleet },
            frames = listOf(
                StreamFrame(Frame.Hello(cursor = "c:1", resumed = false), seq = 1),
                StreamFrame(
                    Frame.Bot(
                        currentFleet.bots.single().copy(
                            threadId = "desktop-2",
                            mainThreadId = "main-3",
                            busy = true,
                        ),
                    ),
                    seq = 2,
                ),
            ),
        )
        session.connect()
        runCurrent()

        val hydratedBot = requireNotNull(session.state.value.bot("scout"))
        assertEquals("main-3", hydratedBot.mainThreadId)
        assertEquals("main-3", ConversationRouting.resolveMainChat(session.state.value, "scout")?.threadId)
        assertEquals("main-3", session.state.value.chat(ChatTarget.Bot("scout", "desktop-2"))?.let {
            (it as Chat.BotChat).bot.mainThreadId
        })

        currentFleet = Fleet(
            bots = listOf(
                currentFleet.bots.single().copy(
                    threadId = "desktop-2",
                    mainThreadId = "main-3",
                    busy = false,
                ),
            ),
            groups = emptyList(),
        )
        session.refresh()
        runCurrent()

        val refreshedBot = requireNotNull(session.state.value.bot("scout"))
        assertEquals("main-3", refreshedBot.mainThreadId)
        assertEquals("main-3", ConversationRouting.resolveMainThreadId(refreshedBot))
    }

    @Test
    fun twentyFourPersonalThreadsRoutineRunRunningJobAndPendingApprovalRouteExactly() = runTest {
        val personalThreads = (1..24).map { index ->
            val id = "personal-${index.toString().padStart(2, '0')}"
            when (index) {
                7 -> BotTask(id, "Approval thread", index.toDouble(), activity = "waiting-on-you", unread = true)
                12 -> BotTask(id, "Main", index.toDouble())
                19 -> BotTask(id, "Running job", index.toDouble(), busy = true, activity = "working")
                else -> BotTask(id, "Personal $index", index.toDouble())
            }
        }
        val routineRun = BotTask(
            threadId = "routine-run-1",
            title = "Morning digest run",
            createdAt = 25.0,
            routineRunId = "run-abc",
            busy = true,
            activity = "working",
        )
        val approvalCard = Message(
            id = "approval-msg",
            role = Message.Role.BOT,
            kind = Message.Kind.OPTIONS,
            at = 50.0,
            card = OptionCard(
                title = "Approval needed",
                subtitle = "Run test suite",
                options = listOf("Allow", "Deny"),
                requestId = "req-7",
                tool = "Bash",
            ),
        )
        val routines = (0..6).map { index ->
            Routine(
                id = "routine-${index + 1}",
                name = "Daily routine ${index + 1}",
                prompt = "Run daily check ${index + 1}",
                botId = "scout",
                runOn = "maus",
                enabled = true,
                schedule = RoutineSchedule.daily(
                    time = "${(7 + index).toString().padStart(2, '0')}:00",
                    weekdays = (1..7).toList(),
                ),
                durationMinutes = 30,
                createdAt = 1.0,
                updatedAt = 1.0,
            )
        }
        val routineResponse = RoutinesResponse(
            routines = routines,
            runs = listOf(
                RoutineRun(
                    id = "run-abc",
                    routineId = "routine-1",
                    routineName = "Daily routine 1",
                    botId = "scout",
                    runOn = "maus",
                    scheduledFor = 90.0,
                    status = "running",
                    manual = false,
                    threadId = "routine-run-1",
                    startedAt = 91.0,
                    createdAt = 90.0,
                ),
            ),
        )
        var hydratedBot = bot(
            id = "scout",
            threadId = "personal-03",
            mainThreadId = "personal-12",
            tasks = personalThreads + routineRun,
        )

        val session = session(
            hydrate = { Fleet(listOf(hydratedBot), emptyList()) },
            frames = listOf(
                StreamFrame(Frame.Hello(cursor = "c:1", resumed = false), seq = 1),
                StreamFrame(Frame.Message("personal-07", approvalCard), seq = 2),
            ),
        )

        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                return when {
                    request.method == "GET" && request.path == "/api/routines" ->
                        json(CompanionJson.encodeToString(RoutinesResponse.serializer(), routineResponse))
                    request.method == "POST" && request.path == "/api/bots/scout/messages" -> json("{}")
                    request.method == "POST" && request.path == "/api/threads/personal-07/respond" -> json("{}")
                    else -> json("{}", 404)
                }
            }
        }
        session.connect()
        runCurrent()

        val liveBot = requireNotNull(session.state.value.bot("scout"))
        assertEquals(24, liveBot.visibleTasks.size)
        assertTrue(liveBot.visibleTasks.none { it.threadId == "routine-run-1" })
        assertEquals("personal-12", ConversationRouting.resolveMainThreadId(liveBot))

        val loadedRoutines = assertNotNull(session.loadRoutines())
        assertEquals(7, loadedRoutines.routines.size)
        assertEquals(7, loadedRoutines.routines.map { it.id }.toSet().size)
        assertTrue(loadedRoutines.routines.all { it.botId == "scout" })
        assertTrue(loadedRoutines.routines.all { it.schedule.type == RoutineSchedule.Kind.DAILY })
        assertTrue(loadedRoutines.routines.all { it.schedule.weekdays == (1..7).toList() })
        assertEquals(listOf("routine-run-1"), loadedRoutines.runs.map { it.threadId })

        val homeMain = ConversationRouting.resolveBotEntry(liveBot, ChatMode.MAIN, rememberedThreadId = "personal-03")
        assertEquals("personal-12", homeMain.threadId)

        val homeMultiple = ConversationRouting.resolveBotEntry(liveBot, ChatMode.MULTIPLE, rememberedThreadId = "personal-03")
        assertEquals("personal-03", homeMultiple.threadId)

        val runningJob = requireNotNull(ConversationRouting.resolveExplicitChat(liveBot, "personal-19"))
        assertEquals("personal-19", runningJob.threadId)
        assertTrue(runningJob.busy)

        val approvalChat = requireNotNull(ConversationRouting.resolveExplicitChat(liveBot, "personal-07"))
        assertEquals("personal-07", approvalChat.threadId)
        assertEquals(listOf("personal-07"), session.state.value.pendingApprovals.map(PendingApproval::threadId))

        val routineChat = requireNotNull(ConversationRouting.resolveExplicitChat(liveBot, "routine-run-1"))
        assertEquals("routine-run-1", routineChat.threadId)
        assertNull(ConversationRouting.resolveExplicitChat(liveBot, "non-existent"))

        coroutineScope {
            val mainReply = async { session.send("Reply in main", homeMain) }
            val jobReply = async { session.send("Update running job", runningJob) }
            val approval = async { session.answer(approvalChat, requireNotNull(approvalCard.card), "Allow") }
            mainReply.await()
            jobReply.await()
            approval.await()
        }

        val observed = mutableListOf<RecordedRequest>()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (
                observed.count { it.path == "/api/bots/scout/messages" } >= 2 &&
                observed.any { it.path == "/api/threads/personal-07/respond" }
            ) break
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) break
            val request = server.takeRequest(remaining, TimeUnit.NANOSECONDS) ?: break
            observed += request
        }
        val sendRequests = observed.filter { it.path == "/api/bots/scout/messages" }
        val approvalRequest = assertNotNull(
            observed.firstOrNull { it.path == "/api/threads/personal-07/respond" },
            "missing approval request; recorded=" + synchronized(requests) { requests.map { "${it.method} ${it.path}" } },
        )
        assertEquals(2, sendRequests.size)
        val sendBodies = sendRequests.map(::body)
        assertEquals(
            mapOf("personal-12" to "Reply in main", "personal-19" to "Update running job"),
            sendBodies.associate { it.getValue("threadId") to it.getValue("text") },
        )
        val approvalBody = body(approvalRequest)
        assertEquals("POST", approvalRequest.method)
        assertEquals("req-7", approvalBody["requestId"])
        assertEquals("allow", approvalBody["behavior"])
        assertEquals("personal-03", session.state.value.bot("scout")?.threadId)
        assertEquals("personal-12", session.state.value.bot("scout")?.mainThreadId)
        assertEquals(true, session.state.value.botForThread("personal-19")?.busy)

        hydratedBot = hydratedBot.copy(threadId = "personal-04")
        session.refresh()
        runCurrent()
        val refreshedBot = requireNotNull(session.state.value.bot("scout"))
        assertEquals("personal-04", refreshedBot.threadId)
        assertEquals("personal-12", refreshedBot.mainThreadId)
        assertEquals(
            "personal-12",
            ConversationRouting.resolveBotEntry(refreshedBot, ChatMode.MAIN, rememberedThreadId = "personal-03").threadId,
        )
        assertEquals(
            "personal-03",
            ConversationRouting.resolveBotEntry(refreshedBot, ChatMode.MULTIPLE, rememberedThreadId = "personal-03").threadId,
        )

        session.disconnect()
        hydratedBot = hydratedBot.copy(threadId = "personal-05")
        session.connect()
        runCurrent()
        val reconnectedBot = requireNotNull(session.state.value.bot("scout"))
        assertEquals("personal-05", reconnectedBot.threadId)
        assertEquals("personal-12", reconnectedBot.mainThreadId)
        assertEquals(
            "personal-03",
            ConversationRouting.resolveBotEntry(reconnectedBot, ChatMode.MULTIPLE, rememberedThreadId = "personal-03").threadId,
        )

        val olderBot = liveBot.copy(mainThreadId = null)
        assertNull(ConversationRouting.resolveMainThreadId(olderBot))
        assertNull(ConversationRouting.resolveMainChat(olderBot))
        assertEquals(
            "personal-03",
            ConversationRouting.resolveBotEntry(olderBot, ChatMode.MAIN, rememberedThreadId = "personal-03").threadId,
        )
        assertEquals(
            "personal-03",
            ConversationRouting.resolveBotEntry(olderBot, ChatMode.MAIN, rememberedThreadId = null).threadId,
        )
        assertEquals("personal-19", ConversationRouting.resolveExplicitTarget(olderBot, "personal-19")?.threadId)
        assertEquals("personal-07", ConversationRouting.resolveExplicitTarget(olderBot, "personal-07")?.threadId)
    }

    private suspend fun TestScope.session(
        hydrate: suspend () -> Fleet,
        frames: List<StreamFrame> = emptyList(),
    ): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        return Session(
            scope = backgroundScope,
            connectionStore = object : ConnectionStore {
                override suspend fun load(): Connection = connection
                override suspend fun save(connection: Connection) = Unit
                override suspend fun clear() = Unit
                override suspend fun loadRegistry() = ConnectionRegistryRestore(
                    ConnectionRegistry(listOf(connection), connection.id),
                    migratedLegacyConnection = false,
                )
            },
            tokenStore = object : TokenStore {
                override suspend fun save(connectionId: String, token: String) = Unit
                override suspend fun read(connectionId: String): TokenStore.ReadResult =
                    TokenStore.ReadResult.Found("device-token")
                override suspend fun remove(connectionId: String) = Unit
            },
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            eventsFn = { _, _, _ ->
                flow {
                    frames.forEach { emit(it) }
                    awaitCancellation()
                }
            },
            hydrateFn = { _, _ -> hydrate() },
            instancesFn = { emptyList() },
            metadataFn = { throw APIError.Status(404) },
        ).also { it.awaitRestored() }
    }

    private fun bot(
        id: String,
        threadId: String,
        mainThreadId: String? = null,
        tasks: List<BotTask>? = emptyList(),
    ): Bot = Bot(
        id = id,
        threadId = threadId,
        name = id,
        title = "",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("instance", "model"),
        createdAt = 1.0,
        tasks = tasks,
        mainThreadId = mainThreadId,
    )

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun body(request: RecordedRequest): Map<String, String> =
        CompanionJson.parseToJsonElement(request.body.readUtf8()).jsonObject
            .mapValues { it.value.jsonPrimitive.content }
}
