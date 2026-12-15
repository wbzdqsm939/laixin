package me.rerere.rikkahub.service

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import me.rerere.ai.ui.UIMessage
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

object LongChat {
    val jump=kotlinx.coroutines.flow.MutableSharedFlow<Pair<String,String>>(extraBufferCapacity=8)
    val categories=listOf("偏好","经历","约定","重要日期","相处习惯","变化")
    private val locks = Array(32) { Mutex() }
    fun lock(id:String) = locks[id.hashCode() and 31]
    private fun dir(c:Context,id:String) = File(c.filesDir,"longChat/$id")
    fun prefs(c:Context,id:String) = c.getSharedPreferences("longPrefs_$id",0)
    fun clear(c:Context,id:String) {
        dir(c,id).deleteRecursively()
        prefs(c,id).edit().clear().apply()
        c.getSharedPreferences("auto_compress_cache",0).edit().remove("summary_$id").remove("count_$id").remove("lastId_$id").apply()
    }
    fun fingerprint(messages:List<UIMessage>,n:Int):String {
        val md = MessageDigest.getInstance("SHA-256")
        for(i in 0 until n) {
            val m = messages[i]
            md.update(m.id.toString().toByteArray())
            md.update(m.summaryAsText().toByteArray())
        }
        return android.util.Base64.encodeToString(md.digest(),2)
    }
    private fun read(f:File) = runCatching { JSONObject(String(AtomicFile(f).readFully(),Charsets.UTF_8)) }.getOrNull()
    fun latest(c:Context,id:String) = read(File(dir(c,id),"latest"))
    private fun write(f:File,o:JSONObject) {
        val a = AtomicFile(f)
        val stream = a.startWrite()
        try { stream.write(o.toString().toByteArray()); stream.fd.sync() }
        catch(t:Throwable) { a.failWrite(stream); throw t }
        a.finishWrite(stream)
        check(read(f)?.toString() == o.toString())
    }
    fun save(c:Context,id:String,ms:List<UIMessage>,start:Int,end:Int,summary:String,segment:String) {
        val root = dir(c,id)
        root.mkdirs()
        val o = JSONObject().put("count",end).put("start",start).put("last",ms[end-1].id.toString())
            .put("hash",fingerprint(ms,end)).put("date",ms[end-1].createdAt.toString().take(10))
        write(File(root,"$end.part"),JSONObject(o.toString()).put("text",segment))
        write(File(root,"latest"),o.put("summary",summary))
    }
    fun history(c:Context,id:String,ms:List<UIMessage>):List<Pair<Int,String>> {
        val root = dir(c,id)
        var n = latest(c,id)?.optInt("count") ?: 0
        val list = mutableListOf<Pair<Int,String>>()
        if(n !in 1..ms.size || latest(c,id)?.optString("hash")!=fingerprint(ms,n)) return emptyList()
        while(n in 1..ms.size) {
            val o = read(File(root,"$n.part")) ?: break
            val start = o.optInt("start")
            if(start !in 0 until n) break
            if(o.optString("last")==ms[n-1].id.toString()) list.add(start to "${o.optString("date")} · 第 ${start+1}–$n 条\n${o.optString("text")}")
            n = start
        }
        return list
    }
}
