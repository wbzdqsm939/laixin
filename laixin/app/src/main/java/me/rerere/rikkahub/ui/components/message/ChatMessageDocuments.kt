/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.message
import androidx.compose.foundation.clickable

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toFile
import androidx.core.net.toUri
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Download01
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.Share08
import me.rerere.rikkahub.R
import java.io.File

/**
 * 生成出来的文件卡片。
 *
 * 工具返回值里的 Document 原本只会落在「工具调用结果」那张折叠卡片里，用户看不到文件。
 * 这里把 assistant 消息里所有 Document（包括工具输出里的）提到气泡外面渲染，
 * 并给三件事：打开、分享、保存到手机。
 */
@Composable
fun GeneratedDocuments(parts: List<UIMessagePart>) {
    val documents = remember(parts) {
        buildList {
            parts.forEach { part ->
                when (part) {
                    is UIMessagePart.Document -> add(part)
                    is UIMessagePart.Tool -> addAll(part.output.filterIsInstance<UIMessagePart.Document>())
                    else -> {}
                }
            }
        }.distinctBy { it.url }
    }
    if (documents.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        documents.forEach { document ->
            DocumentCard(document)
        }
    }
}

@Composable
private fun DocumentCard(document: UIMessagePart.Document) {
    val context = LocalContext.current
    val file = remember(document.url) { document.url.toUri().toFile() }
    val exists = remember(file) { file.exists() }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(document.mime),
        onResult = { target ->
            if (target != null) {
                scope.launch {
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            checkNotNull(context.contentResolver.openOutputStream(target)).use { output ->
                                file.inputStream().use { input -> input.copyTo(output) }
                            }
                        }.isSuccess
                    }
                    android.widget.Toast.makeText(context, if (ok) "已保存" else "保存失败，请检查空间或更换目录", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    )

    fun contentUri() = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )

    fun open() {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                setDataAndType(contentUri(), document.mime)
            }
            context.startActivity(Intent.createChooser(intent, null))
        }
    }

    fun share() {
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = document.mime
                putExtra(Intent.EXTRA_STREAM, contentUri())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, null))
        }
    }

    if(exists && document.mime.startsWith("image/")) {
        coil3.compose.AsyncImage(model=file, contentDescription="生成的图片", modifier=Modifier.fillMaxWidth().clickable { open() })
    }
    Surface(
        onClick = { if (exists) open() },
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(iconFor(document.mime)),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (exists) humanSize(file.length()) else "文件已不存在",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            IconButton(
                onClick = { saveLauncher.launch(document.fileName) },
                enabled = exists,
            ) {
                Icon(
                    imageVector = HugeIcons.Download01,
                    contentDescription = "保存到手机",
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = { if (exists) share() }, enabled = exists) {
                Icon(
                    imageVector = HugeIcons.Share08,
                    contentDescription = "分享",
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = { if (exists) open() }, enabled = exists) {
                Icon(
                    imageVector = HugeIcons.File02,
                    contentDescription = "打开",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun iconFor(mime: String): Int = when (mime) {
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> R.drawable.docx
    "application/pdf" -> R.drawable.pdf
    else -> R.drawable.docx
}

private fun humanSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
