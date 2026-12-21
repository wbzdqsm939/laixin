package me.rerere.rikkahub.ui.pages.artifact

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import me.rerere.rikkahub.data.artifact.WorkArtifactRepository
import me.rerere.rikkahub.data.artifact.previewDocument

internal class PreviewState {
    var ready by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var view: WebView? = null
    val logs = mutableStateListOf<String>()

    fun record(message: String) {
        if (logs.size >= 12) return
        val text = message.take(240).replace(Regex("[\\r\\n]+"), " ")
        if (text !in logs) logs.add(text)
    }

    // 仅绘制网页自身，不截取窗口、通知、键盘或其他聊天内容。
    fun capture(): Bitmap {
        val web = checkNotNull(view) { "请先切回预览" }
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WorkPreview(html: String, modifier: Modifier, state: PreviewState = remember(html) { PreviewState() }) {
    val context = LocalContext.current
    var link by remember(html) { mutableStateOf<Uri?>(null) }
    if (remember(html) { html.length > WorkArtifactRepository.MAX_SOURCE || html.toByteArray().size > WorkArtifactRepository.MAX_SOURCE }) {
        Text("网页超过 2 MB，无法在应用内预览")
        return
    }
    if (state.failed) {
        Text("网页渲染进程已退出，请重新运行或查看源码。")
        return
    }
    key(html, state) {
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                WebView(ctx).apply {
                    state.view = this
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
                    setDownloadListener { _, _, _, _, _ -> state.record("预览内的下载已拦截，请使用导出。") }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                            if (message.messageLevel() in setOf(ConsoleMessage.MessageLevel.ERROR, ConsoleMessage.MessageLevel.WARNING)) {
                                state.record("行 ${message.lineNumber()} · ${message.message()}")
                            }
                            return true
                        }
                        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                            state.record("网页提示：$message")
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
                            val target = request.url
                            if (request.isForMainFrame && request.hasGesture() && target.scheme in setOf("http", "https") &&
                                !target.host.isNullOrBlank() && target.toString().length <= 2048) link = target
                            else state.record("已拦截网页跳转")
                            return true
                        }
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            if (request.url.scheme in setOf("data", "blob", "about")) return null
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                        override fun onPageFinished(view: WebView, url: String?) {
                            if (state.view === view) state.ready = true
                        }
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            state.ready = false
                            state.failed = true
                            state.record("渲染进程已退出")
                            return true
                        }
                    }
                    loadDataWithBaseURL(null, previewDocument(html), "text/html", "UTF-8", null)
                }
            },
            onRelease = { web ->
                if (state.view === web) {
                    state.ready = false
                    state.view = null
                }
                web.destroy()
            },
        )
    }
    link?.let { uri ->
        AlertDialog(
            onDismissRequest = { link = null },
            title = { Text("离开离线预览？") },
            text = { Text("将由外部应用联网打开：\n$uri") },
            confirmButton = {
                TextButton(onClick = {
                    link = null
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
                        .onFailure { state.record("没有可打开链接的应用") }
                }) { Text("打开") }
            },
            dismissButton = { TextButton(onClick = { link = null }) { Text("取消") } },
        )
    }
}
