package me.rerere.rikkahub.ui.tide

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.utils.JsonInstant
import org.koin.compose.koinInject
import java.time.Instant
import kotlin.uuid.Uuid

internal data class TideEntry(val chat: Conversation, val text: String, val node: Uuid? = null)

// 只取末尾几条中的可见正文；不读推理、隐式任务提示、其他分支、工具参数及超大附件。
private fun AppDatabase.snippet(chat: String): String {
    val sql = """SELECT CASE WHEN length(CAST(messages AS BLOB)) <= 131072 THEN messages END, select_index
        FROM message_node WHERE conversation_id = ? ORDER BY node_index DESC LIMIT 5"""
    openHelper.readableDatabase.query(sql, arrayOf(chat)).use { rows ->
        while (rows.moveToNext()) {
            if (rows.isNull(0)) return "点击查看消息"
            val msg = runCatching {
                JsonInstant.decodeFromString<List<UIMessage>>(rows.getString(0)).getOrNull(rows.getInt(1))
            }.getOrNull() ?: continue
            if (msg.role != MessageRole.USER && msg.role != MessageRole.ASSISTANT) continue
            val text = msg.parts.filterIsInstance<UIMessagePart.Text>().firstOrNull { it.text.isNotBlank() }?.text
            if (text != null) {
                val line = previewLine(text)
                if (line.isNotBlank()) return line
            } else for (part in msg.parts) when (part) {
                is UIMessagePart.Image -> return "[图片]"
                is UIMessagePart.Document -> return "[文件]"
                is UIMessagePart.Audio, is UIMessagePart.VoiceMessage -> return "[语音]"
                is UIMessagePart.Video -> return "[视频]"
                else -> Unit
            }
        }
    }
    return "继续聊"
}

@Composable
internal fun drawerSnippet(chat: Conversation): String {
    val db = koinInject<AppDatabase>()
    return key(chat.id, chat.updateAt) {
        produceState("", chat.id, chat.updateAt) {
            value = withContext(Dispatchers.IO) {
                runCatching { db.snippet(chat.id.toString()) }.getOrDefault("继续聊")
            }
        }.value
    }
}

private fun AppDatabase.recent(owner: Uuid): List<TideEntry> {
    val sql = """SELECT id, title, update_at FROM conversationentity c WHERE assistant_id = ?
        AND EXISTS (SELECT 1 FROM message_node m WHERE m.conversation_id = c.id)
        ORDER BY update_at DESC, id LIMIT 2"""
    val chats = openHelper.readableDatabase.query(sql, arrayOf(owner.toString())).use { rows ->
        buildList {
            while (rows.moveToNext()) add(Conversation(id = Uuid.parse(rows.getString(0)), assistantId = owner,
                messageNodes = emptyList(), title = rows.getString(1), updateAt = Instant.ofEpochMilli(rows.getLong(2))))
        }
    }
    return chats.map { TideEntry(it, runCatching { snippet(it.id.toString()) }.getOrDefault("继续聊")) }
}

@Composable
internal fun recentEntries(owner: Uuid): List<TideEntry> = key(owner) {
    val db = koinInject<AppDatabase>()
    val stream = remember(db, owner) {
        db.invalidationTracker.createFlow("ConversationEntity", "message_node").conflate()
            .map { db.recent(owner) }.catch { emit(emptyList()) }.flowOn(Dispatchers.IO)
    }
    stream.collectAsStateWithLifecycle(emptyList()).value
}

/** 仅限当前助手；标题按字面匹配，消息取现有全文索引，所有搜索词均作为绑定参数。 */
internal suspend fun tideSearch(db: AppDatabase, owner: Uuid, folder: String?, raw: String): List<TideEntry> =
    withContext(Dispatchers.IO) {
        val word = raw.trim().take(100)
        if (word.isEmpty()) return@withContext emptyList()
        val found = linkedMapOf<Uuid, TideEntry>()
        val limitFolder = if (folder == null) "" else " AND c.folder_id = ?"
        val args = listOfNotNull(owner.toString(), folder, word).toTypedArray()
        fun query(sql: String, text: Boolean) {
            db.openHelper.readableDatabase.query(sql, args).use { rows ->
                while (rows.moveToNext()) {
                    val id = Uuid.parse(rows.getString(0))
                    if (id in found) continue
                    val summary = if (text) previewLine(rows.getString(4)) else "标题匹配"
                    if (summary.isBlank()) continue
                    val chat = Conversation(id = id, assistantId = owner, messageNodes = emptyList(),
                        title = rows.getString(1), updateAt = Instant.ofEpochMilli(rows.getLong(2)))
                    found[id] = TideEntry(chat, summary, if (text) Uuid.parse(rows.getString(3)) else null)
                }
            }
        }
        query("""SELECT c.id, c.title, c.update_at FROM conversationentity c
            WHERE c.assistant_id = ? $limitFolder AND instr(lower(c.title),lower(?)) > 0
            ORDER BY c.update_at DESC LIMIT 50""", false)
        // 索引仍在重建时，标题结果依然可用。
        runCatching {
            query("""SELECT c.id, c.title, c.update_at, f.node_id, simple_snippet(message_fts, 0, '', '', '…', 30)
                FROM message_fts f JOIN conversationentity c ON c.id = f.conversation_id
                WHERE c.assistant_id = ? $limitFolder AND f.text MATCH jieba_query(?)
                AND instr(f.text, '[主动消息上下文]') = 0 AND trim(f.text) != '[SKIP]'
                ORDER BY c.update_at DESC LIMIT 100""", true)
        }
        found.values.sortedByDescending { it.chat.updateAt }.take(50)
    }
