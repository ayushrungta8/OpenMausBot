package com.openmausbot.companion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.Message

/**
 * The fill and text for an outgoing bubble. With the preference on, the
 * bubble wears the speaker's own mascot color in both themes; off keeps the
 * neutral wash so the two settings are visibly different.
 */
internal object MessageBubbleStyle {
    fun outgoingAccent(chat: Chat, message: Message): String =
        (chat as? Chat.BotChat)?.bot?.color
            ?: message.from?.color?.takeIf { it.isNotBlank() }
            ?: chat.color

    fun outgoing(
        chat: Chat,
        message: Message,
        colorMyMessages: Boolean,
        dark: Boolean,
    ): BubbleColor.Outgoing =
        if (colorMyMessages) {
            BubbleColor.outgoing(outgoingAccent(chat, message), dark = dark)
        } else {
            if (dark) BubbleColor.Outgoing(StudioWashDark, Color(0xFFF6F5FA))
            else BubbleColor.Outgoing(StudioWashLight, Color(0xFF19191F))
        }

    fun outgoing(
        chat: Chat,
        message: Message,
        colorMyMessages: Boolean,
        palette: StudioPalette,
    ): BubbleColor.Outgoing =
        outgoing(chat, message, colorMyMessages, dark = palette.canvas.luminance() < 0.5f)
}
