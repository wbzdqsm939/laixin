package me.rerere.rikkahub.ui.pages.setting

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.scheduledtask.*

@Composable
internal fun TaskAccess() {
    val c=LocalContext.current
    var refresh by remember {mutableIntStateOf(0)}
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { refresh++ }
    val alarm=remember(refresh){android.os.Build.VERSION.SDK_INT<31 || c.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()}
    val notify=remember(refresh){androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled()}
    val uri=android.net.Uri.parse("package:${c.packageName}")
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp)) { Column(Modifier.padding(12.dp)) {
        Text("精确闹钟${if(alarm) "已允许" else "受限"} · 通知${if(notify) "已允许" else "未开启"}")
        Text("后台限制可能导致延迟。排队和等待授权共计最多 10 分钟。",style=MaterialTheme.typography.bodySmall)
        Row {
            if(!alarm) TextButton({runCatching {c.startActivity(Intent("android.settings.REQUEST_SCHEDULE_EXACT_ALARM",uri))}}){Text("精确闹钟")}
            TextButton({runCatching {c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri))}}){Text("应用设置")}
        }
    } }
}
@Composable
internal fun TaskRuns(id:String, enabled:Boolean, rows:List<String>) {
    var open by remember(id){mutableStateOf(false)}
    var confirm by remember(id){mutableStateOf(false)}
    val c=LocalContext.current
    if(rows.isEmpty()) return
    TextButton({open=true},Modifier.padding(start=8.dp)){Text("运行记录 · ${rows.first().substringAfterLast(" · ")}")}
    if(open) AlertDialog(onDismissRequest={open=false},title={Text("最近 60 条状态变化")},text={
        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {items(rows.size){Text(rows[it])}}
    },confirmButton={TextButton({open=false}){Text("关闭")}},dismissButton={TextButton({confirm=true},enabled=enabled){Text("重新执行")}})
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("重新执行一次？")},text={Text("会重新发送任务，可能重复计费。仍遵守不打扰设置。")},confirmButton={TextButton({
        runCatching { androidx.core.content.ContextCompat.startForegroundService(c,Intent(c,ScheduledTaskRunnerService::class.java).putExtra(ScheduledTaskScheduler.EXTRA_TASK_ID,id)) }.onFailure {android.widget.Toast.makeText(c,"无法启动，请检查后台权限",1).show()}
        confirm=false; open=false
    }){Text("执行")}},dismissButton={TextButton({confirm=false}){Text("取消")}})
}
