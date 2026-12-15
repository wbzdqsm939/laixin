/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.setting

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.*
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.service.*
import me.rerere.rikkahub.service.KeepAliveService
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.RiskConfirmDialog
import me.rerere.rikkahub.ui.context.LocalNavController
import org.koin.androidx.compose.koinViewModel

@Composable
private fun Section(title: String, body: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            body()
        }
    }
}

@Composable
private fun Option(label: String, hint: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, change)
    }
}

@Composable
private fun PairEditor(title: String, labels: Pair<String,String>, values: Pair<Int,Int>, ranges: Pair<IntRange,IntRange>,
                       ordered: Boolean = false, save: (Int, Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(title) }
    if (!open) return
    var a by remember { mutableStateOf(values.first.toString()) }
    var b by remember { mutableStateOf(values.second.toString()) }
    val x = a.toIntOrNull() ?: -1
    val y = b.toIntOrNull() ?: -1
    val valid = x in ranges.first && y in ranges.second && (!ordered || x <= y)
    AlertDialog(onDismissRequest = { open = false }, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(a, { a = it.filter(Char::isDigit).take(5) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text(labels.first) })
            OutlinedTextField(b, { b = it.filter(Char::isDigit).take(5) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text(labels.second) })
            if (!valid) Text("请检查范围和顺序", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton({ save(x, y); open = false }, enabled = valid) { Text("保存") } },
        dismissButton = { TextButton({ open = false }) { Text("取消") } })
}

private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LetterTiming.format)

@Composable
fun SettingProactiveMessagePage(vm: SettingVM = koinViewModel()) {
    val c = LocalContext.current
    val nav = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val s = settings.proactiveMessageSetting
    val owner = LetterSchedule.owner(settings)
    var risk by remember { mutableStateOf("") }
    var editing by remember(owner) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(3000L); now = System.currentTimeMillis() } }
    val state = remember(now, s, owner) { LetterSchedule.status(c, owner) }
    val selected = settings.assistants.firstOrNull { it.id.toString() == owner }
    fun refresh() { now = System.currentTimeMillis() }
    fun system(action: String, packageUri: Boolean = true) {
        val uri = Uri.fromParts("package", c.packageName, null)
        runCatching {
            c.startActivity(Intent(action).apply {
                if (packageUri) data = uri
                if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
            })
        }.onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) } }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("主动消息") }, navigationIcon = { BackButton() }) }) { padding ->
        if (settings.init) return@Scaffold
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(when {
                            !s.enabled && !s.aggressiveModeEnabled -> "主动消息已关闭"
                            owner.isEmpty() -> "请重新选择助手"
                            state.pause > now -> "已暂停至 ${local(state.pause)}"
                            s.aggressiveModeEnabled -> "等待已授权的设备事件"
                            state.next > 0 -> "下次检查  ${local(state.next)}"
                            s.unansweredLimit > 0 && state.unanswered >= s.unansweredLimit -> "等你回复后再联系"
                            else -> "等待新的约定"
                        }, style = MaterialTheme.typography.titleLarge)
                        Text("今日已检查 ${state.checks} / ${s.dailyChecks} 次   ·   连续未回复 ${state.unanswered} 条")
                        if (state.next > 0) Text((if (state.nextId != null) "约定或回访" else "随机联系") + " · ${state.mode}", style = MaterialTheme.typography.bodySmall)
                        if (s.enabled || s.aggressiveModeEnabled) {
                            TextButton({ LetterSchedule.pause(c, settings, if (state.pause > now) 0 else now + 7200000L); refresh() }) {
                                Text(if (state.pause > now) "恢复联系" else "暂停两小时")
                            }
                        }
                    }
                }
            }
            item {
                Section("谁来联系你") {
                    Box {
                        OutlinedButton({ menu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(selected?.name?.ifBlank { "默认助手" }?.let { if (s.assistantId.isBlank()) "$it · 跟随当前" else it } ?: "选择助手")
                        }
                        DropdownMenu(menu, { menu = false }) {
                            settings.assistants.forEach { a ->
                                DropdownMenuItem(text = { Text(a.name.ifBlank { "默认助手" } + " · ${a.id.toString().take(6)}") },
                                    onClick = { vm.proactive(s.copy(assistantId = a.id.toString())); menu = false })
                            }
                        }
                    }
                    Option("启用主动消息", "只使用选中助手的会话。开启后按计划检查，调用模型可能收费。", s.enabled) {
                        if (it) risk = "主动消息" else { vm.proactive(s.copy(enabled = false)); runCatching { FloatingBubbleService.dismiss(c) } }
                    }
                    if (s.enabled) {
                        Option("随机联系", "有合适的话题才发，回复后重新计时。", s.randomEnabled) { vm.proactive(s.copy(randomEnabled = it)) }
                        if (s.randomEnabled) PairEditor("间隔 ${s.minIntervalMinutes} 至 ${s.maxIntervalMinutes} 分钟", "最短 1–43200 分钟" to "最长 1–43200 分钟",
                            s.minIntervalMinutes to s.maxIntervalMinutes, (1..43200) to (1..43200), true) { a, b -> vm.proactive(s.copy(minIntervalMinutes = a, maxIntervalMinutes = b)) }
                        Option("允许助手回访", "支持工具的模型可在聊天中安排、查看或取消本会话的回访，遵守工具审批。关闭会暂停已有回访。", s.allowFollowUp) { vm.proactive(s.copy(allowFollowUp = it)) }
                    }
                }
            }
            if (s.enabled || state.visits.isNotEmpty()) item {
                Section("约定与纪念日") {
                    Text("使用手机当地时间。助手回到原会话跟进，手动约定使用该助手首个置顶或最近的会话。超过一天的旧约定跳过。", style = MaterialTheme.typography.bodySmall)
                    if (state.visits.isEmpty()) Text("还没有约定")
                    state.visits.forEach { visit ->
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(visit.time + " · " + when { visit.fromModel -> if (s.allowFollowUp) "助手回访" else "回访已暂停"; visit.yearly -> "每年"; else -> "一次" }, style = MaterialTheme.typography.labelLarge)
                                Text(visit.note)
                            }
                            TextButton({ runCatching { LetterSchedule.remove(c, settings, visit.id) }; refresh() }) { Text("取消") }
                        }
                    }
                    if (s.enabled && owner.isNotEmpty()) Button({ editing = true; error = "" }) { Text("添加约定") }
                }
            }
            item {
                Section("打扰与费用限制") {
                    PairEditor(if (s.quietStart == s.quietEnd) "安静时段已关闭" else "安静时段  ${s.quietStart} 时至 ${s.quietEnd} 时",
                        "开始小时 0–23" to "结束小时 0–23，填相同值关闭", s.quietStart to s.quietEnd, (0..23) to (0..23)) { a, b -> vm.proactive(s.copy(quietStart = a, quietEnd = b)) }
                    PairEditor("每天 ${s.dailyChecks} 次 · 未回复上限 ${s.unansweredLimit}", "每天检查 1–100 次" to "未回复 0–20 条，0 不限制", s.dailyChecks to s.unansweredLimit,
                        (1..100) to (0..20)) { a, b -> vm.proactive(s.copy(dailyChecks = a, unansweredLimit = b)) }
                    Text("安静时段和每日上限会顺延计划。达到未回复上限后，只检查你手动添加的约定。跳过和失败也计次，一次检查可能有多次模型请求。", style = MaterialTheme.typography.bodySmall)
                    Option("通知隐藏正文", "仅显示发件人和来信提示。", s.hidePreview) { vm.proactive(s.copy(hidePreview = it)) }
                    Option("悬浮球", "需允许显示在其他应用上层。", s.floatingBubbleEnabled) {
                        if (it && !Settings.canDrawOverlays(c)) system(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        else { vm.proactive(s.copy(floatingBubbleEnabled = it)); if (!it) runCatching { FloatingBubbleService.dismiss(c) } }
                    }
                    Option("允许主动打开会话", "仅在两小时未回复后允许助手请求，系统仍可能拒绝。", s.allowForceJump) { vm.proactive(s.copy(allowForceJump = it, jumpIdleThresholdMinutes = 120)) }
                }
            }
            item {
                Section("额外授权") {
                    Option("附带设备信息", "可向聊天模型提供系统工具中已允许的位置、应用使用、通知和电量。", s.allowDeviceContext) { vm.proactive(s.copy(allowDeviceContext = it)) }
                    Option("允许后台工具", "仅限定时任务权限设为自动且无需确认的工具。全局强制确认时不可用。", s.backgroundTools) { vm.proactive(s.copy(backgroundTools = it)) }
                    Option("设备事件模式", "替代定时联系。可将应用切换、亮屏和锁屏事件发送给模型，需要使用情况权限。", s.aggressiveModeEnabled) {
                        if (it) risk = "设备事件模式" else { vm.proactive(s.copy(aggressiveModeEnabled = false)); DeviceEventAiTriggerService.stop(c) }
                    }
                    if (s.aggressiveModeEnabled) {
                        PairEditor("最小间隔 ${s.aggressiveMinIntervalSeconds} 秒 · 等待 ${s.aggressiveDebounceSeconds} 秒", "间隔 1–86400 秒" to "等待 1–3600 秒",
                            s.aggressiveMinIntervalSeconds to s.aggressiveDebounceSeconds, (1..86400) to (1..3600)) { a, b -> vm.proactive(s.copy(aggressiveMinIntervalSeconds = a, aggressiveDebounceSeconds = b)) }
                        TextButton({ system(Settings.ACTION_USAGE_ACCESS_SETTINGS, false) }) { Text("使用情况访问设置") }
                    }
                }
            }
            item {
                Section("后台诊断") {
                    val running = remember(now) { KeepAliveService.isRunning(c) }
                    Text(if (running) "保活服务正在运行" else if (settings.keepAliveEnabled) "已开启保活，当前未检测到服务" else "常驻保活已关闭")
                    val last = remember(now) { KeepAliveService.lastStatus(c) }
                    if (last.isNotBlank()) Text(last, style = MaterialTheme.typography.bodySmall)
                    Text("系统可能推迟闹钟或限制保活。强行停止后请重新打开来信。", style = MaterialTheme.typography.bodySmall)
                    TextButton({ nav.navigate(Screen.SettingSystemTools) }) { Text("打开系统工具与保活设置") }
                    TextButton({ system(Settings.ACTION_APP_NOTIFICATION_SETTINGS, false) }) { Text(if (KeepAliveService.canNotify(c)) "通知已允许" else "请开启通知") }
                    if (Build.VERSION.SDK_INT >= 31) TextButton({ system(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) }) {
                        Text(if (ProactiveMessageWorker.canScheduleExactAlarms(c)) "精确闹钟已允许" else "精确闹钟受限，检查授权")
                    }
                    TextButton({ system(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false) }) {
                        Text(if (ProactiveMessageWorker.isIgnoringBatteryOptimizations(c)) "不受电池优化限制" else "检查电池优化")
                    }
                    if (s.enabled) OutlinedButton({ LetterSchedule.refresh(c, settings, rearm = true); refresh() }) { Text("重新安排当前计划") }
                    if (state.history.isEmpty()) Text("还没有执行记录")
                    state.history.forEach { line -> Text(line, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    if (risk.isNotBlank()) RiskConfirmDialog(title = "开启$risk", message = "使用选定助手和最近聊天内容，可能产生 API 费用。设备事件模式会发送设备活动并暂停定时联系。可随时关闭。", onConfirm = {
        val event = risk == "设备事件模式"
        vm.proactive(s.copy(enabled = !event, aggressiveModeEnabled = event, assistantId = owner))
        if (event) runCatching { c.startForegroundService(Intent(c, DeviceEventAiTriggerService::class.java)) }
            .onFailure { LetterSchedule.note(c, "设备事件服务启动受限") }
        else DeviceEventAiTriggerService.stop(c)
        risk = ""
    }, onDismiss = { risk = "" })
    if (editing) {
        var time by remember { mutableStateOf(LocalDateTime.now().plusHours(1).withSecond(0).withNano(0)) }
        var note by remember { mutableStateOf("") }
        var yearly by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("添加约定") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(selected?.name?.ifBlank { "默认助手" }.orEmpty())
                OutlinedButton({ DatePickerDialog(c, { _, y, m, d -> time = LocalDateTime.of(LocalDate.of(y, m + 1, d), time.toLocalTime()) }, time.year, time.monthValue - 1, time.dayOfMonth).show() }) { Text(time.toLocalDate().toString()) }
                OutlinedButton({ TimePickerDialog(c, { _, h, m -> time = time.withHour(h).withMinute(m) }, time.hour, time.minute, true).show() }) { Text(time.toLocalTime().toString()) }
                OutlinedTextField(note, { note = it.take(160) }, label = { Text("到时想聊什么") })
                Option("每年重复", "例如生日、纪念日。", yearly) { yearly = it }
                Text("到时助手会判断是否适合发消息，重要日程请另设闹钟。", style = MaterialTheme.typography.bodySmall)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = { TextButton({
            runCatching { LetterSchedule.add(c, settings, Visit(Uuid.random().toString(), owner, time.format(LetterTiming.format), note.trim(), yearly)) }
                .onSuccess { editing = false; refresh() }.onFailure { error = it.message.orEmpty() }
        }, enabled = note.isNotBlank()) { Text("保存") } }, dismissButton = { TextButton({ editing = false }) { Text("取消") } })
    }
}
