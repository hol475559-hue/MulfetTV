package com.mulfet.tv.player

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
internal actual fun MulfetWebView(
    html: String,
    baseUrl: String,
    onMessage: (String) -> Unit,
    modifier: Modifier,
) {
    val latestOnMessage = rememberUpdatedState(onMessage)
    val allowedHost = android.net.Uri.parse(baseUrl).host.orEmpty()
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val mainHandler = Handler(Looper.getMainLooper())
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(true)
                webChromeClient = object : WebChromeClient() {
                    // Pop-up windows are never opened.
                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message?,
                    ): Boolean = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url ?: return true
                        val scheme = url.scheme?.lowercase().orEmpty()
                        if (scheme !in setOf("http", "https", "about", "data", "blob")) return true
                        return request.isForMainFrame && scheme != "about" && url.host != allowedHost
                    }
                }
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun postMessage(body: String) {
                            mainHandler.post { latestOnMessage.value(body) }
                        }
                    },
                    "MulfetBridge",
                )
                loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { webView ->
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        },
    )
}
