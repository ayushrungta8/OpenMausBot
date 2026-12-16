package com.openmausbot.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TranscriptOpeningTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `first layout ends at the latest marker for loaded chats and late history`() {
        val chat = mutableStateOf("cached" to 40)
        val followEnd = mutableStateOf(true)
        val firstLayouts = mutableMapOf<Pair<String, Int>, Int?>()
        lateinit var state: LazyListState
        compose.setContent {
            val current = chat.value
            val list = rememberTranscriptListState(current.first, current.second, followEnd.value)
            state = list
            LazyColumn(
                state = list,
                modifier = Modifier.height(240.dp).onGloballyPositioned {
                    firstLayouts.putIfAbsent(current, list.layoutInfo.visibleItemsInfo.lastOrNull()?.index)
                },
            ) {
                items(current.second) { Spacer(Modifier.height(320.dp)) }
                item(key = "latest-anchor") { Spacer(Modifier.height(1.dp)) }
            }
        }
        compose.runOnIdle {
            assertEquals(40, firstLayouts[chat.value])
            chat.value = "cached" to 44
        }
        compose.runOnIdle {
            assertEquals(44, firstLayouts[chat.value])
            chat.value = "next" to 70
        }
        compose.runOnIdle {
            assertEquals(70, firstLayouts[chat.value])
            chat.value = "loading" to 0
        }
        compose.runOnIdle {
            assertEquals(0, firstLayouts[chat.value])
            chat.value = "loading" to 24
        }
        val loaded = compose.runOnIdle {
            assertEquals(24, firstLayouts[chat.value])
            followEnd.value = false
            state.requestScrollToItem(4)
            state
        }
        compose.runOnIdle { chat.value = "loading" to 25 }
        compose.runOnIdle {
            assertSame(loaded, state)
            assertEquals(4, state.firstVisibleItemIndex)
        }
    }
}
