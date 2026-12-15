import me.rerere.rikkahub.voice.*
import java.io.File
import javax.sound.sampled.*
import java.nio.*
fun main(args:Array<String>){
    for(name in args){
        val src=AudioSystem.getAudioInputStream(File(name))
        val data=AudioSystem.getAudioInputStream(AudioFormat(16000f,16,1,true,false),src).readBytes()
        val p=ShortArray(data.size/2);ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(p)
        val extra=System.getenv("BASIC")==null
        val result=Timeline.render(p,p.size,File("."),true,true,File("ced").takeIf{extra},File("silero.onnx").takeIf{extra}){}
        println("$name: "+result)
        check("撒娇" !in result)
    }
}
