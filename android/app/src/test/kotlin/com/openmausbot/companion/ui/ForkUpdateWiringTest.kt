package com.openmausbot.companion.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForkUpdateWiringTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aPreviouslyNotifiedReleaseStillOpensItsApkFromTheSettingsCheck() {
        val scene = WiringScene()
        val calls = AtomicInteger()
        val version = "0.1.198-fork.10"
        val installer = "https://github.com/ayushrungta8/OpenMausBot/releases/download/ayush-v$version/OpenMausBot-android.apk"
        val staged = Uri.parse("content://com.openmausbot.companion.ayush.updates/updates/OpenMausBot.apk")
        val preferences = compose.activity.getSharedPreferences("fork_updates", Context.MODE_PRIVATE)
        preferences.edit().putString("last_notified_release", version).commit()
        compose.setContent {
            val scope = rememberCoroutineScope()
            val updates = remember {
                ForkUpdates(compose.activity, scope, installed = 1_119_802L, download = {
                    assertEquals(ForkUpdate(version, installer), it)
                    staged
                }, canInstall = { true }) {
                    calls.incrementAndGet()
                    ForkUpdate(version, installer)
                }
            }
            CompositionLocalProvider(LocalCompanion provides scene.environment, LocalForkUpdates provides updates) {
                CompanionTheme(darkTheme = false) {
                    Box(Modifier.fillMaxSize()) {
                        SettingsScreen(onBack = {})
                        ForkUpdateNotice(updates, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
        compose.waitUntil(5_000) { calls.get() == 1 }
        assertEquals(0, compose.onAllNodesWithText("Update").fetchSemanticsNodes().size)

        compose.onNodeWithText("Check for Updates").performScrollTo().performClick()
        compose.waitUntil(5_000) { calls.get() == 2 }
        compose.onNodeWithText("Update").performClick()

        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(staged, intent.data)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
