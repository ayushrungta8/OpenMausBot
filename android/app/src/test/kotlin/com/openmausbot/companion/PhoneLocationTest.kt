package com.openmausbot.companion

import android.Manifest
import androidx.lifecycle.Lifecycle
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.TokenStore
import com.openmausbot.companion.lifecycle.FakeStream
import com.openmausbot.companion.lifecycle.RecordingSink
import com.openmausbot.companion.lifecycle.TestOwner
import com.openmausbot.companion.lifecycle.session
import com.openmausbot.companion.lifecycle.store
import com.openmausbot.companion.lifecycle.tokens
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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

    @Test
    fun `a foreground phone answers while the chat stream is connecting and the clocks disagree`() = runTest {
        MockWebServer().use { server ->
            server.start()
            val connection = requireNotNull(Connection.parse(server.url("/").toString()))
            val session = session(
                FakeStream(), RecordingSink(), store(connection), tokens(TokenStore.ReadResult.Found("fixture-token")),
            )
            session.awaitRestored()
            assertEquals(Session.Status.Connecting, session.status.value)

            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
            ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
            location.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
            location.setLastKnownLocation(LocationManager.NETWORK_PROVIDER, fix(LocationManager.NETWORK_PROVIDER, 0))
            fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            server.enqueue(json("""{"phone":{"key":"session:fixture"},"locationChats":true}"""))
            server.enqueue(json("""{"job":{"id":"fixture-job","tool":"PHONE_GET_LOCATION","expiresAt":1,"remainingMs":20000,"locationChat":{"phoneKey":"session:fixture","threadId":"thread-1","messageId":"message-1","sendId":"send-1"}}}"""))
            server.enqueue(json("""{"active":true}"""))
            server.enqueue(json("{}"))

            val owner = TestOwner()
            val sharing = PhoneLocation(app, session, backgroundScope, owner.lifecycle)
            sharing.setActiveChat("thread-1")
            owner.registry.currentState = Lifecycle.State.STARTED
            sharing.enable(connection.id)
            try {
                val paths = List(4) {
                    withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
                }
                assertEquals(
                    listOf("/api/phones/self", "/api/phones/self/jobs", "/api/phones/self/jobs/fixture-job/lease", "/api/phones/self/jobs/fixture-job/result"),
                    paths.map { it?.path },
                )
                val result = requireNotNull(paths.last()).body.readUtf8()
                assertTrue(result.contains(""""ok":true"""), result)
                assertTrue(result.contains(""""latitude":10.0"""), result)
                assertEquals(Session.Status.Connecting, session.status.value)
            } finally {
                owner.registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test
    fun `location jobs without a matching active chat binding fail closed`() = runTest {
        MockWebServer().use { server ->
            server.start()
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
            location.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
            location.setLastKnownLocation(LocationManager.NETWORK_PROVIDER, fix(LocationManager.NETWORK_PROVIDER, 0))
            fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            server.enqueue(json("""{"phone":{"key":"session:fixture"},"locationChats":true}"""))
            server.enqueue(json("""{"job":{"id":"no-binding","tool":"PHONE_GET_LOCATION","expiresAt":1,"remainingMs":20000}}"""))
            server.enqueue(json("""{"active":true}"""))
            server.enqueue(json("{}"))
            val connection = requireNotNull(Connection.parse(server.url("/").toString()))
            val session = session(
                FakeStream(), RecordingSink(), store(connection), tokens(TokenStore.ReadResult.Found("fixture-token")),
            )
            session.awaitRestored()
            val owner = TestOwner()
            val sharing = PhoneLocation(app, session, backgroundScope, owner.lifecycle)
            sharing.setActiveChat("thread-1")
            owner.registry.currentState = Lifecycle.State.STARTED
            sharing.enable(connection.id)
            try {
                val paths = List(4) { withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) } }
                val result = requireNotNull(paths.last()).body.readUtf8()
                assertTrue(result.contains(""""ok":false"""), result)
                assertTrue(result.contains(""""code":"denied""""), result)
                assertFalse(result.contains("latitude"), result)
            } finally {
                owner.registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test
    fun `a bound location job is refused outside its active chat and for another phone`() = runTest {
        val bound = """{"phoneKey":"session:fixture","threadId":"thread-1","messageId":"message-1","sendId":"send-1"}"""
        val otherPhone = """{"phoneKey":"session:other","threadId":"thread-1","messageId":"message-1","sendId":"send-1"}"""
        for ((binding, activeChat, code) in listOf(
            Triple(bound, null, "foreground_required"),
            Triple(bound, "thread-2", "foreground_required"),
            Triple(otherPhone, "thread-1", "denied"),
        )) {
            MockWebServer().use { server ->
                server.start()
                val app = RuntimeEnvironment.getApplication()
                shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
                location.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
                location.setLastKnownLocation(LocationManager.NETWORK_PROVIDER, fix(LocationManager.NETWORK_PROVIDER, 0))
                fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
                server.enqueue(json("""{"phone":{"key":"session:fixture"},"locationChats":true}"""))
                server.enqueue(json("""{"job":{"id":"bound","tool":"PHONE_GET_LOCATION","expiresAt":1,"remainingMs":20000,"locationChat":$binding}}"""))
                server.enqueue(json("""{"active":true}"""))
                server.enqueue(json("{}"))
                val connection = requireNotNull(Connection.parse(server.url("/").toString()))
                val session = session(
                    FakeStream(), RecordingSink(), store(connection), tokens(TokenStore.ReadResult.Found("fixture-token")),
                )
                session.awaitRestored()
                val owner = TestOwner()
                val sharing = PhoneLocation(app, session, backgroundScope, owner.lifecycle)
                if (activeChat != null) sharing.setActiveChat(activeChat)
                owner.registry.currentState = Lifecycle.State.STARTED
                sharing.enable(connection.id)
                try {
                    val paths = List(4) { withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) } }
                    val result = requireNotNull(paths.last()).body.readUtf8()
                    assertTrue(result.contains(""""ok":false"""), result)
                    assertTrue(result.contains(""""code":"$code""""), result)
                    assertFalse(result.contains("latitude"), result)
                } finally {
                    owner.registry.currentState = Lifecycle.State.DESTROYED
                }
            }
        }
    }

    @Test
    fun `a server without chat-bound location registration is not reported ready`() = runTest {
        MockWebServer().use { server ->
            server.start()
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
            fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            server.enqueue(json("""{"phone":{"key":"session:fixture"}}"""))
            val connection = requireNotNull(Connection.parse(server.url("/").toString()))
            val session = session(
                FakeStream(), RecordingSink(), store(connection), tokens(TokenStore.ReadResult.Found("fixture-token")),
            )
            session.awaitRestored()
            val owner = TestOwner()
            val sharing = PhoneLocation(app, session, backgroundScope, owner.lifecycle)
            owner.registry.currentState = Lifecycle.State.STARTED
            sharing.enable(connection.id)
            try {
                val availability = sharing.availability.first { it is PhoneLocation.Availability.Failed }
                assertTrue((availability as PhoneLocation.Availability.Failed).message.contains("does not support"), availability.message)
            } finally {
                owner.registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    private fun fix(provider: String, ageSeconds: Long): Location = Location(provider).apply {
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageSeconds * 1_000_000_000
        time = System.currentTimeMillis() - ageSeconds * 1_000
        latitude = 10.0
        longitude = 20.0
        accuracy = 500f
    }
}
