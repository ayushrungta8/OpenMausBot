package com.openmausbot.companion.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserPreviewTest {
    @Test
    fun previewUsesPairedRequestAndDecodesFrames() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"format":"jpeg","data":"/9j/"}"""))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setResponseCode(409))
            val connection = requireNotNull(Connection.parse(server.url("/").toString()))
            val client = CompanionClient(connection, "device-token")

            val frame = assertIs<BrowserPreview.Frame>(client.browserPreview("bot-one", "thread/next & +"))
            assertContentEquals(byteArrayOf(-1, -40, -1), frame.bytes)
            assertEquals(BrowserPreview.Closed, client.browserPreview("bot-one", null))
            assertEquals(BrowserPreview.PermissionDenied, client.browserPreview("bot-one", null))
            assertEquals(BrowserPreview.Unavailable, client.browserPreview("bot-one", null))

            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/bots/bot-one/browser/preview", request.requestUrl?.encodedPath)
            assertEquals("thread/next & +", request.requestUrl?.queryParameter("threadId"))
            assertEquals("Bearer device-token", request.getHeader("Authorization"))
            assertEquals(null, server.takeRequest().requestUrl?.queryParameter("threadId"))
        }
    }

    @Test
    fun previewDoesNotFollowRedirectsToTheInteractiveRoute() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/api/bots/bot-one/browser/live"))
            server.enqueue(MockResponse().setResponseCode(204))
            val connection = requireNotNull(Connection.parse(server.url("/").toString()))
            val client = CompanionClient(connection, "device-token")

            assertEquals(BrowserPreview.Unavailable, client.browserPreview("bot-one", null))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun pollingBacksOffWhileClosedAndCancelsTheCurrentRequest() = runTest {
        var requests = 0
        var cancelled = false
        val previews = mutableListOf<BrowserPreview>()
        val collecting = launch {
            pollBrowserPreview {
                requests += 1
                when (requests) {
                    1, 2 -> BrowserPreview.Closed
                    3 -> BrowserPreview.Frame(byteArrayOf(42))
                    else -> try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
            }.toList(previews)
        }

        runCurrent()
        advanceTimeBy(8_999)
        assertEquals(2, requests)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(3, requests)
        assertEquals(listOf(BrowserPreview.Loading, BrowserPreview.Closed), previews.take(2))
        assertIs<BrowserPreview.Frame>(previews.last())
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(4, requests)
        collecting.cancelAndJoin()
        assertTrue(cancelled)
    }

    @Test
    fun missingRouteAndPermissionDenialStopPolling() = runTest {
        assertEquals(
            listOf(BrowserPreview.Loading, BrowserPreview.Unavailable),
            pollBrowserPreview { throw APIError.Status(404) }.take(3).toList(),
        )
        assertEquals(
            listOf(BrowserPreview.Loading, BrowserPreview.PermissionDenied),
            pollBrowserPreview { BrowserPreview.PermissionDenied }.take(3).toList(),
        )
    }
}
