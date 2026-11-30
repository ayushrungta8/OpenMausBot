package com.openmausbot.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.ConfigStatus
import com.openmausbot.companion.core.VoiceProvider
import kotlinx.coroutines.launch

/** What Settings → Voice says and offers — the decisions of `ios/App/VoiceSettingsView.swift`. */
object VoiceSettingsRules {
    const val HEADER: String = "Voice setup"
    const val HEADER_FOOTER: String = "Calls use your computer’s voice setup. Choose each bot’s voice in its profile."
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
 * Voice: the key that lets a bot talk, set from the phone — the port of
 * `ios/App/VoiceSettingsView.swift`.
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

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsHeader("Voice", onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            SettingsSection(VoiceSettingsRules.HEADER) {
                val result = VoiceSettingsRules.statusText(status)
                when {
                    loading -> Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Checking voice setup", style = MaterialTheme.typography.bodyMedium)
                    }
                    result == null -> {
                        Text("Couldn’t check voice setup", color = MaterialTheme.colorScheme.error)
                        ActionRow("Try again") { scope.launch { refresh() } }
                    }
                    else -> SettingsRow(
                        "Status",
                        result,
                        valueColor = if (status?.isTTSConfigured == true) successTint else secondaryTint,
                    )
                }
                if (VoiceSettingsRules.usesSystemVoices(status)) {
                    Text(VoiceSettingsRules.SYSTEM_NOTE, fontSize = 13.sp, color = secondaryTint)
                    ActionRow(text = "Use ElevenLabs", enabled = !saving) {
                        run({ session.updateVoiceProvider("elevenlabs") }, success = null)
                    }
                }
                Text(VoiceSettingsRules.HEADER_FOOTER, style = MaterialTheme.typography.bodySmall, color = secondaryTint)
            }

            if (status != null && VoiceSettingsRules.showsKeyField(status)) {
                SettingsSection("ElevenLabs") {
                    OutlinedTextField(
                        value = key,
                        shape = SettingsFieldShape,
                        onValueChange = { key = it },
                        enabled = !saving && !loading,
                        label = { Text("API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.weight(1f)) {
                            Button(
                                enabled = VoiceSettingsRules.canSave(key, saving || loading),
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
                            ) { Text(VoiceSettingsRules.saveLabel(status)) }
                        }
                        if (saving) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    if (VoiceSettingsRules.canRemove(status, saving = false)) {
                        ActionRow(text = "Remove key", enabled = !saving && !loading, destructive = true) {
                            run({ session.updateVoiceKey("") }, success = VoiceSettingsRules.REMOVED)
                        }
                    }
                    message?.let {
                        Text(
                            text = it,
                            fontSize = 13.sp,
                            color = if (messageIsError) MaterialTheme.colorScheme.error else successTint,
                        )
                    }
                    Text(VoiceSettingsRules.KEY_FOOTER, style = MaterialTheme.typography.bodySmall, color = secondaryTint)
                }
            } else {
                message?.let { Text(text = it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
