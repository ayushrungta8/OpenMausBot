package com.openmausbot.companion.ui

import com.openmausbot.companion.PhoneLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsLocationPolicyTest {
    @Test
    fun `off when disabled for this computer`() {
        val state = LocationChatsPolicy.state(
            connectionId = "c1",
            enabledFor = null,
            availability = PhoneLocation.Availability.Ready,
        )
        assertFalse(state.checked)
        assertFalse(state.blocked)
        assertEquals("Off", state.status)
    }

    @Test
    fun `waiting and ready are on for this computer only`() {
        val waiting = LocationChatsPolicy.state("c1", "c1", PhoneLocation.Availability.Waiting)
        assertTrue(waiting.checked)
        assertFalse(waiting.blocked)
        val ready = LocationChatsPolicy.state("c1", "c1", PhoneLocation.Availability.Ready)
        assertTrue(ready.checked)
        assertFalse(ready.blocked)
        assertFalse(LocationChatsPolicy.state("c1", "c2", PhoneLocation.Availability.Ready).checked)
    }

    @Test
    fun `an owner-pairing restriction points to pairing on a personal computer`() {
        val state = LocationChatsPolicy.state(
            "c1",
            "c1",
            PhoneLocation.Availability.Failed("Phone apps require an owner pairing on a personal server."),
        )
        assertFalse(state.checked)
        assertTrue(state.status.contains("pair this phone as the owner"))
    }

    @Test
    fun `a refusal is blocked and offers a pairing next step`() {
        val state = LocationChatsPolicy.state(
            "c1",
            "c1",
            PhoneLocation.Availability.Failed("This server refused this phone’s location access."),
        )
        assertFalse(state.checked, "a refused switch must not look active")
        assertTrue(state.blocked)
        assertTrue(state.status.startsWith("Blocked:"))
        assertTrue(state.status.contains("Pair this phone again"))
    }
}
