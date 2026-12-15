package me.rerere.rikkahub.voice

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext

@Composable fun VoiceSettings(){
    val c=LocalContext.current
    val busy by Sense.busy.collectAsState()
    val status by Sense.status.collectAsState()
    var show by remember {mutableStateOf(false)}
    var tone by remember {mutableStateOf(Sense.prefs(c).getBoolean("tone",true))}
    val ready=Sense.ready(c)
    val scene=Sense.sceneReady(c)
    val vad=Sense.vadReady(c)
    OutlinedCard(onClick={show=true},modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(16.dp)){
            Text("语音消息与语气识别",style=MaterialTheme.typography.titleMedium)
            Text(if(busy)status else if(ready)"SenseVoice · 已下载" else "下载离线转写模型 · 约 240 MB")
        }
    }
    if(show) AlertDialog(onDismissRequest={show=false},title={Text("语音消息与语气识别")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("① 下载 SenseVoice Small INT8（约 240 MB），建议使用 Wi-Fi。下载自 HF 镜像或 Hugging Face，完成后校验文件。")
            Text("② 在聊天框加号左侧切换语音键，按住说话，松开发送，上滑取消。每条最长 60 秒。")
            Text("③ 录音保留在本机。转写文本会发送给聊天模型。可点语音条回听，点下方文字收起。")
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("附上语气与声音事件",Modifier.weight(1f));Switch(tone,{tone=it;Sense.prefs(c).edit().putBoolean("tone",it).apply()})}
            if(tone){
                var detail by remember {mutableStateOf(Sense.prefs(c).getBoolean("detail",true))}
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("按时间描述声音变化",Modifier.weight(1f));Switch(detail,{detail=it;Sense.prefs(c).edit().putBoolean("detail",it).apply()})}
                if(detail){
                    Text("识别笑声、呼吸、歌声等，估计音高、强弱、软硬、粗糙感和停顿。描述随转写发送，可能混入背景声音或出现误判。",style=MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("环境声与语音分段 · 可选",style=MaterialTheme.typography.titleSmall)
                    Text("声音分类${if(scene) "已就绪" else "未下载"} · ${if(vad) "语音分段已就绪" else "使用停顿分段"}")
                    Text("约 6.8 MB，含 CED Tiny 与 Silero VAD。由 HF 镜像、Hugging Face 和 GitHub 下载。在本机分析音乐、风声、交通声等，转写会稍慢。",style=MaterialTheme.typography.bodySmall)
                    if(!busy && (!scene || !vad)) OutlinedButton({Sense.manage(c,enhance=true)},enabled=ready){Text(if(ready)"下载或继续增强包" else "请先下载基础模型")}
                    if(!busy && (scene || vad))TextButton({Sense.manage(c,delete=true,enhance=true)}){Text("删除增强包")}
                }
            }
            Text("用户语音统一以【语音】开头。语气设置只影响新录音。",style=MaterialTheme.typography.bodySmall)
            if(status.isNotBlank()) Text(status)
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(!ready || busy) Button({if(busy)Sense.cancel() else Sense.manage(c)}){Text(if(busy)"暂停下载" else "下载或继续")}
            if(!busy) TextButton({Sense.manage(c,true)}){Text(if(ready)"删除基础模型" else "清理未完成的下载")}
        }
    },confirmButton={TextButton({show=false}){Text("完成")}})
}
