package me.rerere.rikkahub.ui.pages.artifact

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import me.rerere.rikkahub.data.artifact.WorkArtifactRepository
import me.rerere.rikkahub.data.artifact.previewDocument

internal class PreviewState {
    val binding = PreviewBinding<WebView>()
    val ready: Boolean get() = binding.ready
    var failed = false
    val logs = mutableStateListOf<String>()

    fun record(message: String) {
        if (logs.size >= 12) return
        val text = message.take(240).replace(Regex("[\\r\\n]+"), " ")
        if (text !in logs) logs.add(text)
    }

    // 仅绘制网页自身，不截取窗口、通知、键盘或其他聊天内容。
    fun capture(): Bitmap {
        val web = checkNotNull(binding.current) { "请先切回预览" }
        check(ready && web.isAttachedToWindow && web.width > 0 && web.height > 0) { "预览尚未就绪" }
        val scale = minOf(1f, 1440f / maxOf(web.width, web.height))
        val result = Bitmap.createBitmap((web.width * scale).toInt().coerceAtLeast(1),
            (web.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.scale(scale, scale)
        canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
        web.draw(canvas)
        return result
    }
}

/**
 * 固定 AndroidView 节点。全屏、源码、重新运行只替换 FrameLayout 内部的原生子视图。
 * 不移动 Compose 的 AndroidViewHolder，也不让已失效的网页向新页面写回结果。
 */
private class PreviewHost(context: Context) : FrameLayout(context) {
    private var rendered: PreviewState? = null
    private var source: String? = null
    private var browser: WebView? = null

    private fun notice(text: String) {
        addView(TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.DKGRAY)
            setBackgroundColor(android.graphics.Color.WHITE)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun discard(dead: Boolean = false) {
        val old = browser ?: return
        browser = null
        rendered?.binding?.detach(old)
        if (old.parent === this) removeView(old)
        if (!dead) {
            old.setDownloadListener(null)
            old.webChromeClient = null
            old.webViewClient = WebViewClient()
            old.stopLoading()
        }
        old.destroy()
    }

    fun clearPreview() {
        discard()
        removeAllViews()
        source = null
        rendered = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun show(html: String, state: PreviewState, oversize: Boolean, open: (WebView, Uri) -> Unit) {
        if (rendered === state && source == html) return
        clearPreview()
        rendered = state
        source = html
        if (oversize) return notice("网页超过 2 MB，无法在应用内预览")
        if (state.failed) return notice("网页渲染进程已退出，请重新运行或查看源码。")
        try {
            val web = WebView(context)
            browser = web
            state.binding.attach(web)
            fun current() = browser === web && state.binding.owns(web)
            fun openLink(uri: Uri) = open(web, uri)
            with(web) {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowContentAccess = false
                    allowFileAccess = false
                    blockNetworkLoads = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    setGeolocationEnabled(false)
                    mediaPlaybackRequiresUserGesture = true
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                setBackgroundColor(android.graphics.Color.WHITE)
                setDownloadListener { _, _, _, _, _ -> if (current()) state.record("预览内的下载已拦截，请使用导出。") }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        if (current() && message.messageLevel() in setOf(ConsoleMessage.MessageLevel.ERROR, ConsoleMessage.MessageLevel.WARNING)) {
                            state.record("行 ${message.lineNumber()} · ${message.message()}")
                        }
                        return true
                    }
                    override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                    override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                        if (current()) state.record("网页提示：$message")
                        result.confirm()
                        return true
                    }
                    override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                        result.cancel()
                        return true
                    }
                    override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
                        result.cancel()
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!current()) return true
                        val target = request.url
                        if (request.isForMainFrame && request.hasGesture() && target.scheme in setOf("http", "https") &&
                            !target.host.isNullOrBlank() && target.toString().length <= 2048) openLink(target)
                        else state.record("已拦截网页跳转")
                        return true
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.url.scheme in setOf("data", "blob", "about")) return null
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (current()) state.binding.finished(view)
                    }
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (current()) {
                            state.failed = true
                            state.record("渲染进程已退出")
                            // 进程已退出的 WebView 不得再调用 stopLoading 等渲染接口。
                            discard(dead = true)
                            notice("网页渲染进程已退出，请重新运行或查看源码。")
                        }
                        return true
                    }
                }
            }
            addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            web.loadDataWithBaseURL(null, previewDocument(html), "text/html", "UTF-8", null)
        } catch (_: RuntimeException) {
            discard()
            state.failed = true
            state.record("无法启动系统网页组件")
            notice("无法打开网页预览，请检查系统网页组件或查看源码。")
        }
    }
}

@Composable
internal fun WorkPreview(
    html: String,
    modifier: Modifier,
    state: PreviewState = remember(html) { PreviewState() },
    active: Boolean = true,
) {
    val context = LocalContext.current
    var link by remember(html, state, active) { mutableStateOf<Pair<WebView, Uri>?>(null) }
    val oversize = remember(html) {
        html.length > WorkArtifactRepository.MAX_SOURCE || html.toByteArray().size > WorkArtifactRepository.MAX_SOURCE
    }
    AndroidView(
        factory = { PreviewHost(it) },
        modifier = modifier,
        onRelease = { it.clearPreview() },
        update = { host ->
            if (active) host.show(html, state, oversize) { web, uri -> link = web to uri }
            else host.clearPreview()
        },
    )
    link?.let { (owner, uri) ->
        if (!active || !state.binding.owns(owner)) return@let
        AlertDialog(
            onDismissRequest = { link = null },
            title = { Text("离开离线预览？") },
            text = { Text("将由外部应用联网打开：\n$uri") },
            confirmButton = {
                TextButton(onClick = {
                    link = null
                    if (!state.binding.owns(owner)) return@TextButton
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
                        .onFailure { state.record("没有可打开链接的应用") }
                }) { Text("打开") }
            },
            dismissButton = { TextButton(onClick = { link = null }) { Text("取消") } },
        )
    }
}
