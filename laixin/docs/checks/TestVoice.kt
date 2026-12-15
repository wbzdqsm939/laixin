import me.rerere.ai.ui.*
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.voice.VoiceText
import me.rerere.rikkahub.data.ai.transformers.*
import kotlinx.coroutines.runBlocking
fun main()=runBlocking {
    val text=VoiceText.format("<|zh|>今天好开心","<|HAPPY|>",true)
    check(text=="今天好开心\n（语气估计：开心）")
    check(VoiceText.format("你好","<|NEUTRAL|>",false)=="你好")
    check(VoiceText.format("你好","UNKNOWN",true)=="你好")
    check(VoiceText.format("<|zh|>","SAD",true).isEmpty())
    val v=UIMessagePart.VoiceMessage(url="file:///sample.wav",duration=1000,transcript=text)
    val msg=UIMessage(role=MessageRole.USER,parts=listOf(v))
    check(msg.summaryAsText()=="[USER]: $text");check(msg.toText()==text)
    val f=sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe");f.isAccessible=true
    val ctx=(f.get(null) as sun.misc.Unsafe).allocateInstance(TransformerContext::class.java) as TransformerContext
    val result=VoiceMessageTransformer.transform(ctx,listOf(msg)).single()
    check((result.parts.single() as UIMessagePart.Text).text=="【语音】$text")
    val fresh=msg.copy(parts=listOf(v.copy(transcript=VoiceText.marked(text))))
    val typed=UIMessage.user("打字")
    val assistant=msg.copy(role=MessageRole.ASSISTANT)
    val plain=msg.copy(parts=listOf(v.copy(transcript="嗯，咚咚")))
    val converted=VoiceMessageTransformer.transform(ctx,listOf(fresh,typed,assistant,plain))
    check(converted[0].toText()==fresh.toText())
    check(converted[1]==typed)
    check(converted[2].toText()==text)
    check(converted[3].toText()=="【语音】嗯，咚咚")
    check(VoiceMessageTransformer.transform(ctx,converted)==converted)
    check(fresh.summaryAsText()=="[USER]: 【语音】$text")
    println("6 additional prefix checks passed")
    check(msg.parts.single()==v)
    java.io.File("/tmp/test241.wav").writeBytes(VoiceText.wav(ShortArray(16000){it.toShort()},16000))
    println("8 voice checks passed")
}
