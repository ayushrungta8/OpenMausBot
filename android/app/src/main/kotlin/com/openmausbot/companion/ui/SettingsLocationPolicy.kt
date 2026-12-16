package com.openmausbot.companion.ui

import com.openmausbot.companion.PhoneLocation

internal data class LocationChatsState(
    val checked: Boolean,
    val status: String,
    val blocked: Boolean,
)

internal object LocationChatsPolicy {
    const val TITLE = "Location in chats"
    const val OFF = "Off"
    const val CONNECTING = "Checking access with this computer…"
    const val READY = "On"
    const val FOOTNOTE =
        "A bot can use your location only when you message it from this phone and keep that chat open. " +
            "A recent Android reading may be reused for up to 30 seconds."

    fun state(
        connectionId: String,
        enabledFor: String?,
        availability: PhoneLocation.Availability,
    ): LocationChatsState {
        if (enabledFor != connectionId) {
            return LocationChatsState(checked = false, status = OFF, blocked = false)
        }
        return when (availability) {
            PhoneLocation.Availability.Waiting ->
                LocationChatsState(checked = true, status = CONNECTING, blocked = false)
            PhoneLocation.Availability.Ready ->
                LocationChatsState(checked = true, status = READY, blocked = false)
            is PhoneLocation.Availability.Failed -> LocationChatsState(
                checked = false,
                status = blockedText(availability.message),
                blocked = true,
            )
        }
    }

    private fun blockedText(message: String): String {
        val lower = message.lowercase()
        val nextStep = when {
            "owner pairing" in lower ->
                "On your personal computer, open OpenMausBot → Settings → Phone and pair this phone as the owner."
            "does not support" in lower -> return "Blocked: $message"
            "refused" in lower ->
                "Pair this phone again using OpenMausBot → Settings → Phone on the computer."
            "could not find" in lower ->
                "Update OpenMausBot on the computer to a version that supports phone location."
            "lost its connection" in lower ->
                "Keep MausBot open while it reconnects, or turn location on again."
            else ->
                "Check the connection to this computer and turn location on again."
        }
        return "Blocked: $message $nextStep"
    }
}
