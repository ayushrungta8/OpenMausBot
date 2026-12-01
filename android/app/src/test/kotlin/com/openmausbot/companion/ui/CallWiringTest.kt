package com.openmausbot.companion.ui

import android.media.AudioManager
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Fleet
import com.openmausbot.companion.core.Frame
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.StreamFrame
import com.openmausbot.companion.core.forTask
import com.openmausbot.companion.dictation.DictationAudioFocus
import com.openmausbot.companion.dictation.EngineOpener
import com.openmausbot.companion.dictation.RecognitionRequest
import com.openmausbot.companion.dictation.SpeechDictation
import com.openmausbot.companion.dictation.SpeechEngine
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowTextToSpeech
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallWiringTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun callWithoutServerVoiceSendsToTheOpenThreadAndReadsTheReplyOnThePhone() {
        val sends = LinkedBlockingQueue<String>()
        val speechRequests = LinkedBlockingQueue<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/bots/bot-1/messages" -> {
                    sends.add(request.body.readUtf8())
                    MockResponse().setBody("""{"threadId":"open-thread"}""")
                }
                "/api/tts/prepare" -> {
                    speechRequests.add(request.body.readUtf8())
                    MockResponse().setBody("""{"ready":false,"utterances":["Heard you."]}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        lateinit var mic: SpeechEngine.Listener
        val dictation = SpeechDictation(
            engineFactory = { listOf(EngineOpener(false) {
                object : SpeechEngine {
                    override val isOnDevice = false
                    override fun start(request: RecognitionRequest, listener: SpeechEngine.Listener) {
                        mic = listener
                    }
                    override fun cancel() = Unit
                    override fun destroy() = Unit
                }
            }) },
            hasRecordAudio = { true },
            requestRecordAudio = { it(true) },
            focus = object : DictationAudioFocus {
                override fun request(onInterrupted: () -> Unit) = true
                override fun abandon() = Unit
            },
            preferredLanguages = { listOf("en-US") },
            currentLocale = { Locale.US },
        )
        val bot = bot(id = "bot-1").copy(
            threadId = "other-thread",
            tasks = listOf(BotTask("open-thread", "Open thread", 1.0)),
        )
        val frames = Channel<StreamFrame>(Channel.UNLIMITED)
        val scene = WiringScene(
            connection = Connection(id = "call-fixture", name = "Fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(listOf(bot), emptyList()),
            dictation = dictation,
        ) { flow {
            emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
            for (frame in frames) emit(frame)
        } }
        try {
            compose.runOnIdle { scene.session.connect() }
            compose.waitUntil(5_000) { scene.session.state.value.bot(bot.id) != null }
            val locale = Locale.getDefault()
            ShadowTextToSpeech.addVoice(Voice("offline", locale, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet()))
            shadowOf(compose.activity.getSystemService(AudioManager::class.java))
                .setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            // The call dialog's looping animation cannot drain to idle under Robolectric.
            compose.mainClock.autoAdvance = false
            compose.setContent {
                CompositionLocalProvider(LocalCompanion provides scene.environment) {
                    CompanionTheme { CallScreen(requireNotNull(bot.forTask("open-thread")), onDismiss = {}) }
                }
            }
            compose.mainClock.advanceTimeBy(100)
            compose.onNodeWithText("Listening…").assertIsDisplayed()
            fun advanceCall() {
                shadowOf(Looper.getMainLooper()).idle()
                compose.mainClock.advanceTimeByFrame()
            }
            compose.runOnIdle { mic.onFinal("A dictated hello.") }
            compose.waitUntil(5_000) {
                advanceCall()
                sends.isNotEmpty()
            }
            val sent = CompanionJson.parseToJsonElement(sends.remove()).jsonObject
            assertEquals("open-thread", sent.getValue("threadId").jsonPrimitive.content)
            assertEquals("A dictated hello.", sent.getValue("text").jsonPrimitive.content)

            val reply = Message("call-reply", Message.Role.BOT, Message.Kind.TEXT, 2.0, text = "Heard you.")
            frames.trySend(StreamFrame(Frame.Message("open-thread", reply), seq = 2)).getOrThrow()
            compose.waitUntil(5_000) {
                advanceCall()
                ShadowTextToSpeech.getLastTextToSpeechInstance() != null
            }
            val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
            compose.runOnIdle { tts.onInitListener.onInit(TextToSpeech.SUCCESS) }
            compose.waitUntil(5_000) {
                advanceCall()
                tts.lastSpokenText == "Heard you." && dictation.isListening.value
            }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(1, speechRequests.size)
            compose.onNodeWithText("Listening…").assertIsDisplayed()
        } finally {
            compose.runOnIdle { scene.session.disconnect() }
            frames.close()
            server.shutdown()
        }
    }
}
