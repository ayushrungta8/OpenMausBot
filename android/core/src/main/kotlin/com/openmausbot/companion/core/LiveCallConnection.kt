package com.openmausbot.companion.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
internal data class LiveCallStart(val call: LiveCallIdentity, val transport: JsonObject)

@Serializable
internal data class LiveCallIdentity(val callId: String)

/** Keeps relay and hang-up pinned to the same paired server that started the call. */
class LiveCall internal constructor(
    private val client: CompanionClient,
    private val callId: String,
    val transport: JsonObject,
) {
    suspend fun relay(body: JsonObject): JsonObject = client.relayLive(body)

    suspend fun isCurrent(): Boolean = client.currentLive().call?.callId == callId

    suspend fun end() {
        client.endLive(callId)
    }
}

@Serializable
internal data class LiveCallCurrent(val call: LiveCallIdentity? = null)

class LiveCallConnection internal constructor(private val client: CompanionClient) {
    suspend fun provider(): String {
        val live = client.config().live
        if (live?.provider == "custom" && live.customProtocol == "gemini") return "gemini"
        return live?.provider ?: "openai"
    }

    suspend fun start(botId: String, threadId: String, sdp: String?): LiveCall {
        val started = client.startLive(botId, threadId, sdp)
        return LiveCall(client, started.call.callId, started.transport)
    }
}
