/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.CheckmarkCircle02
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.scheduledtask.ScheduledTask
import me.rerere.rikkahub.data.scheduledtask.ScheduledTaskSchedule
import me.rerere.rikkahub.data.scheduledtask.ScheduledTaskStore
import org.koin.compose.koinInject

/**
 * 新建 / 编辑一条定时任务。
 *
 * 保存时才创建会话：新任务默认自己开一个会话（标题「定时 · 名字」），
 * 这样结果集中在一个地方，不会混进当天的聊天里。执行助手继承当时的当前助手。
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ScheduledTaskDetailPage(
    taskId: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val settingsStore: SettingsStore = koinInject()
    val conversationRepository: ConversationRepository = koinInject()
    val scope = rememberCoroutineScope()
    val store = remember { ScheduledTaskStore(context) }

    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val assistant = settings.getCurrentAssistant()

    val original = remember(taskId) { taskId?.let { store.get(it) } }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var prompt by remember { mutableStateOf(original?.prompt.orEmpty()) }
    var hour by remember { mutableStateOf(original?.hour ?: 8) }
    var minute by remember { mutableStateOf(original?.minute ?: 0) }
    var repeat by remember { mutableStateOf(original?.repeat ?: ScheduledTask.Repeat.DAILY) }
    var daysOfWeek by remember { mutableStateOf(original?.daysOfWeek ?: emptySet()) }
    var onceDate by remember { mutableStateOf(original?.date) }
    var startDate by remember { mutableStateOf(original?.startDate) }
    var endDate by remember { mutableStateOf(original?.endDate) }
    var quietStart by remember { mutableStateOf(original?.quietStart) }
    var quietEnd by remember { mutableStateOf(original?.quietEnd) }
    var enabled by remember { mutableStateOf(original?.enabled ?: true) }

    var showTimePicker by remember { mutableStateOf(false) }
    var showRepeatSheet by remember { mutableStateOf(false) }
    var showQuietPicker by remember { mutableStateOf<Boolean?>(null) } // true=开始 false=结束
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var showOnceDatePicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun save() {
        if (prompt.isBlank()) {
            android.widget.Toast
                .makeText(context, "任务内容不能为空", android.widget.Toast.LENGTH_SHORT)
                .show()
            return
        }
        val finalName = name.trim().ifBlank { "未命名任务" }
        scope.launch {
            val conversationId = original?.conversationId ?: withContext(Dispatchers.IO) {
                val id = Uuid.random()
                val conversation = Conversation.ofId(id = id, assistantId = assistant.id).copy(
                    title = "定时 · $finalName",
                )
                conversationRepository.insertConversation(conversation)
                id.toString()
            }
            val now = java.lang.System.currentTimeMillis()
            val task = ScheduledTask(
                id = original?.id ?: Uuid.random().toString(),
                name = finalName,
                prompt = prompt.trim(),
                hour = hour,
                minute = minute,
                repeat = repeat,
                daysOfWeek = daysOfWeek,
                date = if (repeat == ScheduledTask.Repeat.ONCE) onceDate else null,
                startDate = startDate,
                endDate = endDate,
                quietStart = quietStart,
                quietEnd = quietEnd,
                enabled = enabled,
                assistantId = original?.assistantId ?: assistant.id.toString(),
                conversationId = conversationId,
                createdAt = original?.createdAt ?: now,
                updatedAt = now,
                lastRunAt = original?.lastRunAt,
                lastStatus = original?.lastStatus,
            )
            withContext(Dispatchers.IO) { store.save(task) }
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (original == null) "添加任务" else "编辑任务") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(HugeIcons.ArrowLeft01, contentDescription = "返回")
                    }
                },
                actions = {
                    if (original != null) {
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(HugeIcons.Delete01, contentDescription = "删除")
                        }
                    }
                    IconButton(onClick = { save() }) {
                        Icon(HugeIcons.CheckmarkCircle02, contentDescription = "保存")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("任务名称") },
                placeholder = { Text("晨间简报") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("任务内容") },
                placeholder = { Text("希望助手为你完成什么？") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            SectionLabel("执行任务")
            ListItem(
                headlineContent = { Text("执行助手") },
                supportingContent = { Text("${assistant.name}（继承当前会话的助手与模型）") },
            )

            SectionLabel("执行时间")
            ListItem(
                headlineContent = { Text("执行时间") },
                supportingContent = { Text(String.format("%02d:%02d", hour, minute)) },
                modifier = Modifier.clickable { showTimePicker = true },
            )
            ListItem(
                headlineContent = { Text("重复") },
                supportingContent = {
                    Text(
                        when (repeat) {
                            ScheduledTask.Repeat.DAILY -> "每天"
                            ScheduledTask.Repeat.WEEKLY -> "每周"
                            ScheduledTask.Repeat.ONCE -> onceDate ?: "仅一次（未选日期）"
                        }
                    )
                },
                modifier = Modifier.clickable { showRepeatSheet = true },
            )

            if (repeat == ScheduledTask.Repeat.WEEKLY) {
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (1..7).forEach { day ->
                        FilterChip(
                            selected = day in daysOfWeek,
                            onClick = {
                                daysOfWeek = if (day in daysOfWeek) daysOfWeek - day else daysOfWeek + day
                            },
                            label = { Text(ScheduledTaskSchedule.weekdayName(day)?.removePrefix("周") ?: "") },
                        )
                    }
                }
            }

            SectionLabel("活动时段")
            ListItem(
                headlineContent = { Text("开始日期") },
                supportingContent = { Text(startDate ?: "不限") },
                modifier = Modifier.clickable { showStartDatePicker = true },
            )
            ListItem(
                headlineContent = { Text("结束日期") },
                supportingContent = { Text(endDate ?: "不限") },
                modifier = Modifier.clickable { showEndDatePicker = true },
            )
            Text(
                text = "仅在此日期范围内执行，包含结束当天。未设置不作限制。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            SectionLabel("不打扰时段")
            ListItem(
                headlineContent = { Text("开始") },
                supportingContent = { Text(quietStart ?: "未设置") },
                modifier = Modifier.clickable { showQuietPicker = true },
            )
            ListItem(
                headlineContent = { Text("结束") },
                supportingContent = { Text(quietEnd ?: "未设置") },
                modifier = Modifier.clickable { showQuietPicker = false },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { quietStart = null; quietEnd = null }) { Text("清除不打扰时段") }
            }
            Text(
                text = "落在不打扰时段的那一次会直接跳过、不补跑。支持跨零点，例如 23:00 – 07:00。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            ListItem(
                headlineContent = { Text("启用任务") },
                supportingContent = {
                    Text("结果保存在会话「定时 · ${name.ifBlank { "未命名任务" }}」中，完成会发通知。单次最多运行 10 分钟；需要用户确认工具时会停在等待确认。")
                },
                trailingContent = { Switch(checked = enabled, onCheckedChange = { enabled = it }) },
            )
        }
    }

    if (showTimePicker) {
        val state = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    hour = state.hour
                    minute = state.minute
                    showTimePicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showTimePicker = false }) { Text("取消") } },
            text = { TimePicker(state = state) },
        )
    }

    if (showRepeatSheet) {
        AlertDialog(
            onDismissRequest = { showRepeatSheet = false },
            confirmButton = { TextButton(onClick = { showRepeatSheet = false }) { Text("完成") } },
            title = { Text("重复") },
            text = {
                Column {
                    listOf(
                        ScheduledTask.Repeat.DAILY to "每天",
                        ScheduledTask.Repeat.WEEKLY to "每周选几天",
                        ScheduledTask.Repeat.ONCE to "仅一次",
                    ).forEach { (value, label) ->
                        ListItem(
                            headlineContent = { Text(label) },
                            trailingContent = {
                                if (repeat == value) Icon(HugeIcons.CheckmarkCircle02, contentDescription = null)
                            },
                            modifier = Modifier.clickable {
                                repeat = value
                                if (value == ScheduledTask.Repeat.ONCE) showOnceDatePicker = true
                                showRepeatSheet = false
                            },
                        )
                    }
                }
            },
        )
    }

    if (showStartDatePicker) {
        DatePickerDialogEx(
            onDismiss = { showStartDatePicker = false },
            onPick = { date -> startDate = date?.let(ScheduledTaskSchedule::formatDate); showStartDatePicker = false },
        )
    }
    if (showEndDatePicker) {
        DatePickerDialogEx(
            onDismiss = { showEndDatePicker = false },
            onPick = { date -> endDate = date?.let(ScheduledTaskSchedule::formatDate); showEndDatePicker = false },
        )
    }
    if (showOnceDatePicker) {
        DatePickerDialogEx(
            onDismiss = { showOnceDatePicker = false },
            onPick = { date -> onceDate = date?.let(ScheduledTaskSchedule::formatDate); showOnceDatePicker = false },
        )
    }

    val quietTarget = showQuietPicker
    if (quietTarget != null) {
        val initial = ScheduledTaskSchedule.parseTime(if (quietTarget) quietStart else quietEnd)
            ?: java.time.LocalTime.of(if (quietTarget) 23 else 7, 0)
        val state = rememberTimePickerState(
            initialHour = initial.hour,
            initialMinute = initial.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showQuietPicker = null },
            confirmButton = {
                TextButton(onClick = {
                    val text = String.format("%02d:%02d", state.hour, state.minute)
                    if (quietTarget) quietStart = text else quietEnd = text
                    showQuietPicker = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showQuietPicker = null }) { Text("取消") } },
            text = { TimePicker(state = state) },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除任务") },
            text = { Text("「${original?.name ?: ""}」将被删除，已经生成的聊天记录会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    original?.let { store.delete(it.id) }
                    showDeleteConfirm = false
                    onBack()
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerDialogEx(
    onDismiss: () -> Unit,
    onPick: (LocalDate?) -> Unit,
) {
    val state = rememberDatePickerState()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val millis = state.selectedDateMillis
                onPick(
                    millis?.let {
                        Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                )
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) {
        DatePicker(state = state)
    }
}


