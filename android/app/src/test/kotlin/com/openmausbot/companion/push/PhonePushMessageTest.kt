package com.openmausbot.companion.push

import com.openmausbot.companion.notifications.NotificationMapping
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PhonePushMessageTest {
    private val data = mapOf(
        "title" to "Scout has a question",
        "tag" to "openmaus.th_second.184",
        "threadIdentifier" to "th_second",
        "body" to """{"v":1,"kind":"question","botId":"scout","botName":"Scout","threadId":"th_second","pairing":"fixture-pairing"}""",
    )

    @Test
    fun `relay payload shares the per-bot notification identity`() {
        val message = assertNotNull(PhonePushMessage.decode(data))
        assertEquals("fixture-pairing", message.pairing)
        assertEquals("scout", message.frame.botId)
        assertEquals("th_second", message.frame.threadId)
        assertEquals(184, message.sequence)
        assertEquals("", message.frame.body)
        assertEquals("openmaus:bot:scout", NotificationMapping.notificationTag(message.frame, message.sequence))
    }

    @Test
    fun `reply previews are extracted for replies questions and approvals when opted in`() {
        val preview = data + ("replyPreview" to "The reply.")
        for (kind in listOf("done", "question", "approval")) {
            val payload = preview + (
                "body" to preview.getValue("body").replace("\"kind\":\"question\"", "\"kind\":\"$kind\"")
            )
            assertEquals("", assertNotNull(PhonePushMessage.decode(payload)).frame.body)
            assertEquals("The reply.", assertNotNull(PhonePushMessage.decode(payload, true)).frame.body)
        }
    }

    @Test
    fun `reply previews are omitted for sign-in pushes`() {
        val preview = data + ("replyPreview" to "The reply.")
        val signIn = preview + (
            "body" to preview.getValue("body").replace("\"kind\":\"question\"", "\"kind\":\"sign-in\"")
        )
        assertEquals("", assertNotNull(PhonePushMessage.decode(signIn, true)).frame.body)
    }

    @Test
    fun `missing pairing or mismatched destination cannot post a notification`() {
        assertNull(PhonePushMessage.decode(data + ("threadIdentifier" to "th_first")))
        assertNull(PhonePushMessage.decode(data + ("body" to data.getValue("body").substringBefore(",\"pairing\"") + "}")))
    }
}
