package me.rerere.rikkahub.ui.pages.firstletter

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.delay
import me.rerere.rikkahub.ui.hooks.rememberAppLifecycleState
import java.io.ByteArrayInputStream

private const val LETTER_URL = "file:///android_asset/first_letter/index.html"
private const val BRIDGE = "LaixinNative"

/** 同意回执来自原生持久化，不是网页点击事件本身。 */
internal typealias AcceptLetter = ((Boolean) -> Unit) -> Unit

@Composable
internal fun FirstLetterScreen(
    accepted: Boolean,
    onAccept: AcceptLetter,
    onDecline: () -> Unit,
    onFinish: (List<LetterInterest>) -> Unit,
) {
    val context = LocalContext.current
    val pages = remember(context) { firstLetterPages(context) }
    var directPage by remember { mutableStateOf<Int?>(null) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        val page = directPage
        if (page != null) {
            PlainLetter(pages, page, accepted, onAccept, onDecline, onFinish)
        } else {
            LetterAnimation(pages, accepted, onAccept, onDecline, onFinish, onPlain = { directPage = it })
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LetterAnimation(
    pages: List<FirstLetterPage>,
    accepted: Boolean,
    onAccept: AcceptLetter,
    onDecline: () -> Unit,
    onFinish: (List<LetterInterest>) -> Unit,
    onPlain: (Int) -> Unit,
) {
    val accept by rememberUpdatedState(onAccept)
    val decline by rememberUpdatedState(onDecline)
    val alreadyAccepted by rememberUpdatedState(accepted)
    val finish by rememberUpdatedState(onFinish)
    val plain by rememberUpdatedState(onPlain)
    val lifecycle by rememberAppLifecycleState()
    val main = remember { Handler(Looper.getMainLooper()) }
    var current by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var slow by remember { mutableStateOf(false) }

    BackHandler { current?.evaluateJavascript("window.firstLetterBack && window.firstLetterBack()", null) }
    LaunchedEffect(current, lifecycle, ready) {
        val web = current ?: return@LaunchedEffect
        if (lifecycle == Lifecycle.State.RESUMED) {
            web.onResume()
            if (!ready) {
                // 低端机首次编译着色器较慢，保留动画，提供不依赖网页的出口。
                delay(12_000)
                if (!ready && current === web) slow = true
            }
        } else web.onPause()
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView<View>(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                val web = try {
                    WebView(context)
                } catch (_: RuntimeException) {
                    // 有些设备没有启用系统 WebView。
                    plain(0)
                    return@AndroidView View(context)
                }
                current = web
                web.setBackgroundColor(android.graphics.Color.WHITE)
                web.overScrollMode = View.OVER_SCROLL_NEVER
                web.isHorizontalScrollBarEnabled = false
                web.isVerticalScrollBarEnabled = false
                web.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowContentAccess = false
                    allowFileAccess = false // android_asset 不需要开放文件系统。
                    blockNetworkLoads = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setGeolocationEnabled(false)
                }
                web.addJavascriptInterface(object {
                    @JavascriptInterface
                    fun acceptFirstLetter(checked: Boolean) {
                        main.post {
                            if (current !== web || !ready || !checked) return@post
                            accept { saved ->
                                if (current === web) {
                                    web.evaluateJavascript("window.letterConsentSaved($saved)") { result ->
                                        if (current === web && saved && result != "true") plain(pages.lastIndex)
                                    }
                                }
                            }
                        }
                    }

                    @JavascriptInterface
                    fun declineFirstLetter() {
                        main.post { if (current === web && ready && !alreadyAccepted) decline() }
                    }

                    @JavascriptInterface
                    fun onboardingContinue(selectionJson: String?) {
                        val selected = parseLetterInterests(selectionJson ?: return) ?: return
                        main.post { if (current === web && ready && alreadyAccepted) finish(selected) }
                    }

                    @JavascriptInterface
                    fun onboardingSkip() {
                        main.post { if (current === web && ready && alreadyAccepted) finish(emptyList()) }
                    }

                    @JavascriptInterface
                    fun readWithoutAnimation() {
                        main.post { if (current === web) plain(0) }
                    }

                    @JavascriptInterface
                    fun readPageDirectly(index: Int) {
                        main.post { if (current === web && ready && index in pages.indices) plain(index) }
                    }
                }, BRIDGE)
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.isForMainFrame && request.url.toString() == LETTER_URL) return null
                        if (!request.isForMainFrame && request.url.scheme == "data") return null
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        if (current !== view || url != LETTER_URL || ready) return
                        view.evaluateJavascript(
                            "!!(window.LaixinNative && window.FirstLetterOnboarding && window.FirstLetterPreview && " +
                                "window.setFirstLetterPages && window.setFirstLetterPages(${firstLetterPagesJson(pages)}, $alreadyAccepted))"
                        ) { result ->
                            if (current === view) {
                                if (result == "true") ready = true else plain(0)
                            }
                        }
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (current === view && request.isForMainFrame) plain(0)
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (current === view) {
                            current = null
                            plain(0)
                        }
                        return true
                    }
                }
                web.loadUrl(LETTER_URL)
                web
            },
            onRelease = { view ->
                if (view is WebView) {
                    if (current === view) {
                        current = null
                        view.removeJavascriptInterface(BRIDGE)
                        view.stopLoading()
                    }
                    view.destroy()
                }
            },
        )
        if (slow && !ready) {
            TextButton(
                onClick = { onPlain(0) },
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).background(MaterialTheme.colorScheme.surface)
            ) { Text("直接读信") }
        }
    }
}
