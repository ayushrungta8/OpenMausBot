package com.openmausbot.companion.push

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.openmausbot.companion.OpenMausApp
import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Session
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PreviewPushApp : OpenMausApp() {
    internal val refreshedToken = MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        if (FirebaseApp.getApps(this).isEmpty()) return
        val firebase = FirebaseMessaging.getInstance()
        appScope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    session.connection, session.status, refreshedToken, chatPreferences.pushReplyPreviews,
                ) { connection, status, token, previews ->
                    Triple(connection?.id?.takeIf { status == Session.Status.Live }, token, previews)
                }.collectLatest { (pairingId, token, previews) ->
                    if (pairingId != null) syncPushRegistration(firebase, pairingId, token, previews)
                }
            }
        }
    }

    private suspend fun syncPushRegistration(
        firebase: FirebaseMessaging,
        pairingId: String,
        refreshed: String?,
        previews: Boolean,
    ) {
        while (true) {
            try {
                val complete = session.withShareClient(pairingId) { client ->
                    val status = client.pushDeviceStatus()
                    if (!notifications.canPost()) {
                        if (status["device"] is JsonObject) {
                            client.unregisterPushDevice()
                        }
                        return@withShareClient true
                    }
                    if (status["push"] != JsonPrimitive("on")) return@withShareClient true
                    val answer = client.registerPushDevice(
                        refreshed ?: firebase.registrationToken(),
                        pairingId,
                        replyPreviews = previews.takeIf { status["replyPreviews"] == JsonPrimitive(true) },
                    )
                    answer["relay"] == JsonPrimitive("registered") || answer["relay"] == JsonPrimitive("off")
                }
                if (complete) return
            } catch (error: CancellationException) {
                throw error
            } catch (error: APIError.Status) {
                if (error.code in 400..499 && error.code != 429) return
            } catch (_: Exception) {
                // Retry while foregrounded. The live notification stream continues independently.
            }
            delay(30_000)
        }
    }
}

@Suppress("DEPRECATION") // The existing OpenMaus relay takes an FCM registration token.
private suspend fun FirebaseMessaging.registrationToken(): String = suspendCancellableCoroutine { continuation ->
    token.addOnCompleteListener { result ->
        if (result.isSuccessful) continuation.resume(result.result)
        else continuation.resumeWithException(result.exception ?: IllegalStateException("FCM token unavailable"))
    }
}
