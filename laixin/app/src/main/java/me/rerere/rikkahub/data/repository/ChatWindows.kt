package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.StoredWindow
import me.rerere.rikkahub.data.sync.importer.readSqliteTextInChunks
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

internal const val READ_PAGE = 64
internal const val LIVE_TAIL = 96
internal const val MAX_VIEW = 192

// Bound a contiguous page by serialized bytes as well as row count. One oversized anchor
// is still readable via the chunk path. No sparse holes or skipped offsets are permitted.
internal fun pageSlice(sizes: List<Long>, anchor: Int, maxBytes: Long): IntRange {
    require(anchor in sizes.indices && maxBytes > 0 && sizes.all { it >= 0 })
    var lo = anchor
    var hi = anchor
    var left = maxBytes - sizes[anchor]
    while (left > 0) {
        val a = lo > 0 && sizes[lo - 1] <= left
        val b = hi < sizes.lastIndex && sizes[hi + 1] <= left
        if (!a && !b) break
        if (a && (!b || anchor - lo <= hi - anchor)) left -= sizes[--lo] else left -= sizes[++hi]
    }
    return lo..hi
}

internal class ChatWindows(
    private val database: AppDatabase,
    private val search: MessageFtsManager,
    private val toEntity: (Conversation) -> me.rerere.rikkahub.data.db.entity.ConversationEntity,
    private val fromEntity: (me.rerere.rikkahub.data.db.entity.ConversationEntity, List<MessageNode>) -> Conversation,
) {
    private val db get() = database.openHelper.writableDatabase
    private val dao get() = database.conversationDao()
    internal data class Stamp(val version: String, val epoch: String, val total: Int)

    private fun stamp(chat: String): Stamp {
        db.query("SELECT version,epoch,total FROM inkwell_revision WHERE chat=?", arrayOf(chat)).use {
            if (it.moveToFirst()) {
                val saved = Stamp(it.getString(0), it.getString(1), it.getInt(2))
                // Old clients can still open the same schema. Never trust a cached tail after a restore.
                val end = db.query("SELECT COALESCE(MAX(node_index),-1) FROM message_node WHERE conversation_id=?",
                    arrayOf(chat)).use { row -> check(row.moveToFirst()); row.getInt(0) + 1 }
                if (end == saved.total) return saved
            }
        }
        // Validate historical/imported indices once. Do not invent an order for ambiguous rows.
        val total = db.query("SELECT COUNT(*),MIN(node_index),MAX(node_index),COUNT(DISTINCT node_index) " +
            "FROM message_node WHERE conversation_id=?", arrayOf(chat)).use {
            check(it.moveToFirst())
            val n = it.getInt(0)
            check(n == 0 || (it.getInt(1) == 0 && it.getInt(2) == n - 1 && it.getInt(3) == n)) {
                "消息顺序异常，已保留原始数据，未执行写入"
            }
            n
        }
        return advance(chat, total, null)
    }

    private fun advance(chat: String, total: Int, epoch: String?): Stamp {
        val next = Stamp(Uuid.random().toString(), epoch ?: Uuid.random().toString(), total)
        db.execSQL("INSERT OR REPLACE INTO inkwell_revision(chat,version,epoch,total) VALUES(?,?,?,?)",
            arrayOf<Any>(chat, next.version, next.epoch, total))
        return next
    }

    private fun span(chat: String, first: Int, count: Int, focus: Int, bytes: Long): IntRange {
        if (count < 2) return first until first + count
        val sizes = db.query("SELECT length(CAST(messages AS BLOB)) FROM message_node " +
            "WHERE conversation_id=? AND node_index>=? ORDER BY node_index,id LIMIT ?",
            arrayOf<Any>(chat, first, count)).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getLong(0)) }
        }
        check(sizes.size == count) { "历史范围已变化，请重试" }
        val fit = pageSlice(sizes, focus - first, bytes)
        return first + fit.first..first + fit.last
    }

    private inline fun batches(chat: String, end: Int, process: (Int, List<MessageNode>) -> Unit) {
        var at = 0
        while (at < end) {
            val range = span(chat, at, minOf(READ_PAGE, end - at), at, 6L * 1024 * 1024)
            process(at, read(chat, at, range.last - at + 1))
            at = range.last + 1
        }
    }

    private fun read(chat: String, start: Int, count: Int): List<MessageNode> {
        require(start >= 0 && count in 0..MAX_VIEW)
        if (count == 0) return emptyList()
        // Large JSON never enters CursorWindow as one cell. No OFFSET scan and no unbounded IN list.
        val sql = """SELECT id,node_index,select_index,length(messages),
             CASE WHEN length(CAST(messages AS BLOB))<=262144 THEN messages END,
             EXISTS(SELECT 1 FROM favorites WHERE ref_key='node:' || conversation_id || ':' || message_node.id)
             FROM message_node WHERE conversation_id=? AND node_index>=? ORDER BY node_index,id LIMIT ?"""
        val rows = ArrayList<MessageNode>(count)
        db.query(sql, arrayOf<Any>(chat, start, count)).use { c ->
            while (c.moveToNext()) {
                check(c.getInt(1) == start + rows.size) { "消息顺序异常，读取已停止" }
                val id = c.getString(0)
                val text = if (c.isNull(4)) readSqliteTextInChunks(c.getLong(3)) { at, size ->
                    db.query("SELECT substr(messages,?,?) FROM message_node WHERE id=? AND conversation_id=?",
                        arrayOf<Any>(at, size, id, chat)).use { check(it.moveToFirst()); it.getString(0) }
                } else c.getString(4)
                val parts = JsonInstant.decodeFromString<List<UIMessage>>(text)
                check(c.getInt(2) in parts.indices) { "消息分支异常，原记录未修改" }
                rows.add(MessageNode(Uuid.parse(id), parts, c.getInt(2), c.getInt(5) != 0))
            }
        }
        check(rows.size == count) { "历史读取不完整，请重试" }
        return rows
    }

    private fun position(chat: String, key: String, byMessage: Boolean): Int? {
        val condition = if (byMessage) "EXISTS (SELECT 1 FROM json_each(message_node.messages) j " +
            "WHERE json_extract(j.value,'$.id')=?)" else "id=?"
        return db.query("SELECT node_index FROM message_node WHERE conversation_id=? AND $condition LIMIT 1",
            arrayOf(chat, key)).use { if (it.moveToFirst()) it.getInt(0) else null }
    }

    suspend fun page(
        id: Uuid, start: Int? = null, limit: Int = LIVE_TAIL, target: String? = null,
        byMessage: Boolean = false, before: Int = limit / 2, expected: String? = null,
        focus: Int? = null, bytes: Long = 6L * 1024 * 1024,
    ): Conversation? = database.withTransaction {
        require(limit in 1..MAX_VIEW && before in 0 until limit)
        val chat = id.toString()
        val header = fromEntity(dao.getConversationById(chat) ?: return@withTransaction null, emptyList())
        val rev = stamp(chat)
        check(expected == null || rev.version == expected) { "聊天已变化，请重新读取" }
        val anchor = target?.let { position(chat, it, byMessage) ?: return@withTransaction null }
        val first = if (anchor != null) (anchor - before).coerceIn(0, (rev.total - limit).coerceAtLeast(0))
            else (start ?: (rev.total - limit)).coerceIn(0, rev.total)
        val count = minOf(limit, rev.total - first)
        val centre = anchor ?: focus ?: if (start == null) rev.total - 1 else first
        val range = span(chat, first, count, if (count > 0) centre.coerceIn(first, first + count - 1) else first, bytes)
        val rows = read(chat, range.first, range.last - range.first + 1)
        header.copy(messageNodes = rows, window = StoredWindow(id, range.first, rev.total, rev.version, rev.epoch, rows, header))
    }

    /** No SQLite transaction is held across slow consumers (export, timeline, model requests). */
    suspend fun scan(id: Uuid, through: Int = Int.MAX_VALUE, consume: (Int, MessageNode) -> Unit) {
        var first = 0
        var version: String? = null
        while (first < through) {
            currentCoroutineContext().ensureActive()
            val page = checkNotNull(page(id, first, minOf(READ_PAGE, through - first), expected = version))
            version = page.window!!.version
            page.messageNodes.forEachIndexed { i, node -> consume(first + i, node) }
            first += page.messageNodes.size
            if (page.atEnd) break
        }
    }

    suspend fun ids(id: Uuid, through: Uuid?): List<Uuid> = database.withTransaction {
        val chat = id.toString()
        val end = through?.let { checkNotNull(position(chat, it.toString(), false)) } ?: (stamp(chat).total - 1)
        db.query("SELECT id FROM message_node WHERE conversation_id=? AND node_index<=? ORDER BY node_index",
            arrayOf<Any>(chat, end)).use { rows ->
            buildList { while (rows.moveToNext()) add(Uuid.parse(rows.getString(0))) }.also { check(it.size == end + 1) }
        }
    }

    private fun insert(c: Conversation, position: Int, node: MessageNode) {
        check(node.selectIndex in node.messages.indices)
        db.execSQL("INSERT INTO message_node(id,conversation_id,node_index,messages,select_index) VALUES(?,?,?,?,?)",
            arrayOf<Any>(node.id.toString(), c.id.toString(), position, JsonInstant.encodeToString(node.messages), node.selectIndex))
        search.indexImportedNode(c, node, track = true)
    }

    suspend fun create(c: Conversation) = database.withTransaction {
        require(c.window == null)
        dao.insert(toEntity(c))
        c.messageNodes.forEachIndexed { i, n -> insert(c, i, n) }
        advance(c.id.toString(), c.messageNodes.size, null)
        Unit
    }

    suspend fun commit(c: Conversation, delete: Uuid? = null): Conversation = database.withTransaction {
        val basis = checkNotNull(c.window) { "拒绝没有读取凭据的覆盖写入" }
        val delta = basis.plan(c, delete)
        val chat = c.id.toString()
        val stored = fromEntity(checkNotNull(dao.getConversationById(chat)) { "会话已删除" }, emptyList())
        val before = stamp(chat)
        check(stored.assistantId == basis.header.assistantId) { "会话归属已改变，未覆盖" }
        check(before.version == basis.version && before.total == basis.total) { "会话已更新，未覆盖新记录，请重试" }
        val merged = c.copy(
            newConversation = false,
            isPinned = if (basis.header.isPinned == c.isPinned) stored.isPinned else c.isPinned,
            folderId = if (basis.header.folderId == c.folderId && basis.header.assistantId == c.assistantId)
                stored.folderId else c.folderId,
        )
        dao.update(toEntity(merged))
        if (delete != null) {
            val pos = basis.start + delta.removed
            val key = delete.toString()
            check(position(chat, key, false) == pos)
            search.removeNode(chat, key)
            db.execSQL("DELETE FROM message_node WHERE id=? AND conversation_id=?", arrayOf(key, chat))
            db.execSQL("UPDATE message_node SET node_index=node_index-1 WHERE conversation_id=? AND node_index>?",
                arrayOf<Any>(chat, pos))
            db.execSQL("DELETE FROM favorites WHERE ref_key=?", arrayOf("node:$chat:$key"))
        }
        for (i in delta.changed) {
            val node = c.messageNodes[i]
            val key = node.id.toString()
            val pos = basis.start + i
            if (i >= delta.retained) insert(merged, pos, node) else {
                check(position(chat, key, false) == pos)
                val old = basis.base[if (delta.removed in 0..i) i + 1 else i]
                if (old.messages == node.messages) {
                    db.execSQL("UPDATE message_node SET select_index=? WHERE conversation_id=? AND id=?",
                        arrayOf<Any>(node.selectIndex, chat, key))
                } else {
                    db.execSQL("UPDATE message_node SET messages=?,select_index=? WHERE conversation_id=? AND id=?",
                        arrayOf<Any>(JsonInstant.encodeToString(node.messages), node.selectIndex, chat, key))
                    search.removeNode(chat, key)
                    search.indexImportedNode(merged, node, track = true)
                }
            }
        }
        // Changing an already summarized prefix invalidates its checkpoints, never its original text.
        val invalidate = delete != null || stored.assistantId != c.assistantId || delta.changed.any { i ->
            i < delta.retained && (basis.start + i < before.total - 1 ||
                basis.base[i].currentMessage.id != c.messageNodes[i].currentMessage.id)
        }
        val stamp = advance(chat, c.totalNodes, before.epoch.takeUnless { invalidate })
        val header = merged.copy(messageNodes = emptyList(), window = null)
        merged.copy(window = StoredWindow(c.id, basis.start, stamp.total, stamp.version, stamp.epoch,
            merged.messageNodes, header))
    }

    suspend fun fork(id: Uuid, message: Uuid, copy: (MessageNode) -> MessageNode): Conversation = database.withTransaction {
        val original = checkNotNull(dao.getConversationById(id.toString()))
        val end = checkNotNull(position(id.toString(), message.toString(), true)) + 1
        val fork = Conversation(assistantId = Uuid.parse(original.assistantId), messageNodes = emptyList(),
            customSystemPrompt = original.customSystemPrompt.ifBlank { null })
        dao.insert(toEntity(fork))
        batches(id.toString(), end) { at, rows ->
            currentCoroutineContext().ensureActive()
            rows.forEachIndexed { i, n -> insert(fork, at + i, copy(n)) }
        }
        advance(fork.id.toString(), end, null)
        checkNotNull(page(fork.id))
    }

    suspend fun rebuild(c: Conversation) = database.withTransaction {
        val chat = c.id.toString()
        val n = stamp(chat).total
        db.execSQL("DELETE FROM message_fts WHERE conversation_id=?", arrayOf(chat))
        db.execSQL("DELETE FROM inkwell_search_rows WHERE node IN (SELECT id FROM message_node WHERE conversation_id=?)",
            arrayOf(chat))
        batches(chat, n) { _, rows ->
            currentCoroutineContext().ensureActive()
            rows.forEach { search.indexImportedNode(c, it, track = true) }
        }
    }

    suspend fun delete(id: Uuid, expected: String? = null) = database.withTransaction {
        val chat = id.toString()
        val files = mutableSetOf<android.net.Uri>()
        val header = fromEntity(checkNotNull(dao.getConversationById(chat)), emptyList())
        val before = stamp(chat)
        check(expected == null || before.version == expected) { "聊天已变化，未删除" }
        batches(chat, before.total) { _, rows ->
            currentCoroutineContext().ensureActive()
            files.addAll(header.copy(messageNodes = rows).files)
        }
        db.execSQL("DELETE FROM inkwell_search_rows WHERE node IN (SELECT id FROM message_node WHERE conversation_id=?)",
            arrayOf(chat))
        db.execSQL("DELETE FROM message_fts WHERE conversation_id=?", arrayOf(chat))
        dao.deleteById(chat)
        files.toList()
    }
}
