package com.openmausbot.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.PhoneJob
import com.openmausbot.companion.core.Session
import java.time.Instant
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

private const val GET_LOCATION = "PHONE_GET_LOCATION"

class PhoneLocation(
    private val context: Context,
    private val session: Session,
    private val scope: CoroutineScope,
    private val lifecycle: Lifecycle = ProcessLifecycleOwner.get().lifecycle,
) {
    private val preferences = context.getSharedPreferences("phone-location", Context.MODE_PRIVATE)
    private val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "preview"
    private val installId = preferences.getString("installId", null) ?: UUID.randomUUID().toString().also {
        preferences.edit().putString("installId", it).apply()
    }
    private val _enabledFor = MutableStateFlow(preferences.getString("enabledFor", null))
    val enabledFor = _enabledFor.asStateFlow()

    private class ActiveChat(val connectionId: String, val threadId: String)
    private val activeChat = MutableStateFlow<ActiveChat?>(null)
    @Volatile private var registeredPhoneKey: String? = null

    /** The chat currently visible on this phone. Pass null when the person leaves that chat. */
    fun setActiveChat(threadId: String?) {
        val connectionId = session.connection.value?.id
        activeChat.value = if (connectionId != null && !threadId.isNullOrBlank()) {
            ActiveChat(connectionId, threadId)
        } else {
            null
        }
    }

    sealed interface Availability {
        data object Waiting : Availability
        data object Ready : Availability
        data class Failed(val message: String) : Availability
    }

    private val registrationLock = Mutex()
    private val _availability = MutableStateFlow<Availability>(Availability.Waiting)
    val availability = _availability.asStateFlow()

    init {
        scope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(enabledFor, session.connection, session.status) { id, connection, status ->
                    id?.takeIf { it == connection?.id && status != Session.Status.Unpaired && status != Session.Status.Unauthorized }
                }.distinctUntilChanged().collectLatest { id ->
                    if (id != null) {
                        try {
                            serve(id)
                        } finally {
                            registeredPhoneKey = null
                            _availability.value = Availability.Waiting
                        }
                    }
                }
            }
        }
    }

    fun enable(connectionId: String) {
        if (session.connection.value?.id != connectionId || !hasPermission()) return
        _enabledFor.value?.takeIf { it != connectionId }?.let(::disable)
        preferences.edit().putString("enabledFor", connectionId).apply()
        _enabledFor.value = connectionId
    }

    fun disable(connectionId: String) {
        if (_enabledFor.value != connectionId) return
        preferences.edit().remove("enabledFor").apply()
        _enabledFor.value = null
        scope.launch {
            registrationLock.withLock {
                if (_enabledFor.value == connectionId || session.connection.value?.id != connectionId) return@withLock
                try {
                    session.withShareClient(connectionId) { it.unregisterPhoneApps() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Local access is already revoked even if the server cannot be reached.
                }
            }
        }
    }

    fun hasPermission(): Boolean = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private class LocationRegistrationRefused(val reason: String) : Exception(reason)

    private fun canServe(id: String): Boolean =
        _enabledFor.value == id && session.connection.value?.id == id && hasPermission()

    private fun boundToThisPhone(job: PhoneJob): Boolean {
        val binding = job.locationChat ?: return false
        val registered = registeredPhoneKey ?: return false
        return binding.phoneKey == registered &&
            binding.threadId.isNotBlank() && binding.messageId.isNotBlank() && binding.sendId.isNotBlank()
    }

    private fun activeChatFor(id: String, threadId: String): ActiveChat? =
        activeChat.value?.takeIf { chat ->
            canServe(id) &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                chat.connectionId == id && chat.threadId == threadId
        }

    private suspend fun serve(id: String) {
        while (_enabledFor.value == id) {
            if (!hasPermission()) {
                disable(id)
                return
            }
            try {
                session.withShareClient(id) { client ->
                    registrationLock.withLock {
                        if (_enabledFor.value != id || !hasPermission()) return@withShareClient
                        val registration = client.registerPhoneApps(buildJsonObject {
                            put("installId", installId)
                            put("name", android.os.Build.MODEL.take(100))
                            put("platform", "android")
                            put("appVersion", appVersion)
                            put("timeZone", TimeZone.getDefault().id)
                            put("capabilities", buildJsonObject { put("location", "when_in_use") })
                            put("supportedTools", buildJsonArray { add(JsonPrimitive(GET_LOCATION)) })
                            put("locationChats", true)
                        })
                        if (!registration.locationChats || registration.phoneKey.isBlank()) {
                            registeredPhoneKey = null
                            throw LocationRegistrationRefused(
                                "This computer does not support location in chats yet. Update OpenMausBot on the computer, then turn location on again.",
                            )
                        }
                        registeredPhoneKey = registration.phoneKey
                        _availability.value = Availability.Ready
                    }
                    while (canServe(id)) {
                        val job = client.nextPhoneJob() ?: continue
                        val receivedAt = SystemClock.elapsedRealtime()
                        if (!canServe(id) || !client.leasePhoneJob(job.id)) continue
                        val outcome = answer(job, receivedAt, id)
                        if (canServe(id)) {
                            client.finishPhoneJob(job.id, outcome)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LocationRegistrationRefused) {
                _availability.value = Availability.Failed(error.reason)
                delay(5_000)
            } catch (error: Exception) {
                val message = when ((error as? APIError.Status)?.code) {
                    403 -> error.message ?: "This server refused this phone’s location access."
                    404 -> "This server could not find the phone location service."
                    else -> "Location sharing lost its connection. Reconnecting…"
                }
                _availability.value = Availability.Failed(message)
                delay(5_000)
            }
        }
    }

    private suspend fun answer(job: PhoneJob, receivedAt: Long, id: String): JsonObject {
        if (job.tool != GET_LOCATION) {
            return unavailable("This Android preview only answers current-location requests.", "unsupported")
        }
        if (!boundToThisPhone(job)) {
            return unavailable("This location request is not linked to the active chat on this phone. Ask again from that chat.", "denied")
        }
        val threadId = requireNotNull(job.locationChat).threadId
        val chat = activeChatFor(id, threadId)
            ?: return unavailable("Open the chat that asked for this location on the phone, then try again.", "foreground_required")
        val manager = context.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            return unavailable("Turn on Location in Android Settings, then try again.", "location_disabled")
        }
        val precise = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val remaining = job.remainingMs?.minus(SystemClock.elapsedRealtime() - receivedAt)
            ?: (job.expiresAt - System.currentTimeMillis())
        val budget = (remaining - 1_000).coerceIn(0, 20_000)
        val location = withTimeoutOrNull(budget) { findPhoneLocation(manager, precise, context) }
            ?: return unavailable("Android did not provide a recent location. Keep MausBot open and try again where the phone can get a location fix.", "location_unavailable")
        if (!boundToThisPhone(job) || activeChatFor(id, threadId) !== chat) {
            return unavailable("The active chat changed before the phone could share its location. Ask again from that chat.", "foreground_required")
        }
        return buildJsonObject {
            put("ok", true)
            put("result", buildJsonObject {
                put("latitude", location.latitude)
                put("longitude", location.longitude)
                if (location.hasAccuracy()) put("accuracyMeters", location.accuracy)
                put("timestamp", Instant.ofEpochMilli(location.time).toString())
            })
        }
    }

    private fun unavailable(message: String, code: String) = buildJsonObject {
        put("ok", false)
        put("error", message)
        put("code", code)
    }
}

private const val MAX_FIX_AGE_NANOS = 30_000_000_000L

internal suspend fun findPhoneLocation(
    manager: LocationManager,
    precise: Boolean,
    context: Context? = null,
): Location? {
    if (context != null &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
    ) return null
    val enabled = manager.getProviders(true).toSet()
    val activeProviders = buildList {
        add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (precise) add(LocationManager.GPS_PROVIDER)
    }.filter { it in enabled }

    // Android applies this app's granted precision to cache reads and updates.
    // The passive provider also holds fixes triggered by other apps.
    val recent = (activeProviders + LocationManager.PASSIVE_PROVIDER)
        .asSequence()
        .filter { it in enabled }
        .mapNotNull { provider ->
            try {
                manager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        .filter { it.isRecent() }
        .maxByOrNull(Location::getElapsedRealtimeNanos)
    if (recent != null) return recent
    if (activeProviders.isEmpty()) return null

    return suspendCancellableCoroutine { continuation ->
        val listener = object : LocationListener {
            override fun onLocationChanged(fix: Location) {
                if (!fix.isRecent() || !continuation.isActive) return
                manager.removeUpdates(this)
                continuation.resume(fix)
            }

            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Only called on Android 9 and earlier")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        }

        // Register each provider independently so an unavailable provider cannot
        // cancel a working one. Run them in parallel and use the first suitable fix.
        val registered = activeProviders.count { provider ->
            try {
                manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }
        continuation.invokeOnCancellation { manager.removeUpdates(listener) }
        if (registered == 0) continuation.resume(null)
    }
}

private fun Location.isRecent(): Boolean =
    SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos in 0..MAX_FIX_AGE_NANOS
