package com.openmausbot.companion.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class OpenMausFirebaseService : FirebaseMessagingService() {
    @Deprecated("The OpenMaus relay currently uses FCM registration tokens")
    override fun onNewToken(token: String) {
        (application as PreviewPushApp).refreshedToken.value = token
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as PreviewPushApp
        val push = PhonePushMessage.decode(message.data, app.chatPreferences.pushReplyPreviews.value) ?: return
        runBlocking {
            withTimeoutOrNull(2_000) {
                app.session.awaitRestored()
                if (app.session.connection.value?.id == push.pairing &&
                    app.session.status.value != Session.Status.Live &&
                    app.session.status.value != Session.Status.Unauthorized
                ) {
                    app.notifications.deliver(push.frame, push.sequence)
                    if (push.frame.kind == "done") {
                        ReplySyncJob.schedule(app, push.pairing, push.frame.threadId)
                    }
                }
            }
        }
    }
}
