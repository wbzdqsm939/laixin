/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import android.webkit.RenderProcessGoneDetail
import android.view.ViewGroup.LayoutParams
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

internal class MyWebChromeClient(private val state: WebViewState, private val owner: WebView) : WebChromeClient() {
    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        if (state.webView === owner) state.loadingProgress = newProgress / 100f
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        if (state.webView === owner) state.pageTitle = title
    }

    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
        if (state.webView === owner) state.pushConsoleMessage(consoleMessage)
        return true
    }
}

internal class MyWebViewClient(
    private val state: WebViewState, private val gone: (WebView) -> Unit,
) : WebViewClient() {
    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        if (view == null || state.webView !== view) return
        state.isLoading = true
        state.currentUrl = url
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        if (view == null || state.webView !== view) return
        state.isLoading = false
        state.loadingProgress = 0f
        state.pageTitle = view.title
        state.canGoBack = view.canGoBack()
        state.canGoForward = view.canGoForward()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        gone(view)
        return true
    }
}

/** 普通消息预览与图表使用的宿主。与作品的离线沙箱分开，不在两者间复用网页或接口。 */
private class PageHost(context: Context) : FrameLayout(context) {
    private var bound: WebViewState? = null
    private var browser: WebView? = null
    private var displayed: WebContent? = null

    fun release(dead: Boolean = false) {
        val old = browser
        browser = null
        if (old != null) {
            val state = bound
            if (state?.webView === old) state.webView = null
            if (old.parent === this) removeView(old)
            if (!dead) {
                old.webChromeClient = null
                old.webViewClient = WebViewClient()
                state?.interfaces?.keys?.forEach { old.removeJavascriptInterface(it) }
                old.stopLoading()
            }
            old.destroy()
        }
        removeAllViews()
        displayed = null
        bound = null
    }

    private fun failed(state: WebViewState) {
        bound = state
        state.isLoading = false
        state.canGoBack = false
        state.canGoForward = false
        addView(TextView(context).apply {
            text = "网页组件已停止，请点刷新或返回后重试。"
            gravity = Gravity.CENTER
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun updatePage(state: WebViewState, created: (WebView) -> Unit, updated: (WebView) -> Unit) {
        val reload = state.forceReload
        val content = state.content
        if (bound !== state || (browser == null && reload)) {
            release()
            bound = state
            try {
                val page = WebView(context)
                browser = page
                state.webView = page
                created(page)
                page.settings.apply {
                    domStorageEnabled = true
                    allowContentAccess = true
                    javaScriptEnabled = state.javaScriptEnabled
                    apply(state.settings)
                }
                page.webChromeClient = MyWebChromeClient(state, page)
                page.webViewClient = MyWebViewClient(state) { dead ->
                    if (browser === dead) {
                        release(dead = true)
                        failed(state)
                    }
                }
                state.interfaces.forEach { (name, obj) -> page.addJavascriptInterface(obj, name) }
                addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            } catch (_: RuntimeException) {
                release()
                state.forceReload = false
                failed(state)
                return
            }
        }
        val page = browser ?: return
        if (state.webView !== page) return
        if (page.settings.javaScriptEnabled != state.javaScriptEnabled) page.settings.javaScriptEnabled = state.javaScriptEnabled
        if (content != displayed || reload) {
            if (reload && content == displayed) page.reload()
            else when (content) {
                is WebContent.Url -> if (content.url.isNotEmpty()) page.loadUrl(content.url, content.additionalHttpHeaders)
                is WebContent.Data -> page.loadDataWithBaseURL(content.baseUrl, content.data,
                    content.mimeType, content.encoding, content.historyUrl)
                WebContent.NavigatorOnly -> Unit
            }
            displayed = content
            state.forceReload = false
        }
        updated(page)
    }
}

@Composable
fun WebView(
    state: WebViewState,
    modifier: Modifier = Modifier,
    onCreated: (WebView) -> Unit = {},
    onUpdated: (WebView) -> Unit = {},
) {
    // 加载结束仅改变透明度，不在放置阶段前后添加或移除 Box 的子节点。
    Box(modifier) {
        AndroidView(
            factory = { PageHost(it) },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.release() },
            update = { it.updatePage(state, onCreated, onUpdated) },
        )
        LinearProgressIndicator(
            progress = { state.loadingProgress },
            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (state.isLoading) 1f else 0f },
        )
    }
}

// --- State and Content Definition ---
sealed class WebContent {
    data class Url(
        val url: String,
        val additionalHttpHeaders: Map<String, String> = emptyMap(),
        val clearHistory: Boolean = false
    ) : WebContent()

    data class Data(
        val data: String,
        val baseUrl: String? = null,
        val encoding: String = "utf-8",
        val mimeType: String? = null,
        val historyUrl: String? = null
    ) : WebContent()

    data object NavigatorOnly : WebContent()
}

@Stable // Mark as Stable for better Compose performance
class WebViewState(
    initialContent: WebContent = WebContent.NavigatorOnly,
    val interfaces: Map<String, Any> = emptyMap(),
    val settings: WebSettings.() -> Unit = {}
) {
    // --- Content State ---
    var content: WebContent by mutableStateOf(initialContent)
    internal var forceReload: Boolean by mutableStateOf(false) // Internal state to force URL reload if needed

    // --- Loading State ---
    var isLoading: Boolean by mutableStateOf(false)
        internal set // Only WebViewClients should modify this
    var loadingProgress: Float by mutableFloatStateOf(0f)
        internal set

    // --- Page Information ---
    var pageTitle: String? by mutableStateOf(null)
        internal set
    var currentUrl: String? by mutableStateOf(null)
        internal set

    // --- Navigation State ---
    var canGoBack: Boolean by mutableStateOf(false)
        internal set
    var canGoForward: Boolean by mutableStateOf(false)
        internal set

    // --- Console Message ---
    var consoleMessages: List<ConsoleMessage> by mutableStateOf(emptyList())
        internal set

    // --- Settings ---
    var javaScriptEnabled: Boolean by mutableStateOf(true) // Example setting

    // --- WebView Instance ---
    // Hold the WebView instance internally to perform actions.
    // Be cautious with this reference, ensure it doesn't leak context.
    internal var webView: WebView? = null

    // --- Public Actions ---

    fun loadUrl(
        url: String,
        additionalHttpHeaders: Map<String, String> = emptyMap()
    ) {
        // Determine if reload is needed: same URL or explicit force flag set elsewhere
        forceReload =
            (content is WebContent.Url && (content as WebContent.Url).url == url) || forceReload
        content = WebContent.Url(url, additionalHttpHeaders)
    }

    fun loadData(
        data: String,
        baseUrl: String? = null,
        encoding: String = "utf-8",
        mimeType: String? = null,
        historyUrl: String? = null
    ) {
        content = WebContent.Data(data, baseUrl, encoding, mimeType, historyUrl)
    }

    // --- Navigation Methods ---
    fun goBack() {
        webView?.goBack()
    }

    fun goForward() {
        webView?.goForward()
    }

    fun reload() {
        // 由宿主执行一次，避免直接 reload 和重组后再次 loadData 同时运行。
        forceReload = true
    }

    fun stopLoading() {
        webView?.stopLoading()
    }

    fun clearHistory() {
        webView?.clearHistory()
    }

    fun pushConsoleMessage(message: ConsoleMessage) {
        consoleMessages = consoleMessages + message
        if (consoleMessages.size > 64) { // Limit to 64 messages
            consoleMessages = consoleMessages.takeLast(64)
        }
    }
}

@Composable
fun rememberWebViewState(
    url: String = "about:blank",
    additionalHttpHeaders: Map<String, String> = emptyMap(),
    interfaces: Map<String, Any> = emptyMap(),
    settings: WebSettings.() -> Unit = {},
) = remember(url, additionalHttpHeaders, interfaces) { // Use keys for better recomposition control
    WebViewState(
        initialContent = WebContent.Url(url, additionalHttpHeaders),
        interfaces = interfaces,
        settings = settings
    )
}

@Composable
fun rememberWebViewState(
    data: String,
    baseUrl: String? = null,
    encoding: String = "utf-8",
    mimeType: String? = null,
    historyUrl: String? = null,
    interfaces: Map<String, Any> = emptyMap(),
    settings: WebSettings.() -> Unit = {},
) = remember(data, baseUrl, encoding, mimeType, historyUrl, interfaces) { // Use keys
    WebViewState(
        initialContent = WebContent.Data(data, baseUrl, encoding, mimeType, historyUrl),
        interfaces = interfaces,
        settings = settings
    )
}
