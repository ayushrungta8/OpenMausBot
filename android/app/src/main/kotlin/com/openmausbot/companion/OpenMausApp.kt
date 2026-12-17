package com.openmausbot.companion

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.storage.ChatPreferences
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.openmausbot.companion.audio.VoicePreviewPlayer
import com.openmausbot.companion.audio.VoiceNotePlayer
import com.openmausbot.companion.avatar.AvatarImageStore
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.discovery.NsdDiscovery
import com.openmausbot.companion.lifecycle.AlwaysOnConnectionService
import com.openmausbot.companion.lifecycle.AlwaysOnConnectionState
import com.openmausbot.companion.lifecycle.ServiceProcessAnchor
import com.openmausbot.companion.lifecycle.SessionLingerController
import com.openmausbot.companion.lifecycle.installSessionLinger
import com.openmausbot.companion.notifications.LocalNotificationPoster
import com.openmausbot.companion.permissions.CompanionPermissions
import com.openmausbot.companion.sharing.ShareInbox
import com.openmausbot.companion.storage.AlwaysOnPreferences
import com.openmausbot.companion.storage.DataStoreConnectionStore
import com.openmausbot.companion.storage.OnboardingPreferences
import com.openmausbot.companion.storage.KeystoreTokenStore
import com.openmausbot.companion.storage.EncryptedSnapshotStore
import com.openmausbot.companion.ui.FilePreviews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Application entry: owns the long-lived [Session] and wires
 * [ProcessLifecycleOwner] the way iOS `scenePhase` drives connect and linger.
 */
open class OpenMausApp : Application() {
    private val appJob = SupervisorJob()
    val appScope = CoroutineScope(appJob + Dispatchers.Main.immediate)

    lateinit var session: Session
        private set
    lateinit var phoneLocation: PhoneLocation
        private set
    lateinit var notifications: LocalNotificationPoster
        private set
    lateinit var discovery: NsdDiscovery
        private set
    lateinit var permissions: CompanionPermissions
        private set

    /**
     * One instance for the whole process: [Session] writes the first-pair
     * education marker into it as part of committing a pairing, and the root
     * router reads it to decide whether that step is due.
     */
    lateinit var onboarding: OnboardingPreferences
        private set
    lateinit var avatars: AvatarImageStore
        private set
    lateinit var voicePreview: VoicePreviewPlayer
        private set
    lateinit var voiceNotes: VoiceNotePlayer
        private set
    lateinit var linger: SessionLingerController
        private set
    lateinit var shareInbox: ShareInbox
        private set
    val chatPreferences by lazy { ChatPreferences(this) }
    internal val refreshedToken = MutableStateFlow<String?>(null)
    private val pushPermission = MutableStateFlow(false)
    private val _registeredPushPairing = MutableStateFlow<String?>(null)
    internal val registeredPushPairing = _registeredPushPairing.asStateFlow()

    internal fun refreshPushPermission() {
        pushPermission.value = notifications.canPost()
    }
    lateinit var alwaysOn: AlwaysOnPreferences
        private set

    override fun onCreate() {
        super.onCreate()
        shareInbox = ShareInbox()
        ShareInbox.cleanStale(cacheDir)
        // Launch stays non-blocking. The preview store awaits the shared
        // completion barrier on its own IO coroutine before writing anything.
        FilePreviews.startStaleCleanup(this, appScope)
        notifications = LocalNotificationPoster(this)
        discovery = NsdDiscovery(this)
        permissions = CompanionPermissions(this)
        onboarding = OnboardingPreferences(this)
        session = Session(
            scope = appScope,
            connectionStore = DataStoreConnectionStore(this),
            tokenStore = KeystoreTokenStore(this),
            snapshotStore = EncryptedSnapshotStore(this),
            onboardingStore = onboarding,
            deviceNameProvider = {
                // User-visible device name; Settings.Global.DEVICE_NAME on API 25+.
                android.provider.Settings.Global.getString(contentResolver, "device_name")
                    ?.takeIf { it.isNotBlank() }
                    ?: android.os.Build.MODEL
            },
            notificationSink = notifications,
            homeWidgetsFn = { client -> client.homeWidgets() },
            suggestedSettingFn = { client -> client.suggestedReplySetting() },
            suggestedReplyFn = { client, botId, threadId, after, count -> client.suggestedReplies(botId, threadId, after, count) },
        )
        phoneLocation = PhoneLocation(this, session, appScope)
        avatars = AvatarImageStore(fetch = session::avatarData)
        voicePreview = VoicePreviewPlayer(this)
        voiceNotes = VoiceNotePlayer(this)

        // iOS resets the avatar cache inside signOut. Observe Unpaired here so
        // the platform cache cannot outlive the pairing that minted its URLs.
        appScope.launch {
            session.status
                .map { it is Session.Status.Unpaired }
                .distinctUntilChanged()
                .collect { unpaired ->
                    if (unpaired) avatars.clearBlocking()
                }
        }

        // Foreground reconnects; background lingers. Cutting the stream at
        // onStop would drop a turn that completes seconds after Home — the
        // notification is produced by this stream and nothing else.
        // `session.linger()` on iOS (`ios/App/CompanionApp.swift:26`).
        linger = installSessionLinger(
            lifecycle = ProcessLifecycleOwner.get().lifecycle,
            session = session,
            scope = appScope,
            anchor = ServiceProcessAnchor(this),
            alwaysOn = { AlwaysOnConnectionState.active },
        )

        alwaysOn = AlwaysOnPreferences(this)
        appScope.launch { NeedsYouWidgetProvider.observe(this@OpenMausApp, session) }
        appScope.launch { PinnedWidgetProvider.observe(this@OpenMausApp, session) }
        // Covers the case where the process was relaunched (not booted) while
        // the setting was on — e.g. the OS killed the whole app under memory
        // pressure and the user (or a notification tap) reopened it. A device
        // reboot is covered separately by AlwaysOnBootReceiver, which can run
        // before anything ever constructs this Application's Activity.
        if (alwaysOn.enabled.value) {
            AlwaysOnConnectionService.start(this)
        }
        startPushRegistration()
    }

    private data class PushRegistration(
        val pairingId: String?,
        val token: String?,
        val previews: Boolean,
        val allowed: Boolean,
    )

    private fun startPushRegistration() {
        if (FirebaseApp.getApps(this).isEmpty()) return
        val firebase = FirebaseMessaging.getInstance()
        refreshPushPermission()
        appScope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    session.connection, session.status, refreshedToken, chatPreferences.pushReplyPreviews, pushPermission,
                ) { connection, status, token, previews, allowed ->
                    PushRegistration(connection?.id?.takeIf { status == Session.Status.Live }, token, previews, allowed)
                }.collectLatest { (pairingId, token, previews, allowed) ->
                    if (pairingId != null) syncPushRegistration(firebase, pairingId, token, previews, allowed)
                }
            }
        }
    }

    private suspend fun syncPushRegistration(
        firebase: FirebaseMessaging,
        pairingId: String,
        refreshed: String?,
        previews: Boolean,
        allowed: Boolean,
    ) {
        while (true) {
            try {
                val complete = session.withShareClient(pairingId) { client ->
                    val status = client.pushDeviceStatus()
                    if (!allowed) {
                        _registeredPushPairing.value = null
                        if (status["device"] is JsonObject) {
                            client.unregisterPushDevice()
                        }
                        return@withShareClient true
                    }
                    if (status["push"] != JsonPrimitive("on")) {
                        _registeredPushPairing.value = null
                        return@withShareClient true
                    }
                    val answer = client.registerPushDevice(
                        refreshed ?: firebase.registrationToken(),
                        pairingId,
                        replyPreviews = previews.takeIf { status["replyPreviews"] == JsonPrimitive(true) },
                    )
                    val registered = answer["relay"] == JsonPrimitive("registered")
                    _registeredPushPairing.value = pairingId.takeIf { registered }
                    registered || answer["relay"] == JsonPrimitive("off")
                }
                if (complete) return
            } catch (error: CancellationException) {
                throw error
            } catch (error: APIError.Status) {
                if (error.code in 400..499 && error.code != 429) {
                    _registeredPushPairing.value = null
                    return
                }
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
