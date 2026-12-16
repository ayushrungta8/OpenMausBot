package com.openmausbot.companion.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy

@OptIn(ExperimentalCoroutinesApi::class)
class QuoteSessionTest {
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
    fun quoteWireFieldsDecodeAndOlderMessagesStayUnquoted() {
        val messages = CompanionJson.decodeFromString<List<Message>>(
            """
            [
              {"id":"old","role":"user","kind":"text","at":1,"text":"Earlier"},
              {"id":"reply","role":"bot","kind":"text","at":2,"text":"Answer",
               "quote":{"threadId":"source-thread","messageId":"source-1","kind":"shortlist"}}
            ]
            """.trimIndent(),
        )
        assertNull(messages[0].quote)
        val quote = assertNotNull(messages[1].quote)
        assertEquals("source-thread", quote.threadId)
        assertEquals("source-1", quote.messageId)
        assertEquals(QuoteKind.SHORTLIST, quote.kind)
        assertTrue(CompanionJson.encodeToString(messages[1]).contains("\"kind\":\"shortlist\""))
    }

    @Test
    fun resolvedQuoteParsesAvailableAndUnavailableResponses() {
        val response = CompanionJson.decodeFromString<ResolvedQuote>(
            """
            {"available":true,"threadId":"source-thread","messageId":"source-1",
             "kind":"choice","role":"user","author":"Ada","at":1000.0,
             "text":"Use the exact option."}
            """.trimIndent(),
        )
        val available = assertIs<ResolvedQuote.Available>(response)
        assertEquals("source-thread", available.threadId)
        assertEquals("source-1", available.messageId)
        assertEquals(QuoteKind.CHOICE, available.kind)
        assertEquals(Message.Role.USER, available.role)
        assertEquals("Ada", available.author)
        assertEquals(1000.0, available.at)
        assertEquals("Use the exact option.", available.text)
        assertEquals(
            available,
            CompanionJson.decodeFromString<ResolvedQuote>(
                CompanionJson.encodeToString<ResolvedQuote>(available),
            ),
        )
        assertEquals(
            ResolvedQuote.Unavailable,
            CompanionJson.decodeFromString<ResolvedQuote>("""{"available":false}"""),
        )
    }

    @Test
    fun clientQuoteTreatsUnavailableMissingAndFailedResponsesAsUnavailable() = runBlocking {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        val client = CompanionClient(connection, "device-token")
        server.enqueue(json(CompanionJson.encodeToString<ResolvedQuote>(ResolvedQuote.Available(
            threadId = "source-thread",
            messageId = "source-1",
            kind = QuoteKind.RECOMMENDATION,
            role = Message.Role.BOT,
            author = "Scout",
            at = 1000.0,
            text = "Check the failing test.",
        ))))

        val found = assertIs<ResolvedQuote.Available>(client.quote("reply-thread", "reply-1"))
        assertEquals("source-thread", found.threadId)
        assertEquals("source-1", found.messageId)

        server.enqueue(json("""{"available":false}"""))
        assertEquals(ResolvedQuote.Unavailable, client.quote("reply-thread", "reply-1"))
        server.enqueue(json("""{"error":"Not found"}""", code = 404))
        assertEquals(ResolvedQuote.Unavailable, client.quote("reply-thread", "reply-1"))
        server.enqueue(json("""{"error":"Boom"}""", code = 500))
        assertEquals(ResolvedQuote.Unavailable, client.quote("reply-thread", "reply-1"))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
        assertEquals(ResolvedQuote.Unavailable, client.quote("reply-thread", "reply-1"))
        server.takeRequest()

        val requests = List(4) { server.takeRequest() }
        assertEquals(List(4) { "GET" }, requests.map { it.method })
        assertEquals(
            List(4) { "/api/threads/reply-thread/messages/reply-1/quote" },
            requests.map { it.path },
        )
    }

    @Test
    fun quoteResolutionAndUnavailablePreviewOmitSourceContent() = runTest {
        val quote = MessageQuote("source-thread", "source-1", QuoteKind.RECOMMENDATION)
        val reply = Message(
            "reply-1",
            Message.Role.BOT,
            Message.Kind.TEXT,
            20.0,
            text = "Latest",
            quote = quote,
        )
        val session = session(hydrate = { Fleet(listOf(bot(messages = listOf(reply))), emptyList()) })

        server.enqueue(json("""{"available":false}"""))
        assertEquals(ResolvedQuote.Unavailable, session.resolveQuote("task-1", reply))
        assertEquals("/api/threads/task-1/messages/reply-1/quote", server.takeRequest().path)
        assertNull(session.resolveQuote("task-1", reply.copy(quote = null)))

        server.enqueue(json("""{"available":false}"""))
        val preview = session.openQuotePreview(
            "task-1",
            "reply-1",
            quote,
            QuoteReturnState(threadId = "task-1", anchorMessageId = "reply-1"),
        )
        val state = assertNotNull(preview)
        assertFalse(state.loading)
        assertEquals(ResolvedQuote.Unavailable, state.resolved)
        assertNull(state.source)
        assertNull(state.highlightedMessage)
        assertTrue(state.messages.isEmpty())
        assertEquals("/api/threads/task-1/messages/reply-1/quote", server.takeRequest().path)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun openQuotePreviewNeverChangesActiveStateLeafFocusOrSendsMutations() = runTest {
        val question = Message("question", Message.Role.USER, Message.Kind.TEXT, 10.0, text = "Question")
        val oldAnswer = Message(
            "answer-old",
            Message.Role.BOT,
            Message.Kind.TEXT,
            20.0,
            text = "Older branch answer",
            parentId = "question",
        )
        val currentAnswer = Message(
            "answer-current",
            Message.Role.BOT,
            Message.Kind.TEXT,
            30.0,
            text = "Current answer",
            parentId = "question",
        )
        val scout = bot(messages = listOf(question, oldAnswer, currentAnswer), activeLeafId = "answer-current")
        val room = room("room-1", "room-task-2", listOf("room-task-1", "room-task-2"))
        val session = session(hydrate = { Fleet(listOf(scout), listOf(room)) })
        server.enqueue(json(CompanionJson.encodeToString(
            ThreadPage(listOf(question, currentAnswer), hasMore = false, activeLeafId = "answer-current"),
        )))
        assertNotNull(session.open(SearchHit(
            threadId = "task-1",
            messageId = "answer-current",
            at = 30.0,
            role = Message.Role.BOT,
            kind = Message.Kind.TEXT,
            snippet = "Current answer",
            matchStart = 0,
            matchLength = 7,
            botId = "scout",
            name = "Scout",
            onActivePath = true,
        )))
        server.takeRequest()
        assertEquals("answer-current", session.focusedMessageId.value)
        val before = session.state.value
        assertEquals("answer-current", before.activeLeafIds["task-1"])
        assertEquals("task-1", before.bot("scout")?.threadId)
        assertEquals("room-task-2", before.rooms.single().threadId)

        val quote = MessageQuote("task-1", "answer-old", QuoteKind.RECOMMENDATION)
        server.enqueue(json(CompanionJson.encodeToString<ResolvedQuote>(ResolvedQuote.Available(
            threadId = "task-1",
            messageId = "answer-old",
            kind = QuoteKind.RECOMMENDATION,
            role = Message.Role.BOT,
            author = "Scout",
            at = 20.0,
            text = "Older branch answer",
        ))))
        server.enqueue(json(CompanionJson.encodeToString(
            ThreadPage(listOf(question, oldAnswer), hasMore = false),
        )))
        val returnState = QuoteReturnState(
            threadId = "task-1",
            anchorMessageId = "answer-current",
            firstVisibleItemIndex = 4,
            firstVisibleItemScrollOffset = 12,
            followingLatest = false,
        )

        val preview = assertNotNull(
            session.openQuotePreview("task-1", "answer-current", quote, returnState),
        )

        assertEquals("task-1", preview.quote.threadId)
        assertEquals("answer-old", preview.quote.messageId)
        assertEquals("Older branch answer", preview.source?.text)
        assertEquals(listOf("question", "answer-old"), preview.messages.map(Message::id))
        assertTrue(session.state.value === before)
        assertEquals("answer-current", session.state.value.activeLeafIds["task-1"])
        assertEquals("answer-current", session.state.value.botForThread("task-1")?.activeLeafId)
        assertEquals("task-1", session.state.value.bot("scout")?.threadId)
        assertEquals("room-task-2", session.state.value.rooms.single().threadId)
        assertEquals("answer-current", session.focusedMessageId.value)
        assertNull(session.actionError)

        val requests = List(2) { server.takeRequest() }
        assertEquals(
            listOf(
                "GET /api/threads/task-1/messages/answer-current/quote",
                "GET /api/threads/task-1/messages?limit=50&around=answer-old",
            ),
            requests.map { "${it.method} ${it.path}" },
        )
        assertEquals(3, server.requestCount)
        assertEquals(returnState, session.closeQuotePreview())
        assertNull(session.quotePreview.value)
        assertTrue(session.state.value === before)
        assertEquals("answer-current", session.focusedMessageId.value)
    }

    @Test
    fun olderBranchPreviewPreservesActiveLeafAndCloseRestoresReturnState() = runTest {
        val oldAnswer = Message("old-answer", Message.Role.BOT, Message.Kind.TEXT, 20.0, text = "Old branch")
        val currentAnswer = Message("current-answer", Message.Role.BOT, Message.Kind.TEXT, 30.0, text = "Current")
        val scout = bot(messages = listOf(oldAnswer, currentAnswer), activeLeafId = "current-answer")
        val session = session(
            hydrate = { Fleet(listOf(scout), emptyList()) },
            frames = listOf(StreamFrame(Frame.Hello(cursor = "c:1", resumed = false), seq = 1)),
        )
        session.connect()
        runCurrent()
        val before = session.state.value
        val returnState = QuoteReturnState(
            threadId = "task-1",
            anchorMessageId = "current-answer",
            firstVisibleItemIndex = 2,
            firstVisibleItemScrollOffset = 8,
            followingLatest = true,
        )
        server.enqueue(json(CompanionJson.encodeToString<ResolvedQuote>(ResolvedQuote.Available(
            threadId = "task-1",
            messageId = "old-answer",
            kind = QuoteKind.SHORTLIST,
            role = Message.Role.BOT,
            author = "Scout",
            at = 20.0,
            text = "Old branch",
        ))))
        server.enqueue(json(CompanionJson.encodeToString(
            ThreadPage(listOf(oldAnswer), hasMore = true),
        )))

        val preview = assertNotNull(session.openQuotePreview(
            "task-1",
            "current-answer",
            MessageQuote("task-1", "old-answer", QuoteKind.SHORTLIST),
            returnState,
        ))

        assertEquals("Old branch", preview.source?.text)
        assertEquals("current-answer", session.state.value.activeLeafIds["task-1"])
        assertEquals("current-answer", session.state.value.botForThread("task-1")?.activeLeafId)
        assertTrue(session.state.value === before)
        assertEquals(returnState, session.closeQuotePreview())
        assertTrue(session.state.value === before)
        assertNull(session.quotePreview.value)
        session.disconnect()
    }

    @Test
    fun loadEarlierPreviewPrependsUniqueMessagesAndKeepsHighlightAndReturnState() = runTest {
        val session = session()
        val returnState = QuoteReturnState(
            threadId = "reply-thread",
            anchorMessageId = "reply-1",
            firstVisibleItemIndex = 7,
            firstVisibleItemScrollOffset = 3,
            followingLatest = false,
        )
        val earlierTen = Message("m10", Message.Role.USER, Message.Kind.TEXT, 10.0, text = "Ten")
        val source = Message("source-20", Message.Role.BOT, Message.Kind.TEXT, 20.0, text = "Source")
        val five = Message("m5", Message.Role.USER, Message.Kind.TEXT, 5.0, text = "Five")
        server.enqueue(json(CompanionJson.encodeToString<ResolvedQuote>(ResolvedQuote.Available(
            threadId = "source-thread",
            messageId = "source-20",
            kind = QuoteKind.CHOICE,
            role = Message.Role.BOT,
            author = "Scout",
            at = 20.0,
            text = "Fresh source text",
        ))))
        server.enqueue(json(CompanionJson.encodeToString(
            ThreadPage(listOf(earlierTen, source), hasMore = true),
        )))

        val opened = assertNotNull(session.openQuotePreview(
            "reply-thread",
            "reply-1",
            MessageQuote("source-thread", "source-20", QuoteKind.CHOICE),
            returnState,
        ))
        assertEquals(listOf("m10", "source-20"), opened.messages.map(Message::id))
        assertEquals("Fresh source text", opened.highlightedMessage?.text)
        assertTrue(opened.hasMore)

        server.enqueue(json(CompanionJson.encodeToString(
            ThreadPage(listOf(five, earlierTen), hasMore = false),
        )))
        val paged = assertNotNull(session.loadEarlierPreview())

        assertEquals(listOf("m5", "m10", "source-20"), paged.messages.map(Message::id))
        assertFalse(paged.hasMore)
        assertFalse(paged.loadingOlder)
        assertEquals("source-thread", paged.source?.threadId)
        assertEquals("source-20", paged.quote.messageId)
        assertEquals("Fresh source text", paged.highlightedMessage?.text)
        assertEquals(returnState, paged.returnState)

        val requests = List(3) { server.takeRequest() }
        assertEquals(
            listOf(
                "GET /api/threads/reply-thread/messages/reply-1/quote",
                "GET /api/threads/source-thread/messages?limit=50&around=source-20",
                "GET /api/threads/source-thread/messages?limit=50&before=m10",
            ),
            requests.map { "${it.method} ${it.path}" },
        )
        assertEquals(returnState, session.closeQuotePreview())
        assertNull(session.loadEarlierPreview())
    }

    @Test
    fun accountSwitchClearsPreviewAndDiscardsLatePagedSource() = runTest {
        val first = requireNotNull(Connection.parse(server.url("/").toString()))
            .copy(id = "first", name = "First")
        val second = first.copy(id = "second", name = "Second")
        val olderStarted = CountDownLatch(1)
        val releaseOlder = CountDownLatch(1)
        val source = Message("source-20", Message.Role.BOT, Message.Kind.TEXT, 20.0, text = "Source")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("/quote") -> json(CompanionJson.encodeToString<ResolvedQuote>(
                        ResolvedQuote.Available(
                            threadId = "source-thread",
                            messageId = "source-20",
                            kind = QuoteKind.CHOICE,
                            role = Message.Role.BOT,
                            author = "Scout",
                            at = 20.0,
                            text = "Source",
                        ),
                    ))
                    path.contains("around=") -> json(CompanionJson.encodeToString(
                        ThreadPage(listOf(source), hasMore = true),
                    ))
                    path.contains("before=") -> {
                        olderStarted.countDown()
                        check(releaseOlder.await(5, TimeUnit.SECONDS)) { "paging response was not released" }
                        json(CompanionJson.encodeToString(
                            ThreadPage(
                                listOf(Message("m5", Message.Role.USER, Message.Kind.TEXT, 5.0, text = "Five")),
                                hasMore = false,
                            ),
                        ))
                    }
                    else -> json("{}", code = 404)
                }
            }
        }
        val session = session(connections = listOf(first, second))
        val returnState = QuoteReturnState(threadId = "reply-thread", anchorMessageId = "reply-1")
        assertNotNull(session.openQuotePreview(
            "reply-thread",
            "reply-1",
            MessageQuote("source-thread", "source-20", QuoteKind.CHOICE),
            returnState,
        ))
        val generation = session.quoteBindingGeneration.value
        val paging = async { session.loadEarlierPreview() }
        try {
            assertTrue(withContext(Dispatchers.IO) { olderStarted.await(5, TimeUnit.SECONDS) })
            session.switchComputer("second")
            runCurrent()
            assertEquals("second", session.connection.value?.id)
        } finally {
            releaseOlder.countDown()
        }
        assertTrue(session.quoteBindingGeneration.value > generation)
        assertNull(session.quotePreview.value)
        assertNull(paging.await())
        assertNull(session.quotePreview.value)
    }

    @Test
    fun accountSwitchDiscardsLateQuoteResolutionFromPreviousBinding() = runTest {
        val first = requireNotNull(Connection.parse(server.url("/").toString()))
            .copy(id = "first", name = "First")
        val second = first.copy(id = "second", name = "Second")
        val quoteStarted = CountDownLatch(1)
        val releaseQuote = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                quoteStarted.countDown()
                check(releaseQuote.await(5, TimeUnit.SECONDS)) { "quote response was not released" }
                return json(CompanionJson.encodeToString<ResolvedQuote>(
                    ResolvedQuote.Available(
                        threadId = "source-thread",
                        messageId = "source-20",
                        kind = QuoteKind.CHOICE,
                        role = Message.Role.BOT,
                        author = "Scout",
                        at = 20.0,
                        text = "Source",
                    ),
                ))
            }
        }
        val session = session(connections = listOf(first, second))
        val generation = session.quoteBindingGeneration.value
        val resolution = async { session.resolveQuote("reply-thread", "reply-1") }
        try {
            assertTrue(withContext(Dispatchers.IO) { quoteStarted.await(5, TimeUnit.SECONDS) })
            session.switchComputer("second")
            runCurrent()
            assertEquals("second", session.connection.value?.id)
        } finally {
            releaseQuote.countDown()
        }
        assertTrue(session.quoteBindingGeneration.value > generation)
        assertEquals(ResolvedQuote.Unavailable, resolution.await())
    }

    @Test
    fun accountSwitchDuringPreviewFetchNeverPublishesPreview() = runTest {
        val first = requireNotNull(Connection.parse(server.url("/").toString()))
            .copy(id = "first", name = "First")
        val second = first.copy(id = "second", name = "Second")
        val aroundStarted = CountDownLatch(1)
        val releaseAround = CountDownLatch(1)
        val source = Message("source-20", Message.Role.BOT, Message.Kind.TEXT, 20.0, text = "Source")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("/quote") -> json(CompanionJson.encodeToString<ResolvedQuote>(
                        ResolvedQuote.Available(
                            threadId = "source-thread",
                            messageId = "source-20",
                            kind = QuoteKind.CHOICE,
                            role = Message.Role.BOT,
                            author = "Scout",
                            at = 20.0,
                            text = "Source",
                        ),
                    ))
                    path.contains("around=") -> {
                        aroundStarted.countDown()
                        check(releaseAround.await(5, TimeUnit.SECONDS)) { "around response was not released" }
                        json(CompanionJson.encodeToString(
                            ThreadPage(listOf(source), hasMore = false),
                        ))
                    }
                    else -> json("{}", code = 404)
                }
            }
        }
        val session = session(connections = listOf(first, second))
        val generation = session.quoteBindingGeneration.value
        val opening = async {
            session.openQuotePreview(
                "reply-thread",
                "reply-1",
                MessageQuote("source-thread", "source-20", QuoteKind.CHOICE),
            )
        }
        try {
            assertTrue(withContext(Dispatchers.IO) { aroundStarted.await(5, TimeUnit.SECONDS) })
            session.switchComputer("second")
            runCurrent()
            assertEquals("second", session.connection.value?.id)
        } finally {
            releaseAround.countDown()
        }
        assertTrue(session.quoteBindingGeneration.value > generation)
        assertNull(opening.await())
        assertNull(session.quotePreview.value)
    }

    @Test
    fun openingPageSynthesizesMissingHighlightedSourceAndPrependingDeduplicates() {
        val quote = MessageQuote("source-thread", "source-1", QuoteKind.CHOICE)
        val available = ResolvedQuote.Available(
            threadId = "source-thread",
            messageId = "source-1",
            kind = QuoteKind.CHOICE,
            role = Message.Role.USER,
            author = "Ada",
            at = 1000.0,
            text = "Exact source text",
        )
        val resolved = QuotePreviewState(quote = quote).withResolved(available)
        assertEquals("source-1", resolved.targetMessageId)
        assertEquals("Exact source text", resolved.highlightedMessage?.text)
        assertEquals(Message.Role.USER, resolved.highlightedMessage?.role)

        val other = Message("other", Message.Role.BOT, Message.Kind.TEXT, 5.0, text = "Other")
        val opening = resolved.withOpeningPage(ThreadPage(listOf(other), hasMore = true))
        assertEquals(listOf("other", "source-1"), opening.messages.map(Message::id))
        assertTrue(opening.hasMore)

        val earlier = Message("m5", Message.Role.USER, Message.Kind.TEXT, 1.0, text = "Five")
        val paged = opening.prependPage(ThreadPage(listOf(earlier, other), hasMore = false))
        assertEquals(listOf("m5", "other", "source-1"), paged.messages.map(Message::id))
        assertFalse(paged.hasMore)
        assertEquals(available, paged.source)
        assertEquals("source-thread", paged.quote.threadId)
    }

    @Test
    fun attentionFocusUsesLoadedMessageAndNeverChangesBranch() = runTest {
        val question = Message("ask", Message.Role.BOT, Message.Kind.TEXT, 10.0, text = "Which day?")
        val other = question.copy(id = "other", at = 20.0)
        val session = sessionWithHistory(bot(messages = listOf(question, other)))
        val before = session.state.value
        assertFalse(session.focusMessage("task-1", "ask"))
        assertFalse(session.focusMessage("unknown", "other"))
        assertNull(session.focusedMessageId.value)
        assertTrue(session.focusMessage("task-1", "other"))
        assertEquals("other", session.focusedMessageId.value)
        session.consumeFocus("other")
        assertNull(session.focusedMessageId.value)
        assertEquals(before, session.state.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun attentionFocusConnectsOlderQuestionToActiveLeafWithoutSendingAnything() = runTest {
        val question = Message("ask", Message.Role.BOT, Message.Kind.TEXT, 10.0, text = "Which day?")
        val middle = question.copy(id = "middle", at = 20.0, parentId = "ask")
        val latest = middle.copy(id = "latest", at = 30.0, parentId = "middle")
        val session = sessionWithHistory(bot(messages = listOf(latest)).copy(hasMore = true))
        server.enqueue(json(CompanionJson.encodeToString(ThreadPage(listOf(middle), true))))
        server.enqueue(json(CompanionJson.encodeToString(ThreadPage(listOf(question), false))))
        assertTrue(session.focusMessage("task-1", "ask"))
        assertEquals("ask", session.focusedMessageId.value)
        assertEquals(listOf(question, middle, latest), session.state.value.visibleTranscript("task-1"))
        assertEquals("latest", session.state.value.activeLeafIds["task-1"])
        session.consumeFocus("ask")
        assertFalse(session.focusMessage("task-1", "gone"))
        assertNull(session.focusedMessageId.value)
        assertEquals(2, server.requestCount)
        for (cursor in listOf("latest", "middle")) {
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals(cursor, request.requestUrl?.queryParameter("before"))
        }
    }

    private suspend fun TestScope.sessionWithHistory(bot: Bot): Session {
        val session = session(
            hydrate = { Fleet(listOf(bot), emptyList()) },
            frames = listOf(StreamFrame(Frame.Hello(cursor = "c:1", resumed = false), seq = 1)),
        )
        session.connect()
        runCurrent()
        return session
    }

    private suspend fun TestScope.session(
        hydrate: suspend () -> Fleet = { Fleet(emptyList(), emptyList()) },
        connections: List<Connection>? = null,
        frames: List<StreamFrame> = emptyList(),
    ): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        val restored = connections ?: listOf(connection)
        return Session(
            scope = backgroundScope,
            connectionStore = object : ConnectionStore {
                override suspend fun load(): Connection = restored.first()
                override suspend fun save(connection: Connection) = Unit
                override suspend fun clear() = Unit
                override suspend fun loadRegistry() = ConnectionRegistryRestore(
                    ConnectionRegistry(restored, restored.first().id),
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
                if (frames.isEmpty()) {
                    emptyFlow()
                } else {
                    flow {
                        frames.forEach { emit(it) }
                        awaitCancellation()
                    }
                }
            },
            hydrateFn = { _, _ -> hydrate() },
            instancesFn = { emptyList() },
            metadataFn = { throw APIError.Status(404) },
        ).also { it.awaitRestored() }
    }

    private fun bot(
        id: String = "scout",
        active: String = "task-1",
        tasks: List<String> = listOf("task-1", "task-2"),
        messages: List<Message> = emptyList(),
        activeLeafId: String? = messages.lastOrNull()?.id,
    ): Bot = Bot(
        id = id,
        threadId = active,
        name = id.replaceFirstChar { it.uppercase() },
        title = "",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("instance", "model"),
        createdAt = 1.0,
        tasks = tasks.mapIndexed { index, threadId ->
            BotTask(threadId, "Task ${index + 1}", index.toDouble())
        },
        messages = messages,
        activeLeafId = activeLeafId,
    )

    private fun room(id: String, threadId: String, tasks: List<String> = emptyList()): Room = Room(
        id = id,
        threadId = threadId,
        name = id,
        memberIds = emptyList(),
        defaultResponder = GroupResponder("mentions"),
        bulletin = "",
        unread = false,
        createdAt = 1.0,
        tasks = tasks.mapIndexed { index, task -> BotTask(task, "Task ${index + 1}", index.toDouble()) }
            .takeIf { it.isNotEmpty() },
    )

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
