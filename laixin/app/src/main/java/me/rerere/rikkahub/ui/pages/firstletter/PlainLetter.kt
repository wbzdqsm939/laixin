package me.rerere.rikkahub.ui.pages.firstletter

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 不依赖 WebView / WebGL 的阅读路径。只有偏好页的继续与跳过可以结束引导。 */
@Composable
internal fun PlainLetter(
    pages: List<FirstLetterPage>,
    start: Int,
    accepted: Boolean,
    onAccept: AcceptLetter,
    onDecline: () -> Unit,
    onFinish: (List<LetterInterest>) -> Unit,
) {
    var index by remember { mutableIntStateOf(start) }
    var checked by remember(index) { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf(setOf<LetterInterest>()) }
    val page = pages.getOrNull(index)
    val all = LetterInterest.entries
    BackHandler { if (!waiting && index in 1..pages.lastIndex) index-- }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
        key(index) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(page?.kicker ?: "欢迎来到来信", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                    if (page != null && index == pages.lastIndex && !accepted) {
                        TextButton(
                            onClick = { if (!waiting && index == pages.lastIndex) index-- },
                            enabled = !waiting,
                        ) { Text("上一页") }
                    }
                }
                Text(page?.title ?: "你希望在这里获得什么呢？", style = MaterialTheme.typography.headlineSmall)
                if (page != null) {
                    page.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    page.documents.forEach { doc ->
                        Text("《${doc.title}》", style = MaterialTheme.typography.titleMedium)
                        Text(doc.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (page.documents.isNotEmpty() && !accepted) {
                        Row(
                            Modifier.fillMaxWidth().toggleable(checked, !waiting, Role.Checkbox) { checked = it },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(checked, onCheckedChange = null)
                            Text("我已阅读并同意以上三份文件", Modifier.padding(vertical = 12.dp))
                        }
                    }
                } else {
                    Text("可以多选，也可以跳过。偏好仅保存在本机，不改变功能设置。")
                    all.forEach { interest ->
                        val selected = interest in choices
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                choices = if (selected) choices - interest else choices + interest
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = selected, onCheckedChange = null)
                            Text(interest.title, Modifier.padding(vertical = 12.dp))
                        }
                    }
                    TextButton(onClick = { choices = if (choices.size == all.size) emptySet() else all.toSet() }) {
                        Text(if (choices.size == all.size) "取消全选" else "我全都想要")
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (page != null && index == pages.lastIndex && !accepted) {
                TextButton(onClick = onDecline, enabled = !waiting, modifier = Modifier.weight(1f)) {
                    Text("不同意并退出")
                }
                Button(
                    modifier = Modifier.weight(1.35f),
                    onClick = {
                        if (checked && !waiting && index == pages.lastIndex) {
                            waiting = true
                            onAccept { saved ->
                                if (saved) index = pages.size
                                waiting = false
                            }
                        }
                    },
                    enabled = checked && !waiting,
                ) { Text("同意并收下这封信") }
            } else if (page != null) {
                TextButton(
                    onClick = { if (index > 0 && pages.getOrNull(index) === page) index-- },
                    enabled = index > 0,
                ) { Text("上一页") }
                Button(onClick = { if (pages.getOrNull(index) === page) index++ }) {
                    Text(if (index == pages.lastIndex) "收下这封信" else "下一页")
                }
            } else if (accepted) {
                TextButton(onClick = { onFinish(emptyList()) }) { Text("暂时跳过") }
                Button(onClick = { onFinish(all.filter { it in choices }) }, enabled = choices.isNotEmpty()) {
                    Text("继续 →")
                }
            }
        }
    }
}
