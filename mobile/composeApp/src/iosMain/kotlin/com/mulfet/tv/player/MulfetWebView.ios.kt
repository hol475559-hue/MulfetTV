package com.mulfet.tv.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.UIKit.UIColor
import platform.UIKit.UIScrollViewContentInsetAdjustmentBehavior
import platform.WebKit.WKAudiovisualMediaTypeNone
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun MulfetWebView(
    html: String,
    baseUrl: String,
    onMessage: (String) -> Unit,
    modifier: Modifier,
) {
    val latestOnMessage = rememberUpdatedState(onMessage)
    val messageHandler = remember { MulfetScriptMessageHandler { body -> latestOnMessage.value(body) } }
    val navigationDelegate = remember(baseUrl) {
        MulfetNavigationDelegate(allowedHost = NSURL.URLWithString(baseUrl)?.host.orEmpty())
    }
    val webView = remember {
        val configuration = WKWebViewConfiguration()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
        configuration.allowsPictureInPictureMediaPlayback = true
        configuration.userContentController.addScriptMessageHandler(messageHandler, MULFET_NATIVE_HANDLER)
        configuration.userContentController.addUserScript(
            WKUserScript(
                source = MULFET_FRAME_SCRIPT,
                injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                forMainFrameOnly = false,
            ),
        )
        WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = configuration).apply {
            opaque = false
            backgroundColor = UIColor.blackColor
            scrollView.backgroundColor = UIColor.blackColor
            scrollView.scrollEnabled = false
            scrollView.bounces = false
            scrollView.contentInsetAdjustmentBehavior =
                UIScrollViewContentInsetAdjustmentBehavior.UIScrollViewContentInsetAdjustmentNever
            allowsBackForwardNavigationGestures = false
        }
    }

    DisposableEffect(webView) {
        webView.navigationDelegate = navigationDelegate
        onDispose {
            webView.stopLoading()
            webView.navigationDelegate = null
            webView.configuration.userContentController.removeScriptMessageHandlerForName(MULFET_NATIVE_HANDLER)
            webView.configuration.userContentController.removeAllUserScripts()
            // Unloading the page stops any audio or video still playing in it.
            webView.loadHTMLString("<html><body style=\"background:#000\"></body></html>", null)
        }
    }

    LaunchedEffect(webView, html, baseUrl) {
        webView.loadHTMLString(html, NSURL.URLWithString(baseUrl))
    }

    UIKitView(
        factory = { webView },
        modifier = modifier,
    )
}

private class MulfetScriptMessageHandler(
    private val onBody: (String) -> Unit,
) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) {
        val body = didReceiveScriptMessage.body as? String ?: return
        onBody(body)
    }
}

/**
 * Keeps the player page in place: servers may not navigate the whole view away (ad redirects),
 * open the App Store or other apps, or open new windows. Navigation inside a server's frame is allowed.
 */
private class MulfetNavigationDelegate(
    private val allowedHost: String,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val url = decidePolicyForNavigationAction.request.URL
        val scheme = url?.scheme?.lowercase().orEmpty()
        val targetFrame = decidePolicyForNavigationAction.targetFrame
        val allowed = when {
            scheme !in setOf("http", "https", "about", "data", "blob") -> false
            targetFrame == null -> false
            targetFrame.mainFrame -> scheme == "about" || url?.host == allowedHost
            else -> true
        }
        decisionHandler(
            if (allowed) {
                WKNavigationActionPolicy.WKNavigationActionPolicyAllow
            } else {
                WKNavigationActionPolicy.WKNavigationActionPolicyCancel
            },
        )
    }
}
