/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.uuid.Uuid
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.scheduledtask.ScheduledTask
import me.rerere.rikkahub.data.scheduledtask.ScheduledTaskSchedule
import me.rerere.rikkahub.data.scheduledtask.ScheduledTaskScheduler
import me.rerere.rikkahub.data.scheduledtask.ScheduledTaskStore
import org.koin.compose.koinInject

/**
 * 定时任务列表。
 *
 * 排版参考 Kelivo：空状态一句「把任务交给时间」，下面一句说明，再下面一个添加入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledTaskListPage(
    onBack: () -> Unit,
    onOpenTask: (String?) -> Unit,
) {
    val context = LocalContext.current
    val store = remember { ScheduledTaskStore(context) }
    val revision by ScheduledTaskStore.revision.collectAsState()
    val tasks = remember(revision) { store.list() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("定时任务") },
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        androidx.compose.material3.Icon(HugeIcons.ArrowLeft01, contentDescription = "返回")
                    }
                },
                actions = {
                    androidx.compose.material3.IconButton(onClick = { onOpenTask(null) }) {
                        androidx.compose.material3.Icon(HugeIcons.Add01, contentDescription = "添加任务")
                    }
                },
            )
        }
    ) { padding ->
        if (tasks.isEmpty()) {
            EmptyState(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 32.dp),
                onAdd = { onOpenTask(null) },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TaskAccess()
                tasks.forEach { task ->
                    TaskRuns(task.id,task.enabled,store.history(task.id))
                    TaskRow(
                        task = task,
                        onClick = { onOpenTask(task.id) },
                        onToggle = { enabled ->
                            store.save(task.copy(enabled = enabled, updatedAt = java.lang.System.currentTimeMillis()))
                        },
                    )
                }
                Text(
                    text = "错过的任务不会补跑。建议在电池设置里允许「来信」后台运行，并在系统设置中允许精确闹钟，否则触发时间可能延迟。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun TaskRow(
    task: ScheduledTask,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(task.name.ifBlank { "未命名任务" }) },
        supportingContent = {
            Column {
                Text(ScheduledTaskSchedule.describe(task))
                val status = task.lastStatus
                if (!status.isNullOrBlank()) {
                    Text(
                        text = "上次：" + status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Icon(
                    imageVector = HugeIcons.Clock01,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        },
        trailingContent = {
            Switch(checked = task.enabled, onCheckedChange = onToggle)
        },
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .let { base ->
                base.then(
                    Modifier.background(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.large,
                    )
                )
            }
            .clickable(onClick = onClick),
    )
}

@Composable
private fun EmptyState(
    modifier: Modifier = Modifier,
    onAdd: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.material3.Icon(
            imageVector = HugeIcons.Clock01,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.outline,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
        Text(
            text = "把任务交给时间",
            style = MaterialTheme.typography.headlineSmall,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
        Text(
            text = "晨间简报、每日复盘，或任何希望定期完成的事。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(28.dp))
        Surface(
            onClick = onAdd,
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Icon(
                    imageVector = HugeIcons.Add01,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
                Text("添加任务", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
