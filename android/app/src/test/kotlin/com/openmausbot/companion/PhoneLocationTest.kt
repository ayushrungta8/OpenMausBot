package com.openmausbot.companion

import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneLocationTest {
    private val manager = RuntimeEnvironment.getApplication().getSystemService(LocationManager::class.java)
    private val location = shadowOf(manager)

    @Test
    fun `approximate request returns the newest recent fix without starting updates`() = runTest {
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        location.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        location.setProviderEnabled(LocationManager.PASSIVE_PROVIDER, true)
        location.setLastKnownLocation(LocationManager.NETWORK_PROVIDER, fix(LocationManager.NETWORK_PROVIDER, 10))
        val recent = fix(LocationManager.PASSIVE_PROVIDER, 5)
        location.setLastKnownLocation(LocationManager.PASSIVE_PROVIDER, recent)

        val result = findPhoneLocation(manager, precise = false)

        assertEquals(recent.elapsedRealtimeNanos, result?.elapsedRealtimeNanos)
        assertEquals(recent.time, result?.time)
        assertTrue(location.locationUpdateListeners.isEmpty())
    }

    @Test
    fun `stale cache starts fused updates and the first usable fix stops them`() = runTest {
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        location.setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
        location.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        location.setLastKnownLocation(LocationManager.FUSED_PROVIDER, fix(LocationManager.FUSED_PROVIDER, 31))

        val result = async(start = CoroutineStart.UNDISPATCHED) {
            findPhoneLocation(manager, precise = false)
        }

        assertFalse(result.isCompleted)
        assertTrue(location.getLocationUpdateListeners(LocationManager.FUSED_PROVIDER).isNotEmpty())
        assertTrue(location.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).isEmpty())

        val fresh = fix(LocationManager.FUSED_PROVIDER, 0)
        location.simulateLocation(fresh)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(fresh.elapsedRealtimeNanos, result.await()?.elapsedRealtimeNanos)
        assertTrue(location.locationUpdateListeners.isEmpty())
    }

    private fun fix(provider: String, ageSeconds: Long): Location = Location(provider).apply {
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageSeconds * 1_000_000_000
        time = System.currentTimeMillis() - ageSeconds * 1_000
        latitude = 10.0
        longitude = 20.0
        accuracy = 500f
    }
}
