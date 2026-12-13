package com.openmausbot.companion.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.PlanMark
import com.openmausbot.companion.core.PlanStep
import com.openmausbot.companion.core.TranscriptRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TurnPlanCardTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun activePlanShowsProgressAndKeepsItsStepsAccessible() {
        val row = Message("plan", Message.Role.BOT, Message.Kind.ACTIVITY, 1.0)
        val card = TranscriptRow.Plan(
            listOf(row),
            listOf(PlanStep("Read requirements", PlanMark.DONE), PlanStep("Run tests", PlanMark.DOING)),
            latestTurn = true,
        )
        compose.setContent { TurnPlanCard(card, active = true) }

        compose.onNodeWithText("1 of 2 steps done").assertIsDisplayed()
        compose.onNode(hasText("Run tests") and
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "In progress")).assertIsDisplayed()
        compose.onNodeWithText("Plan").performClick()
        compose.onNodeWithText("Run tests").assertDoesNotExist()
        compose.onNodeWithText("Plan").performClick()
        compose.onNodeWithText("Run tests").assertIsDisplayed()
    }
}
