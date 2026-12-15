package me.rerere.rikkahub.voice

import android.content.Context

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*

object Sense {
    private val lock=Mutex()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var job:Job?=null
    private val client by lazy {OkHttpClient.Builder().readTimeout(45,java.util.concurrent.TimeUnit.SECONDS).build()}
    val status=MutableStateFlow("")
    val busy=MutableStateFlow(false)
    private val assets=listOf(Triple("tokens.txt",315894L,"f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),Triple("model.int8.onnx",239233841L,"c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"))
    private val extra=listOf(Triple("class_labels_indices.csv",14675L,"cdd1049833c4b86127c2773ac0d14a2754b6a6d0d1798002ed5c66e699708429"),Triple("model.int8.onnx",6133417L,"73aa22e783115f6a4ae169b36089907e07d0fd44795595eddea9c1bfc74cc945"),Triple("silero.onnx",643854L,"9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"))
    private fun extras(c:Context)=File(c.noBackupFilesDir,"voice-events-v1")
    fun sceneReady(c:Context)=extra.take(2).all{File(extras(c),it.first).length()==it.second}
    fun vadReady(c:Context)=File(extras(c),"silero.onnx").length()==extra.last().second
    private fun root(c:Context)=File(c.noBackupFilesDir,"sense-20240717")
    fun ready(c:Context)=assets.all {File(root(c),it.first).length()==it.second}
    fun prefs(c:Context)=c.getSharedPreferences("sense",0)
    fun cancel(){job?.cancel()}
    fun manage(context:Context,delete:Boolean=false,enhance:Boolean=false){
        if(!busy.compareAndSet(false,true)) return
        val c=context.applicationContext
        job=scope.launch {
            try {lock.withLock {
                val dir=if(enhance)extras(c) else root(c)
                if(delete){check(dir.deleteRecursively());status.value="已删除模型，原有语音仍可播放";return@withLock}
                dir.mkdirs()
                for((name,size,hash) in (if(enhance)extra else assets)){
                    val target=File(dir,name)
                    if(target.length()==size) continue
                    val tmp=File(dir,"$name.part")
                    if(tmp.length()>=size) tmp.delete()
                    if(dir.usableSpace<size-tmp.length()+32000000) error("space")
                    val repo=if(enhance) "k2-fsa/sherpa-onnx-ced-tiny-audio-tagging-2024-04-19" else "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
                    val urls=if(name=="silero.onnx") listOf("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx") else listOf("https://hf-mirror.com/$repo/resolve/main/$name","https://huggingface.co/$repo/resolve/main/$name")
                    for(url in urls) {
                        currentCoroutineContext().ensureActive()
                        try {
                            status.value="正在连接 · $name"
                            val req=Request.Builder().url(url).header("Accept-Encoding","identity")
                            if(tmp.length()>0)req.header("Range","bytes=${tmp.length()}-")
                            client.newCall(req.build()).execute().use { res ->
                                check(res.isSuccessful && res.request.url.isHttps)
                                if(res.code==206)check(res.header("Content-Range")?.startsWith("bytes ${tmp.length()}-")==true)
                                var pos=if(res.code==206)tmp.length() else 0L
                                java.io.FileOutputStream(tmp,pos>0).use { output ->
                                    val buf=ByteArray(65536);val input=checkNotNull(res.body).byteStream()
                                    while(true){currentCoroutineContext().ensureActive();val n=input.read(buf);if(n<0)break;pos+=n;check(pos<=size);output.write(buf,0,n);status.value="下载中 · ${pos*100/size}% · $name"}
                                }
                            }
                            check(tmp.length()==size)
                            status.value="正在校验 $name"
                            val digest=MessageDigest.getInstance("SHA-256")
                            tmp.inputStream().use { input ->val b=ByteArray(131072);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)} }
                            if(digest.digest().joinToString(""){"%02x".format(it)}!=hash){tmp.delete();error("hash")}
                            currentCoroutineContext().ensureActive();check(tmp.renameTo(target));break
                        }catch(e:Exception){currentCoroutineContext().ensureActive();if(url==urls.last())throw e}
                    }
                }
                status.value="模型已就绪"
            }}catch(e:CancellationException){status.value="已暂停，可继续下载"}
            catch(e:Exception){status.value=if(e.message=="space")"存储空间不足" else if(enhance && sceneReady(c))"环境声已就绪，语音分段下载失败，暂用停顿分段" else "下载或校验失败，请检查网络和存储后重试"}
            finally {busy.value=false}
        }
    }
    suspend fun transcribe(c:Context,samples:ShortArray,n:Int)=lock.withLock {
        check(ready(c))
        val options=prefs(c)
        val tone=options.getBoolean("tone",true)
        val detail=tone && options.getBoolean("detail",true)
        val ctx=currentCoroutineContext()
        val scene=extras(c).takeIf {detail && sceneReady(c)}
        val vad=File(extras(c),"silero.onnx").takeIf {detail && vadReady(c)}
        try {
            Timeline.render(samples,n,root(c),detail,tone,scene,vad){ctx.ensureActive()}
        } catch(e:Exception){
            ctx.ensureActive()
            if(scene==null && vad==null)throw e
            status.value="增强分析不可用，本次使用基础识别"
            Timeline.render(samples,n,root(c),detail,tone,null,null){ctx.ensureActive()}
        }
    }
}
