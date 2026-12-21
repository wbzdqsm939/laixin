/* 来信 · 聊天网页只在用户展开后运行，和作品库使用相同的离线预览。 */
package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.artifact.*
import me.rerere.rikkahub.ui.pages.artifact.*

fun stripHtmlFences(text: String) = extractWebWorks(text)

@Composable
internal fun HtmlCardBlock(html: String, origin: WorkOrigin = LocalWorkOrigin.current, label: String? = null) {
    val title = remember(html, label) { label ?: webTitle(html) }
    var expanded by rememberSaveable(html) { mutableStateOf(false) }
    var fullscreen by rememberSaveable(html) { mutableStateOf(false) }
    var saving by remember(html) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall)
                Text(if (expanded) "收起 ▴" else "预览网页 ▾", color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium)
            }
            if (expanded) {
                Box(Modifier.height(320.dp).fillMaxWidth()) {
                    if (!fullscreen) WorkPreview(html, Modifier.fillMaxSize())
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { saving = true }) { Text(stringResource(R.string.artifact_save)) }
                    FilledTonalButton(onClick = { fullscreen = true }) { Text("全屏与源码") }
                }
            }
        }
    }
    if (saving) SaveWorkDialog(html, title, origin) { saving = false }
    if (fullscreen) WorkStudio(html, title, origin) { fullscreen = false }
}
