package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.service.Recall
import java.time.LocalDate

internal data class SourceLine(val index: Int, val key: String, val date: String, val text: String, val favorite: Boolean)

internal object HistoryTerms {
    private val months = listOf("十二", "十一", "十", "九", "八", "七", "六", "五", "四", "三", "二", "一")
    fun date(input: String, now: LocalDate = LocalDate.now()): String? {
        val s = months.foldIndexed(input) { i, text, name -> text.replace("${name}月", "${12-i}月") }
        if ("昨天" in s) return now.minusDays(1).toString()
        if ("前天" in s) return now.minusDays(2).toString()
        val year = Regex("(20[0-9]{2})").find(s)?.value?.toInt() ?: when {
            "去年" in s -> now.year - 1
            "前年" in s -> now.year - 2
            else -> now.year
        }
        val m = Regex("(?:20[0-9]{2}[-/.年])?(\\d{1,2})(?:月|[-/.])(\\d{1,2})?").find(s)
            ?: return if ("去年" in s || "前年" in s || "${year}年" in s) year.toString() else null
        val month = m.groupValues[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val day = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..31 }
        return "$year-${month.toString().padStart(2,'0')}" + (day?.let { "-${it.toString().padStart(2,'0')}" } ?: "")
    }
    fun keys(query: String, topic: String): List<String> = buildSet {
        val primary = Recall.words(query.takeLast(200)).filterNot { it in setOf("的时", "时候", "记得", "去年", "今年") }
        addAll(primary.filter { it.length > 2 })
        addAll(primary.takeLast(12))
        listOf(listOf("千层","甜点","蛋糕"), listOf("名字","命名","称呼","英文名"),
            listOf("承诺","答应","约定"), listOf("备份","导入","恢复"), listOf("语音","朗读","音色"))
            .filter { group -> group.any { it in query } }.forEach { addAll(it) }
        if (size < 4) addAll(Recall.words(topic.takeLast(100)).toList().takeLast(5))
    }.take(20)
}

internal class Originals(private val database: AppDatabase, private val windows: ChatWindows) {
    suspend fun candidates(c: Conversation, end: Int, query: String, topic: String,
        shared: Set<String>, pins: Boolean): List<SourceLine> = database.withTransaction {
        if (end <= 0 || c.window == null) return@withTransaction emptyList()
        val db = database.openHelper.readableDatabase
        val chat = c.id.toString()
        val owner = database.conversationDao().getConversationById(chat) ?: return@withTransaction emptyList()
        if (owner.assistantId != c.assistantId.toString()) return@withTransaction emptyList()
        val selected = "json_extract(n.messages,'$['||n.select_index||'].id')"
        val hits = linkedSetOf<Int>()
        fun lookup(sql: String, vararg args: Any) {
            db.query(sql, args).use { while (it.moveToNext()) hits.add(it.getInt(0)) }
        }
        val base = "SELECT n.node_index FROM message_node n WHERE n.conversation_id=? AND n.node_index<? AND "
        if (shared.isNotEmpty()) {
            val list = me.rerere.rikkahub.utils.JsonInstant.encodeToString(shared.toList())
            lookup(base + "$selected IN (SELECT value FROM json_each(?)) ORDER BY n.node_index DESC LIMIT 3",
                chat, end, list)
        }
        if (pins) lookup(base + "EXISTS(SELECT 1 FROM favorites WHERE ref_key='node:'||n.conversation_id||':'||n.id) " +
            "ORDER BY n.node_index DESC LIMIT 3", chat, end)
        val date = HistoryTerms.date(query)
        val keys = HistoryTerms.keys(query, topic)
        if (keys.isNotEmpty()) {
            val match = keys.joinToString(" OR ") { "\"$it\"" }
            lookup("SELECT n.node_index FROM message_fts JOIN message_node n ON n.id=message_fts.node_id " +
                "WHERE message_fts MATCH ? AND n.conversation_id=? AND n.node_index<? " +
                "AND message_fts.conversation_id=n.conversation_id AND message_fts.message_id=$selected " +
                "ORDER BY rank LIMIT 20", match, chat, end)
        }
        if (date != null) lookup(base + "json_extract(n.messages,'$['||n.select_index||'].createdAt') LIKE ? " +
            "ORDER BY n.node_index LIMIT 10", chat, end, "$date%")
        hits.take(36).mapNotNull { at ->
            currentCoroutineContext().ensureActive()
            val page = windows.page(c.id, at, 1) ?: return@mapNotNull null
            if (page.window?.epoch != c.window.epoch) return@mapNotNull null
            val n = page.messageNodes.singleOrNull() ?: return@mapNotNull null
            val m = n.currentMessage
            val text = m.toText().trim()
            if (m.role !in listOf(MessageRole.USER, MessageRole.ASSISTANT) || text.isBlank() || text == "[SKIP]" ||
                "[主动消息上下文]" in text) return@mapNotNull null
            val where = keys.map { text.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: 0
            SourceLine(at, m.id.toString(), m.createdAt.toString().take(16),
                "${m.role}：" + text.drop((where - 140).coerceAtLeast(0)).take(460), n.isFavorite)
        }
    }
}
