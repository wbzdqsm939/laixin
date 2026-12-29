package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Conversation
import kotlin.uuid.Uuid

internal data class PreviewHit(val id: Uuid, val message: String, val at: Int, val date: String,
    val text: String, val user: Boolean, val favorite: Boolean)

/** Only selected branches. The original text is never taken from the truncated FTS snippet. */
internal class ReaderIndex(private val database: AppDatabase) {
    private val db get() = database.openHelper.readableDatabase
    private val projection = """SELECT n.node_index AS pos,n.id AS node,
        json_extract(n.messages,'$['||n.select_index||'].id') AS mid,
        substr(json_extract(n.messages,'$['||n.select_index||'].createdAt'),1,16) AS stamp,
        lower(json_extract(n.messages,'$['||n.select_index||'].role')) AS who,
        coalesce((SELECT group_concat(coalesce(json_extract(p.value,'$.text'),json_extract(p.value,'$.transcript')),
        char(10)) FROM json_each(n.messages,'$['||n.select_index||'].parts') p), '') AS body,
        EXISTS(SELECT 1 FROM favorites WHERE ref_key='node:'||n.conversation_id||':'||n.id) AS pin
        FROM message_node n JOIN conversationentity c ON c.id=n.conversation_id
        WHERE n.conversation_id=? AND c.assistant_id=? AND n.node_index>=? AND n.node_index<?"""
    private val visible = "NOT (who='assistant' AND trim(body)='[SKIP]') " +
        "AND NOT (who='user' AND instr(body,'[主动消息上下文]')>0)"
    private fun args(c: Conversation, from: Int, to: Int) = arrayOf<Any>(c.id.toString(), c.assistantId.toString(), from, to)

    suspend fun dates(c: Conversation): Map<String, Int> = withContext(Dispatchers.IO) {
        val sql = "SELECT substr(stamp,1,10),count(*) FROM ($projection) WHERE $visible GROUP BY 1 ORDER BY 1 DESC"
        db.query(sql, args(c, 0, c.totalNodes)).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0) ?: "未知日期", cursor.getInt(1)) }
        }
    }

    suspend fun list(c: Conversation, from: Int = 0, query: String = "", day: String? = null,
        saved: Set<String>? = null, count: Int = 81): List<PreviewHit> = withContext(Dispatchers.IO) {
        val q = query.trim().take(200)
        val condition = when {
            day != null -> " AND substr(stamp,1,10)=?"
            q.isNotEmpty() -> " AND instr(lower(body),lower(?))>0"
            else -> ""
        }
        val sql = "SELECT node,mid,pos,stamp,substr(body,max(1,instr(lower(body),lower(?))-64),320),who,pin " +
            "FROM ($projection) WHERE $visible$condition ORDER BY pos LIMIT ?"
        val hits = ArrayList<PreviewHit>()
        var start = from
        val ctx = currentCoroutineContext()
        while (start < c.totalNodes && hits.size < count) {
            ctx.ensureActive()
            val stop = if (saved == null) c.totalNodes else minOf(c.totalNodes, start + 1024)
            val bind = buildList<Any> {
                add(q); addAll(args(c, start, stop))
                if (day != null) add(day) else if (q.isNotEmpty()) add(q)
                add(if (saved == null) count else 1024)
            }
            db.query(sql, bind.toTypedArray()).use { cursor ->
                while (cursor.moveToNext() && hits.size < count) {
                    val pin = cursor.getInt(6) == 1
                    val id = cursor.getString(1)
                    if (saved != null && !pin && id !in saved) continue
                    hits.add(PreviewHit(Uuid.parse(cursor.getString(0)), id, cursor.getInt(2),
                        cursor.getString(3).orEmpty(), cursor.getString(4).orEmpty(), cursor.getString(5) == "user", pin))
                }
            }
            start = stop
        }
        hits
    }

    suspend fun dayKeys(c: Conversation, day: String): Set<String> = withContext(Dispatchers.IO) {
        val sql = "SELECT mid FROM ($projection) WHERE $visible AND substr(stamp,1,10)=?"
        db.query(sql, args(c, 0, c.totalNodes) + day).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    }
}
