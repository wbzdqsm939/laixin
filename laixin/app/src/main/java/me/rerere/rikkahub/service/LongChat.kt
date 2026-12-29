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
    fun savePage(c: Context, id: String, epoch: String, start: Int, end: Int, last: UIMessage,
        summary: String, segment: String, manual: Boolean) {
        require(end > start && summary.isNotBlank())
        val root = dir(c, id)
        root.mkdirs()
        val meta = JSONObject().put("count", end).put("start", start).put("epoch", epoch)
            .put("last", last.id.toString()).put("manual", manual).put("date", last.createdAt.toString().take(10))
        write(File(root, "$end.part"), JSONObject(meta.toString()).put("text", segment))
        write(File(root, "latest"), meta.put("summary", summary))
    }

    fun history(c: Context, id: String, epoch: String, total: Int): List<Pair<Int, String>> {
        val marker = latest(c, id) ?: return emptyList()
        if (marker.optString("epoch") != epoch) return emptyList()
        var n = marker.optInt("count")
        return buildList {
            while (n in 1..total) {
                val o = read(File(dir(c,id), "$n.part")) ?: break
                val start = o.optInt("start")
                if (start !in 0 until n || o.optString("epoch") != epoch) break
                add(start to "${o.optString("date")} · 第 ${start + 1}–$n 条\n${o.optString("text")}")
                n = start
            }
        }
    }
}
