package com.rye0115.railpilot.web

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.rye0115.railpilot.core.UrlPolicy
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayInputStream
import java.net.URI

/**
 * WebView host for the official 12306 pages with a hard network allowlist:
 * only HTTPS hosts on the 12306.cn domain are ever loaded. Everything else
 * is aborted and its host name recorded (never the full URL, which may
 * contain tokens).
 */
class RailWebView(context: Context, private val log: (String, String) -> Unit) {

    val webView: WebView = WebView(context)

    private val blockLock = Any()
    private val blocked = mutableListOf<String>()
    private val _blockedHosts = MutableStateFlow<List<String>>(emptyList())
    val blockedHosts: StateFlow<List<String>> get() = _blockedHosts

    /** Emits the URL whenever a page finishes loading (used to await navigation). */
    val pageFinished = MutableSharedFlow<String>(extraBufferCapacity = 16)

    val checkUserChannel = Channel<String>(capacity = Channel.CONFLATED)
    val queryChannel = Channel<String>(capacity = Channel.CONFLATED)
    val stationChannel = Channel<String>(capacity = Channel.CONFLATED)

    var guardActive: Boolean = false
        private set

    init {
        configure()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }
        webView.addJavascriptInterface(Bridge(), "RailPilot")
        webView.webViewClient = GuardClient()
        guardActive = true
    }

    private fun hostOf(url: String?): String = try {
        URI(url ?: "").host ?: "<unknown>"
    } catch (_: Exception) {
        "<unknown>"
    }

    private fun recordBlock(host: String) {
        val first = synchronized(blockLock) {
            if (blocked.contains(host)) false else {
                blocked.add(host)
                true
            }
        }
        if (first) {
            _blockedHosts.value = blocked.toList()
            log("WARN", "已拦截非 12306 域名: $host")
        }
    }

    private inner class GuardClient : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (UrlPolicy.isAllowedUrl(url)) return null
            recordBlock(hostOf(url))
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (UrlPolicy.isAllowedUrl(url)) return false
            recordBlock(hostOf(url))
            return true
        }

        override fun onPageFinished(view: WebView, url: String) {
            pageFinished.tryEmit(url)
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun onCheckUser(json: String) {
            checkUserChannel.trySend(json)
        }

        @JavascriptInterface
        fun onQueryResult(json: String) {
            queryChannel.trySend(json)
        }

        @JavascriptInterface
        fun onStation(json: String) {
            stationChannel.trySend(json)
        }

        @JavascriptInterface
        fun onLog(msg: String) {
            log("WEB", msg)
        }
    }

    fun destroy() {
        webView.stopLoading()
        webView.destroy()
    }
}
