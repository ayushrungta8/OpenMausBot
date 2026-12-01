package com.openmausbot.companion.audio

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Phone speech for calls without a configured server voice. Used on the main thread. */
internal class DeviceCallVoice(context: Context) {
    private val application = context.applicationContext
    private val focus = AudioFocusGate(application)
    private var engine: TextToSpeech? = null
    private var initialized = CompletableDeferred<Boolean>()

    suspend fun speak(utterances: List<String>): Boolean {
        val ready = initialized
        val tts = engine ?: TextToSpeech(application) { status ->
            ready.complete(status == TextToSpeech.SUCCESS)
        }.also { engine = it }
        if (withTimeoutOrNull(5_000) { ready.await() } != true) {
            close()
            return false
        }
        val default = tts.defaultVoice
        val locale = default?.locale ?: Locale.getDefault()
        // Prefer the default's locale and keep replies on this phone.
        val voice = default?.takeIf { it.isInstalledOffline() } ?: tts.voices
            ?.filter { it.isInstalledOffline() && it.locale.language == locale.language }
            ?.maxWithOrNull(compareBy({ it.locale == locale }, { it.quality }))
            ?: return false
        if (tts.setVoice(voice) != TextToSpeech.SUCCESS) return false
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )

        val interrupted = CompletableDeferred<Unit>()
        try {
            if (!focus.request(onInterrupted = { interrupted.complete(Unit) })) return false
            for (utterance in utterances) {
                if (interrupted.isCompleted || !speakOne(tts, utterance, interrupted)) return false
            }
            return true
        } finally {
            tts.stop()
            focus.abandon()
        }
    }

    private suspend fun speakOne(
        tts: TextToSpeech,
        text: String,
        interrupted: CompletableDeferred<Unit>,
    ): Boolean {
        val id = UUID.randomUUID().toString()
        val finished = CompletableDeferred<Boolean>()
        val interruption = interrupted.invokeOnCompletion { finished.complete(false) }
        try {
            val listener = object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit
                override fun onDone(utteranceId: String) {
                    if (utteranceId == id) finished.complete(true)
                }
                @Deprecated("Required by UtteranceProgressListener")
                override fun onError(utteranceId: String) {
                    if (utteranceId == id) finished.complete(false)
                }
                override fun onStop(utteranceId: String, interrupted: Boolean) {
                    if (utteranceId == id) finished.complete(false)
                }
            }
            if (tts.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS) return false
            if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) return false
            return withTimeoutOrNull(60_000) { finished.await() } == true
        } finally {
            interruption.dispose()
        }
    }

    fun stop() {
        engine?.stop()
    }

    fun close() {
        engine?.stop()
        engine?.shutdown()
        engine = null
        initialized = CompletableDeferred()
    }

    private fun Voice.isInstalledOffline(): Boolean =
        !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()
}
