package com.openmausbot.companion.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.LiveCall
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Runs the browser Live media client from packaged assets at a fixed HTTPS
 * origin. The bridge can only relay to the already-open paired-server call.
 */
internal class LiveMediaView(
    context: Context,
    private val provider: String,
    private val scope: CoroutineScope,
    private val onEvent: (String, String) -> Unit,
) : WebView(context) {
    private var closed = false
    private var prepared = false
    private var call: LiveCall? = null
    @Volatile private var liveKitHost: String? = null

    init {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        addJavascriptInterface(Bridge(), "AndroidLive")
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val uri = request.url
                val filename = uri.lastPathSegment
                if (request.method == "GET" && isAssetOrigin(uri) && uri.path == "/live/$filename") {
                    if (filename != null && filename in assets) {
                        val mime = if (filename.endsWith(".html")) "text/html" else "application/javascript"
                        return WebResourceResponse(mime, "utf-8", context.assets.open("live/$filename"))
                    }
                }
                val relayHost = liveKitHost
                if (!request.isForMainFrame && relayHost != null && uri.scheme == "https" &&
                    (uri.host == relayHost || (relayHost.endsWith(".livekit.cloud") &&
                        uri.host?.endsWith(".livekit.cloud") == true))
                ) return null
                return WebResourceResponse(
                    "text/plain", "utf-8", 403, "Forbidden", emptyMap(),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!closed) onEvent("ended", "media_unavailable")
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                if (!closed && prepared && isAssetOrigin(request.origin) &&
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources &&
                    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                ) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                } else {
                    request.deny()
                }
            }
        }
        loadUrl("$origin/live/index.html")
    }

    fun connect(active: LiveCall) {
        if (closed || call != null) return
        call = active
        if (active.transport["type"] == JsonPrimitive("fish")) {
            val session = active.transport["session"] as? JsonObject
            val url = session?.get("livekit_url")?.jsonPrimitive?.content.orEmpty()
            liveKitHost = Uri.parse(url).host
        }
        evaluateJavascript("globalThis.liveAudio.start(${active.transport})", null)
    }

    fun mute(muted: Boolean) {
        if (!closed) evaluateJavascript("globalThis.liveAudio?.mute($muted)", null)
    }

    fun release() {
        if (closed) return
        closed = true
        removeJavascriptInterface("AndroidLive")
        destroy()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun event(type: String, text: String) {
            scope.launch {
                if (closed) return@launch
                when (type) {
                    "ready" -> if (!prepared) {
                        prepared = true
                        evaluateJavascript("globalThis.liveAudio.prepare(${JsonPrimitive(provider)})", null)
                    }
                    "offer" -> if (prepared && text.length <= 64_000) onEvent(type, text)
                    "connected", "heard", "said", "ended" -> if (prepared) onEvent(type, text.take(1000))
                }
            }
        }

        @JavascriptInterface
        fun relay(id: Int, body: String) {
            scope.launch {
                val active = call ?: return@launch
                if (closed || id <= 0) return@launch
                val answer = runCatching {
                    require(body.length <= 64_000)
                    val payload: JsonObject = CompanionJson.parseToJsonElement(body).jsonObject
                    active.relay(payload)
                }.getOrNull()
                if (!closed) evaluateJavascript("globalThis.liveAudio.reply($id, ${answer ?: "null"})", null)
            }
        }
    }

    companion object {
        private const val host = "appassets.androidplatform.net"
        private const val origin = "https://$host"
        private val assets = setOf(
            "index.html", "android-live.js", "live-call-gemini.js", "live-call-gemini-audio.js", "live-call-fish.js",
            "live-call-elevenlabs.js", "fish-agent-sdk.js",
        )

        private fun isAssetOrigin(uri: Uri): Boolean =
            uri.scheme == "https" && uri.host == host && uri.port == -1 && uri.userInfo == null
    }
}
