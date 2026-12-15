package me.rerere.rikkahub.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

object VoiceText {
    fun marked(text:String):String = if(text.trimStart().startsWith("【语音】")) text.trimStart() else "【语音】" + text.trimStart()
    fun format(raw:String,tag:String,include:Boolean):String {
        val text=raw.replace(Regex("<\\|[^|]*\\|>"),"").trim()
        if(text.isEmpty() || !include) return text
        val label=when(tag.removePrefix("<|").removeSuffix("|>").uppercase()) {
            "HAPPY" -> "开心"
            "SAD" -> "难过"
            "ANGRY" -> "生气"
            "NEUTRAL" -> "平静"
            "SURPRISED" -> "惊讶"
            "FEARFUL" -> "害怕"
            "DISGUSTED" -> "反感"
            else -> return text
        }
        return "$text\n（语气估计：$label）"
    }
    fun wav(samples:ShortArray,n:Int):ByteArray {
        val out=ByteBuffer.allocate(44+n*2).order(ByteOrder.LITTLE_ENDIAN)
        fun ascii(value:String){out.put(value.toByteArray())}
        ascii("RIFF");out.putInt(36+n*2);ascii("WAVEfmt ");out.putInt(16)
        out.putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        ascii("data");out.putInt(n*2);out.asShortBuffer().put(samples,0,n)
        return out.array()
    }
}
