/*
 * 来信（OrangeChat fork）
 * AI 回复内嵌 HTML 网页卡片：收起一行提示 / 固定高度预览（内部滚动）/ 全屏查看。
 */

package me.rerere.rikkahub.ui.components.message

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val htmlFenceRegex = Regex("```html\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

/** 把回复文本里的 ```html 围栏切出来：返回（去掉围栏后的正文, 网页正文列表）。 */
fun stripHtmlFences(text: String): Pair<String, List<String>> {
    val blocks = htmlFenceRegex.findAll(text).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
    if (blocks.isEmpty()) return text to emptyList()
    return htmlFenceRegex.replace(text, "").trim() to blocks
}

/**
 * 网页卡片：收起时只有一行提示；点开在消息里显示固定高度预览（内部自己滚动）；
 * 预览下方「进入」全屏查看，返回后保持展开；再点那一行收回。
 */
@Composable
fun HtmlCardBlock(
    html: String,
    modifier: Modifier = Modifier,
    collapsedLabel: String = "生成了一个网页",
    enterLabel: String = "进入",
    closeLabel: String = "关闭",
) {
    var expanded by rememberSaveable(html) { mutableStateOf(false) }
    var fullscreen by rememberSaveable(html) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = collapsedLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (expanded) "▴" else "▾",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(320.dp),
            ) {
                Surface(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxSize()) {
                    HtmlPreview(html = html, modifier = Modifier.fillMaxSize())
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { fullscreen = true }) { Text(enterLabel) }
            }
        }
    }

    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { fullscreen = false }) { Text(closeLabel) }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        HtmlPreview(html = html, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/**
 * 只渲染网页自己带的 HTML/CSS：断网（不加载任何外部资源）、不允许本地文件、
 * 不允许 content:// 读文件；外链一律交给系统浏览器。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HtmlPreview(html: String, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            WebView(viewContext).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val url = request?.url?.toString() ?: return true
                        if (url.startsWith("about:") || url.startsWith("data:")) return false
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                        return true
                    }
                }
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        },
    )
}
