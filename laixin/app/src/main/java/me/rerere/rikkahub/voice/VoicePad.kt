package me.rerere.rikkahub.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import androidx.core.net.toUri

@Composable fun Waves(user:Boolean,active:Boolean,ring:Boolean=false){
    val color=LocalContentColor.current
    var bars by remember {mutableIntStateOf(3)}
    LaunchedEffect(active){bars=3;while(active){delay(260);bars=bars%3+1}}
    Canvas(Modifier.size(if(ring) 25.dp else 23.dp)){
        val r=size.width/2
        if(ring)drawCircle(color,r*.91f,style=Stroke(r*.14f))
        val x=r*(if(user)1.45f else .55f)
        for(i in 1..bars){val radius=r*i*(if(ring).29f else .37f)
            drawArc(color,if(user)143f else -37f,74f,false,Offset(x-radius,r-radius),Size(radius*2,radius*2),style=Stroke(r*.155f,cap=androidx.compose.ui.graphics.StrokeCap.Round))
        }
    }
}

@Composable fun VoicePad(send:(String,Long,String)->Unit){
    val c=LocalContext.current
    val latest by rememberUpdatedState(send)
    val scope=rememberCoroutineScope()
    var job by remember {mutableStateOf<Job?>(null)}
    var status by remember {mutableStateOf("")}
    var cancel by remember {mutableStateOf(false)}
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE){job?.cancel()}
    Box(Modifier.fillMaxWidth().height(56.dp).background(if(cancel)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,MaterialTheme.shapes.medium)
        .semantics {contentDescription="按住说话，松开发送，上滑取消"}
        .pointerInput(Unit){
            awaitEachGesture {
                val down=awaitFirstDown();down.consume()
                if(job?.isActive==true)return@awaitEachGesture
                val held=AtomicBoolean(true)
                cancel=false
                job=scope.launch {
                    var file:File?=null
                    try {
                        status="正在打开麦克风…"
                        val result=withContext(Dispatchers.IO){
                            val pcm=ShortArray(16000*60)
                            val channel=AudioFormat.CHANNEL_IN_MONO
                            val fmt=AudioFormat.ENCODING_PCM_16BIT
                            val rec=AudioRecord(MediaRecorder.AudioSource.MIC,16000,channel,fmt,maxOf(8192,AudioRecord.getMinBufferSize(16000,channel,fmt)))
                            var n=0
                            try {
                                rec.startRecording();check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
                                while(held.get() && n<pcm.size){
                                    ensureActive()
                                    val k=rec.read(pcm,n,minOf(800,pcm.size-n));check(k>0);n+=k
                                    if(n%16000<k || n==k)status="${n/16000}″ · 松开发送，上滑取消"
                                }
                            } finally {runCatching {rec.stop()};rec.release()}
                            if(held.get()) {status="已满 60 秒，松开发送";while(held.get())delay(50)}
                            ensureActive()
                            if(n<6400 || (0 until n).none {kotlin.math.abs(pcm[it].toInt())>90})error("quiet")
                            status="正在本地转写…"
                            val text=Sense.transcribe(c,pcm,n)
                            ensureActive();if(text.isBlank())error("quiet")
                            val dir=File(c.filesDir,"upload").apply {mkdirs()}
                            val target=File.createTempFile("voice-",".wav",dir);file=target
                            target.writeBytes(VoiceText.wav(pcm,n))
                            Triple(target.toUri().toString(),n/16L,text)
                        }
                        ensureActive();latest(result.first,result.second,result.third);file=null
                    }catch(e:CancellationException){throw e}
                    catch(e:Throwable){android.widget.Toast.makeText(c,if(e.message=="quiet")"没有听清，请再说一次" else "录音或转写失败，请检查麦克风权限、模型和存储空间",1).show()}
                    finally {file?.delete();status="";cancel=false}
                }
                var sent=false
                try {
                    while(true){
                        val ev=awaitPointerEvent();val p=ev.changes.firstOrNull {it.id==down.id} ?: break
                        if(p.isConsumed || ev.changes.size>1)break
                        cancel=p.position.y < -24.dp.toPx()
                        p.consume()
                        if(!p.pressed){sent=!cancel;break}
                    }
                }finally{if(!sent)job?.cancel();held.set(false)}
            }
        },contentAlignment=Alignment.Center){Text(if(cancel)"松开取消" else status.ifEmpty {"按住说话"},style=MaterialTheme.typography.titleMedium)}
}
