package me.rerere.rikkahub.ui.components.message

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.components.ui.toComposeColor
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import me.rerere.rikkahub.ui.context.LocalTTSState
import me.rerere.rikkahub.voice.Waves

internal object VoiceOutput {
    var owner by mutableStateOf<String?>(null)
    var stop:(()->Unit)?=null
    fun take(id:String){stop?.invoke();stop=null;owner=id}
}

@Composable internal fun VoiceRow(user:Boolean,ms:Long,text:String,playing:Boolean,estimate:Boolean=false,play:()->Unit){
    val d=LocalDisplaySettings.current
    val color=if(user) d.userBubbleColor?.toComposeColor() ?: MaterialTheme.colorScheme.secondaryContainer else d.assistantBubbleColor?.toComposeColor() ?: MaterialTheme.colorScheme.surfaceContainerHigh
    val image=if(user)d.userBubbleImagePath else d.assistantBubbleImagePath
    val seconds=((ms+500)/1000).coerceAtLeast(1)
    var expanded by remember(text){mutableStateOf(true)}
    @Composable fun frame(action:()->Unit,body:@Composable ()->Unit){
        if(user || d.showAssistantBubble) BubbleSurface(image,d.bubbleCornerRadius.dp,color,d.bubbleImageOverlayEnabled,1f-d.chatBubbleTransparency/100f,action,body)
        else Box(Modifier.clickable(onClick=action).padding(8.dp)){body()}
    }
    Column(horizontalAlignment=if(user) Alignment.End else Alignment.Start,verticalArrangement=Arrangement.spacedBy(4.dp)){
        frame(play){
            Row(Modifier.width((69+seconds.coerceAtMost(21).toInt()*8).dp).heightIn(min=30.dp).padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp,if(user)Alignment.End else Alignment.Start)){
                if(!user) Waves(false,playing)
                Text(if(ms<=0) "播放" else (if(estimate)"约" else "")+"$seconds″",style=MaterialTheme.typography.bodyMedium)
                if(user) Waves(true,playing)
            }
        }
        if(text.isNotBlank()){
            if(expanded)frame({expanded=false}){SelectionText(text)}
            else Text("转文字",Modifier.clickable {expanded=true}.padding(6.dp),style=MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable private fun SelectionText(text:String){androidx.compose.foundation.text.selection.SelectionContainer {Text(text,style=MaterialTheme.typography.bodyMedium)}}

@Composable internal fun VoiceMessageBubble(voiceMessage:UIMessagePart.VoiceMessage,isUser:Boolean){
    AudioPlayerBubble(voiceMessage.url,isUser,voiceMessage.duration,voiceMessage.transcript)
}

@Composable internal fun AudioPlayerBubble(url:String,isUser:Boolean=false,duration:Long=0,text:String=""){
    val c=LocalContext.current
    val tts=LocalTTSState.current
    var player by remember(url){mutableStateOf<MediaPlayer?>(null)}
    var ms by remember(url){mutableLongStateOf(duration)}
    val token=remember(url){java.util.UUID.randomUUID().toString()}
    fun release(){
        player?.release();player=null
        if(VoiceOutput.owner==token){VoiceOutput.stop=null;VoiceOutput.owner=null}
    }
    fun failed(){release();android.widget.Toast.makeText(c,"语音暂时无法播放，请检查原文件",0).show()}
    DisposableEffect(url){onDispose {release()}}
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE){release()}
    VoiceRow(isUser,ms,text,player!=null){
        if(player!=null) release() else try {
            VoiceOutput.take(token);tts.stop();VoiceOutput.stop={release()}
            val mp=MediaPlayer();player=mp
            if(url.startsWith("content:")||url.startsWith("file:"))mp.setDataSource(c,Uri.parse(url)) else mp.setDataSource(url)
            mp.setOnPreparedListener {if(player===it){ms=it.duration.toLong();it.start()}}
            mp.setOnCompletionListener {if(player===it)release()}
            mp.setOnErrorListener {p,_,_->if(player===p)failed();true}
            mp.prepareAsync()
        }catch(_:Exception){failed()}
    }
}
