package com.openmausbot.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class LiveCallClientTest {
    @Test
    fun startRelayAndEndStayOnThePairedServer() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "test-pairing")
            server.enqueue(MockResponse().setResponseCode(201).setBody("""
                {"call":{"callId":"call-fixture"},"transport":{"type":"gemini","session":{"session_id":"fixture"}}}
            """.trimIndent()))

            val connection = LiveCallConnection(client)
            val call = connection.start("bot-fixture", "thread-fixture", null)
            val start = server.takeRequest()
            assertEquals("/api/live/session", start.path)
            assertEquals("Bearer test-pairing", start.getHeader("Authorization"))
            val body = CompanionJson.parseToJsonElement(start.body.readUtf8()).jsonObject
            assertEquals(JsonPrimitive("web"), body["client"])
            assertNull(body["relays"])
            assertEquals(JsonPrimitive("thread-fixture"), body["threadId"])
            assertNull(body["sdp"])

            server.enqueue(MockResponse().setBody("""{"closed":false,"commands":[]}"""))
            assertEquals(JsonPrimitive(false), call.relay(buildJsonObject { put("wait", true) })["closed"])
            assertEquals("/api/live/relay", server.takeRequest().path)

            server.enqueue(MockResponse().setBody("""{"call":{"status":"ended"}}"""))
            call.end()
            val end = server.takeRequest()
            assertEquals("/api/live/call/end", end.path)
            assertEquals(JsonPrimitive("call-fixture"), CompanionJson.parseToJsonElement(end.body.readUtf8()).jsonObject["callId"])
        }
    }

    @Test
    fun serverCanChangeTheProviderBetweenCalls() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "test-pairing")
            val connection = LiveCallConnection(client)
            for (provider in listOf("gemini", "fish", "elevenlabs", "openai", "azure", "custom")) {
                server.enqueue(MockResponse().setBody("""{"live":{"provider":"$provider"}}"""))
                assertEquals(provider, connection.provider())
                assertEquals("/api/config", server.takeRequest().path)
            }
            server.enqueue(MockResponse().setBody("""{"live":{"provider":"custom","customProtocol":"gemini"}}"""))
            assertEquals("gemini", connection.provider())
            assertEquals("/api/config", server.takeRequest().path)
            server.enqueue(MockResponse().setResponseCode(201).setBody("""
                {"call":{"callId":"call-rtc"},"transport":{"type":"webrtc","sdp":"v=0"}}
            """.trimIndent()))
            val offer = "v=0\r\n"
            val call = connection.start("bot-fixture", "thread-fixture", offer)
            val body = CompanionJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals(JsonPrimitive(offer), body["sdp"])
            server.enqueue(MockResponse().setBody("""{"call":{"callId":"call-rtc"}}"""))
            assertEquals(true, call.isCurrent())
            assertEquals("/api/live/call", server.takeRequest().path)
        }
    }
}
