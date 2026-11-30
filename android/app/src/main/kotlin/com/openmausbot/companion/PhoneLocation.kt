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
import com.openmausbot.companion.core.Connection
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

class PhoneLocation(
    private val context: Context,
    private val session: Session,
    private val scope: CoroutineScope,
) {
    private val preferences = context.getSharedPreferences("phone-location", Context.MODE_PRIVATE)
    private val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "preview"
    private val installId = preferences.getString("installId", null) ?: UUID.randomUUID().toString().also {
        preferences.edit().putString("installId", it).apply()
    }
    private val _enabledFor = MutableStateFlow(preferences.getString("enabledFor", null))
    val enabledFor = _enabledFor.asStateFlow()

    init {
        scope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(enabledFor, session.connection, session.status) { id, connection, status ->
                    connection?.takeIf { id == it.id && status == Session.Status.Live }
                }.collectLatest { connection ->
                    if (connection != null) serve(connection)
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
            // Local sharing stops even if the paired server is unreachable.
            if (_enabledFor.value == null && session.connection.value?.id == connectionId) {
                try {
                    session.withShareClient(connectionId) { it.unregisterPhoneApps() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The server expires requests when the phone stops polling.
                }
            }
        }
    }

    fun hasPermission(): Boolean = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private suspend fun serve(connection: Connection) {
        val id = connection.id
        while (_enabledFor.value == id) {
            if (!hasPermission()) {
                disable(id)
                return
            }
            try {
                session.withShareClient(id) { client ->
                    client.registerPhoneApps(buildJsonObject {
                        put("installId", installId)
                        put("name", android.os.Build.MODEL.take(100))
                        put("platform", "android")
                        put("appVersion", appVersion)
                        put("timeZone", TimeZone.getDefault().id)
                        put("capabilities", buildJsonObject { put("location", "when_in_use") })
                    })
                    while (_enabledFor.value == id && hasPermission()) {
                        val job = client.nextPhoneJob() ?: continue
                        if (_enabledFor.value != id || !hasPermission() || !client.leasePhoneJob(job.id)) continue
                        val outcome = answer(job)
                        if (_enabledFor.value == id && hasPermission() && session.connection.value?.id == id) {
                            client.finishPhoneJob(job.id, outcome)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                delay(5_000)
            }
        }
    }

    private suspend fun answer(job: PhoneJob): JsonObject {
        if (job.tool != "PHONE_GET_LOCATION") {
            return unavailable("This Android preview only answers current-location requests.", "unsupported")
        }
        val manager = context.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            return unavailable("Android Location is turned off on the phone.", "location_disabled")
        }
        val precise = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val budget = (job.expiresAt - System.currentTimeMillis() - 1_000).coerceIn(0, 10_000)
        val location = withTimeoutOrNull(budget) { findPhoneLocation(manager, precise) }
            ?: return unavailable("Android did not provide a recent location.", "location_unavailable")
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

internal suspend fun findPhoneLocation(manager: LocationManager, precise: Boolean): Location? {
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
        .mapNotNull { provider -> locationProviderCall { manager.getLastKnownLocation(provider) } }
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
            locationProviderCall {
                manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
            } != null
        }
        continuation.invokeOnCancellation { manager.removeUpdates(listener) }
        if (registered == 0) continuation.resume(null)
    }
}

private fun Location.isRecent(): Boolean =
    SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos in 0..MAX_FIX_AGE_NANOS

private inline fun <T> locationProviderCall(call: () -> T): T? = try {
    call()
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
