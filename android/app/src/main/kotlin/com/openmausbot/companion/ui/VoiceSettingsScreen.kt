package com.openmausbot.companion.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.ConfigStatus
import com.openmausbot.companion.core.VoiceProvider
import kotlinx.coroutines.launch

/** What Settings → Voice says and offers — the decisions of `ios/App/VoiceSettingsView.swift`. */
object VoiceSettingsRules {
    const val HEADER: String = "Voice setup"
    const val HEADER_FOOTER: String = "Calls use your computer’s voice setup. Choose each bot’s voice in its profile."
    const val DICTATION_NOTE: String =
        "Dictation in chat uses Android speech on this phone and is separate from this shared setup."
    const val SYSTEM_NOTE: String = "This computer is using its built-in voices. Switch to ElevenLabs to use a key from here."
    const val KEY_FOOTER: String =
        "Your computer checks and stores the key. Find it under API Keys in ElevenLabs settings."
    const val SAVED: String = "Key saved. Calls are ready."
    const val REMOVED: String = "Key removed."

    fun statusText(status: ConfigStatus?): String? = status?.let { if (it.isTTSConfigured) "Ready" else "Not set up" }

    fun usesSystemVoices(status: ConfigStatus?): Boolean = status?.voiceProvider == VoiceProvider.SYSTEM

    /** The key section is drawn only under ElevenLabs; the built-in engine has no key to enter. */
    fun showsKeyField(status: ConfigStatus?): Boolean = !usesSystemVoices(status)

    fun saveLabel(status: ConfigStatus?): String = if (status?.isTTSConfigured == true) "Replace key" else "Save key"

    fun canSave(key: String, saving: Boolean): Boolean = !saving && key.isNotBlank()

    fun canRemove(status: ConfigStatus?, saving: Boolean): Boolean = !saving && status?.isTTSConfigured == true
}

/**
 * Voice: the shared computer setup that lets bots talk and take calls — the
 * port of `ios/App/VoiceSettingsView.swift`.
 *
 * The desktop has this under App Settings → Voice. The credential lives on
 * the computer, in the same config the desktop writes, so entering it here is
 * the same as entering it there: one PUT, the server checks the key against
 * ElevenLabs before saving, and the key never comes back in any response.
 * What the phone shows afterwards is only whether one is on file.
 */
@Composable
fun VoiceSettingsScreen(onBack: () -> Unit) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<ConfigStatus?>(null) }
    var key by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }

    suspend fun refresh() {
        loading = true
        try {
            status = session.configStatus()
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    fun run(action: suspend () -> String?, success: String?) {
        scope.launch {
            saving = true
            message = null
            try {
                val error = action()
                if (error != null) {
                    message = error
                    messageIsError = true
                    return@launch
                }
                message = success
                messageIsError = false
                refresh()
            } finally {
                saving = false
            }
        }
    }

    SettingsStudioPage {
        StudioHeader(title = "Voice", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SettingsStudioGutter)
                .padding(bottom = 24.dp),
        ) {
            SettingsStudioHero(
                icon = R.drawable.ic_studio_voice,
                tone = StudioTone.ORANGE,
                title = "Computer voice setup",
                subtitle = "Shared by every bot on this computer.",
            )
            SettingsStudioFootnote(VoiceSettingsRules.DICTATION_NOTE)

            SettingsStudioSectionLabel(VoiceSettingsRules.HEADER)
            val result = VoiceSettingsRules.statusText(status)
            SettingsGroup {
                when {
                    loading -> SettingsGroupRow(
                        icon = R.drawable.ic_studio_voice,
                        tone = StudioTone.ORANGE,
                        title = "Checking voice setup",
                        showChevron = false,
                        trailing = {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        },
                    )
                    result == null -> {
                        SettingsGroupRow(
                            icon = R.drawable.ic_studio_voice,
                            tone = StudioTone.ORANGE,
                            title = "Couldn’t check voice setup",
                            destructive = true,
                            showChevron = false,
                        )
                        SettingsGroupDivider()
                        SettingsGroupRow(
                            icon = R.drawable.visual_settings_refresh,
                            tone = StudioTone.BLUE,
                            title = "Try again",
                            onClick = { scope.launch { refresh() } },
                        )
                    }
                    else -> SettingsGroupRow(
                        icon = R.drawable.visual_settings_circle_check,
                        tone = if (status?.isTTSConfigured == true) StudioTone.MINT else StudioTone.ORANGE,
                        title = "Status",
                        value = result,
                        showChevron = false,
                    )
                }
                if (VoiceSettingsRules.usesSystemVoices(status)) {
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_layers,
                        tone = StudioTone.VIOLET,
                        title = "Use ElevenLabs",
                        enabled = !saving,
                        onClick = {
                            run({ session.updateVoiceProvider("elevenlabs") }, success = null)
                        },
                    )
                }
            }
            if (VoiceSettingsRules.usesSystemVoices(status)) {
                SettingsStudioFootnote(VoiceSettingsRules.SYSTEM_NOTE)
            }
            SettingsStudioFootnote(VoiceSettingsRules.HEADER_FOOTER)

            if (status != null && VoiceSettingsRules.showsKeyField(status)) {
                SettingsStudioSectionLabel("ElevenLabs")
                SettingsGroup {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        SettingsStudioField(
                            value = key,
                            onValueChange = { key = it },
                            enabled = !saving && !loading,
                            label = "API key",
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        )
                    }
                    if (VoiceSettingsRules.canRemove(status, saving = false)) {
                        SettingsGroupDivider()
                        SettingsGroupRow(
                            icon = R.drawable.visual_settings_x,
                            tone = StudioTone.ORANGE,
                            title = "Remove key",
                            destructive = true,
                            enabled = !saving && !loading,
                            showChevron = false,
                            onClick = {
                                run({ session.updateVoiceKey("") }, success = VoiceSettingsRules.REMOVED)
                            },
                        )
                    }
                }
                SettingsStudioPrimaryButton(
                    text = VoiceSettingsRules.saveLabel(status),
                    enabled = VoiceSettingsRules.canSave(key, saving || loading),
                    loading = saving,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    onClick = {
                        val entered = key
                        run(
                            {
                                val error = session.updateVoiceKey(entered)
                                if (error == null) key = ""
                                error
                            },
                            success = VoiceSettingsRules.SAVED,
                        )
                    },
                )
                message?.let {
                    SettingsStudioNotice(
                        text = it,
                        error = messageIsError,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                SettingsStudioFootnote(VoiceSettingsRules.KEY_FOOTER)
            } else {
                message?.let {
                    SettingsStudioNotice(
                        text = it,
                        error = messageIsError,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}
