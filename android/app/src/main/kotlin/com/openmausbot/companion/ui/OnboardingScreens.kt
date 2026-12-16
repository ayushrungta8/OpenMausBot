package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R

/**
 * The three first-run surfaces — the behavioural port of
 * `ios/App/OnboardingViews.swift`.
 *
 * What is ported is the **timing and the routing**: the app says what it is
 * before it asks for anything, offers a way to defer that leads somewhere
 * useful, and explains notifications only once a pairing has made approvals and
 * finished work real.
 */

/** The sentences these screens are made of, named so a test can look them up. */
object OnboardingCopy {
    const val WELCOME_TITLE = "Take your bots with you"
    const val WELCOME_SUBTITLE =
        "Open chats, approve actions, and send new work from your phone."
    const val WELCOME_CONNECT = "Connect my computer"
    const val NOT_NOW = "Not now"

    const val UNPAIRED_HOME_TITLE = "Connect when you're ready"
    const val UNPAIRED_HOME_BODY =
        "Pair this phone with OpenMausBot to see your chats and respond to your bots."
    const val UNPAIRED_HOME_HINT =
        "On your computer, open OpenMausBot → Settings → Phone."
    const val UNPAIRED_HOME_CONNECT = "Connect computer"

    const val NOTIFICATIONS_TITLE = "Stay in the loop"

    /** Explain delivery before Android asks for permission. */
    const val NOTIFICATIONS_BODY = SettingsPolicy.NOTIFICATIONS_FOOTER
    const val NOTIFICATIONS_APPROVALS = "Approvals that are waiting for you"
    const val NOTIFICATIONS_FINISHED = "Finished work and important updates"
    const val NOTIFICATIONS_ENABLE = "Enable notifications"
}

/**
 * First launch. Says what the app is, then offers exactly two answers — and the
 * second one is real: "Not now" leads to [UnpairedHomeScreen], not back here.
 *
 * Nothing on this screen asks the system for anything. That is the whole point
 * of it existing.
 */
@Composable
fun WelcomeScreen(onConnect: () -> Unit, onSkip: () -> Unit) {
    val palette = studioPalette()
    OnboardingLayout(
        actions = {
            SettingsStudioPrimaryButton(
                text = OnboardingCopy.WELCOME_CONNECT,
                onClick = onConnect,
                modifier = Modifier.fillMaxWidth(),
            )
            SettingsStudioQuietButton(
                text = OnboardingCopy.NOT_NOW,
                onClick = onSkip,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        OnboardingHero(icon = R.drawable.visual_settings_send, tone = StudioTone.VIOLET)
        Text(
            text = OnboardingCopy.WELCOME_TITLE,
            color = palette.ink,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = OnboardingCopy.WELCOME_SUBTITLE,
            color = palette.sub,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            OnboardingBenefit(
                icon = R.drawable.ic_studio_threads,
                tone = StudioTone.MINT,
                title = "Your chats, in your pocket",
                detail = "Pick up the same conversations from your computer.",
            )
            OnboardingBenefit(
                icon = R.drawable.visual_settings_circle_check,
                tone = StudioTone.BLUE,
                title = "Respond when a bot needs you",
                detail = "Review approvals without going back to your desk.",
            )
            OnboardingBenefit(
                icon = R.drawable.visual_settings_shield_check,
                tone = StudioTone.VIOLET,
                title = "Private by design",
                detail = "You choose which trusted computer this phone connects to.",
            )
        }
    }
}

/**
 * Where "Not now" leads. A home that is useful without a pairing: it says how to
 * get one, offers the way in, and — the part iOS puts in a toolbar and this puts
 * in a header — reaches Settings, so notifications can be recovered later
 * without first entering a pairing flow the person just declined.
 */
@Composable
fun UnpairedHomeScreen(onConnect: () -> Unit, onOpenSettings: () -> Unit) {
    val palette = studioPalette()
    SettingsStudioPage {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(start = SettingsStudioGutter, end = 10.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "OpenMausBot",
                color = palette.ink,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            SettingsStudioIconButton(
                icon = R.drawable.ic_home_settings,
                contentDescription = "Settings",
                onClick = onOpenSettings,
            )
        }
        OnboardingLayout(
            modifier = Modifier.weight(1f),
            actions = {
                SettingsStudioPrimaryButton(
                    text = OnboardingCopy.UNPAIRED_HOME_CONNECT,
                    onClick = onConnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            OnboardingHero(icon = R.drawable.visual_settings_phone, tone = StudioTone.BLUE)
            Text(
                text = OnboardingCopy.UNPAIRED_HOME_TITLE,
                color = palette.ink,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = OnboardingCopy.UNPAIRED_HOME_BODY,
                color = palette.sub,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                textAlign = TextAlign.Center,
            )
            SettingsStudioNotice(
                text = OnboardingCopy.UNPAIRED_HOME_HINT,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * The only screen in this app that asks for the notification permission, and it
 * is reached only after a first pairing has committed.
 *
 * Both buttons end the step: [onEnable] fires the system prompt through the one
 * object allowed to fire it, and "Not now" declines without one. Either way the
 * step is answered once — see the marker's lifecycle in
 * [com.openmausbot.companion.core.NotificationOnboardingPolicy].
 */
@Composable
fun NotificationOnboardingScreen(
    enabling: Boolean,
    onEnable: () -> Unit,
    onSkip: () -> Unit,
) {
    val palette = studioPalette()
    OnboardingLayout(
        actions = {
            SettingsStudioPrimaryButton(
                text = if (enabling) "Waiting for Android…" else OnboardingCopy.NOTIFICATIONS_ENABLE,
                onClick = onEnable,
                enabled = !enabling,
                loading = enabling,
                modifier = Modifier.fillMaxWidth(),
            )
            SettingsStudioQuietButton(
                text = OnboardingCopy.NOT_NOW,
                onClick = onSkip,
                enabled = !enabling,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        OnboardingHero(icon = R.drawable.ic_home_bell, tone = StudioTone.ORANGE)
        Text(
            text = OnboardingCopy.NOTIFICATIONS_TITLE,
            color = palette.ink,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = OnboardingCopy.NOTIFICATIONS_BODY,
            color = palette.sub,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            OnboardingBenefit(
                icon = R.drawable.visual_settings_circle_check,
                tone = StudioTone.MINT,
                title = OnboardingCopy.NOTIFICATIONS_APPROVALS,
                detail = null,
            )
            OnboardingBenefit(
                icon = R.drawable.visual_settings_send,
                tone = StudioTone.BLUE,
                title = OnboardingCopy.NOTIFICATIONS_FINISHED,
                detail = null,
            )
        }
    }
}

/** Scrolling body, actions pinned to the bottom — the same frame for all three. */
@Composable
private fun OnboardingLayout(
    actions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = studioPalette()
    Column(modifier = modifier.fillMaxSize().background(palette.canvas)) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SettingsStudioGutter, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = SettingsStudioGutter, end = SettingsStudioGutter, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            actions()
        }
    }
}

@Composable
private fun OnboardingHero(icon: Int, tone: StudioTone) {
    StudioIconTile(icon = icon, tone = tone, size = 46.dp, iconSize = 23.dp)
}

@Composable
private fun OnboardingBenefit(
    icon: Int,
    tone: StudioTone,
    title: String,
    detail: String?,
) {
    SettingsStudioRow(
        icon = icon,
        tone = tone,
        title = title,
        subtitle = detail,
        showChevron = false,
    )
}
