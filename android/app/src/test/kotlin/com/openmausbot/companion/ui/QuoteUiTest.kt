package com.openmausbot.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.MessageQuote
import com.openmausbot.companion.core.QuoteKind
import com.openmausbot.companion.core.QuotePreviewState
import com.openmausbot.companion.core.QuoteReturnState
import com.openmausbot.companion.core.ResolvedQuote
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuoteUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val oct16 = LocalDateTime.of(2026, 10, 16, 12, 0)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()
        .toDouble()

    @Test
    fun unavailableChipOmitsSourceTextAndCannotBeOpened() {
        var opens = 0
        val quote = MessageQuote("source-thread", "source-1", QuoteKind.CHOICE)
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                QuoteChipContent(
                    quote = quote,
                    resolved = ResolvedQuote.Unavailable,
                    onOpen = { opens++ },
                )
            }
        }

        compose.onNodeWithText("Source unavailable")
            .assertIsDisplayed()
            .assertHasNoClickAction()
        compose.onNodeWithText("Quoted source text").assertDoesNotExist()
        assertEquals(0, opens)
    }

    @Test
    fun availableChipShowsAuthorDateAndExactTextAndOpensPreview() {
        var opens = 0
        val available = ResolvedQuote.Available(
            threadId = "source-thread",
            messageId = "source-1",
            kind = QuoteKind.CHOICE,
            role = Message.Role.USER,
            author = "",
            at = oct16,
            text = "Keep the exact sentence.",
        )
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                QuoteChipContent(
                    quote = MessageQuote("source-thread", "source-1", QuoteKind.CHOICE),
                    resolved = available,
                    onOpen = { opens++ },
                )
            }
        }

        compose.onNodeWithText("Confirmed choice · You · Oct 16").assertIsDisplayed()
        compose.onNodeWithText("Keep the exact sentence.").assertIsDisplayed()
        compose.onNode(hasClickAction()).assertIsDisplayed().assertHasClickAction().performClick()
        assertEquals(1, opens)
    }

    @Test
    fun previewHighlightsTheSourceAndBackToTodayClosesIt() {
        var closed = 0
        val available = ResolvedQuote.Available(
            threadId = "source-thread",
            messageId = "source-1",
            kind = QuoteKind.RECOMMENDATION,
            role = Message.Role.BOT,
            author = "Scout",
            at = oct16,
            text = "Check the failing test.",
        )
        val preview = QuotePreviewState(
            quote = MessageQuote("source-thread", "source-1", QuoteKind.RECOMMENDATION),
            resolved = available,
            messages = listOf(
                Message(
                    "source-1",
                    Message.Role.BOT,
                    Message.Kind.TEXT,
                    oct16,
                    text = "Check the failing test.",
                ),
            ),
            hasMore = false,
            returnState = QuoteReturnState(threadId = "task-1", anchorMessageId = "reply-1"),
        )
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                QuotePreview(
                    preview = preview,
                    contextLabel = "Scout · Build fix",
                    onLoadEarlier = {},
                    onClose = { closed++ },
                )
            }
        }

        compose.onNodeWithText("Scout · Build fix").assertIsDisplayed()
        compose.onNodeWithText("Recommendation · Quoted message").assertIsDisplayed()
        compose.onNodeWithText("Check the failing test.").assertIsDisplayed()
        compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Quoted source"),
        ).assertExists()
        compose.onNodeWithText("Back to today").performClick()
        assertEquals(1, closed)
    }
}
