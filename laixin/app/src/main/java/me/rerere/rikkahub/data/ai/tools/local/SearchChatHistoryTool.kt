/*
 * 来信（OrangeChat fork）
 * 「搜索聊天记录」工具：只搜本机 App 内的历史消息，返回少量带上下文的片段。
 * 不把全部历史塞进上下文；结果不带时间字段；同一会话最多 2 条。
 */

package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.AppDatabase

private const val DEFAULT_LIMIT = 5
private const val MAX_PER_CONVERSATION = 2

fun searchChatHistoryTool(db: AppDatabase, assistantId: String?): Tool = Tool(
    name = "search_chat_history",
    description = """
        Search the user's own chat history stored in this app (this assistant only).
        Keyword exact match like WeChat. Returns a few snippets with the conversation title and a
        jump target (conversation id + message index). No time fields. Pass an optional time range
        in the query only if the user asked for one.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("query", buildJsonObject {
                    put("type", "string")
                    put("description", "Keyword to search in chat history")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "How many snippets to return, 3-5, default 5")
                })
            },
            required = listOf("query")
        )
    },
    execute = { args ->
        val query = args.jsonObject["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) {
            listOf(UIMessagePart.Text(buildJsonObject {
                put("success", false)
                put("error", "query is required")
            }.toString()))
        } else {
            val requested = args.jsonObject["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_LIMIT
            val limit = requested.coerceIn(3, 5)
            try {
                val owner = requireNotNull(assistantId)
                // Scope BEFORE limiting matches: other assistants cannot crowd out this assistant's results.
                val titles = mutableMapOf<String, String>()
                val perChat = mutableMapOf<String, Int>()
                val term = query.take(200)
                val picked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    db.openHelper.readableDatabase.query(
                        """WITH selected AS (
                            SELECT n.id AS node, n.conversation_id AS chat, n.node_index AS pos, c.title AS title,
                                c.update_at AS recent,
                                (SELECT group_concat(coalesce(json_extract(p.value,'$.text'),
                                    json_extract(p.value,'$.transcript')),char(10))
                                 FROM json_each(n.messages,'$['||n.select_index||'].parts') p) AS body
                            FROM message_node n JOIN conversationentity c ON c.id=n.conversation_id
                            WHERE c.assistant_id=? AND lower(json_extract(n.messages,'$['||n.select_index||'].role'))
                                IN ('user','assistant'))
                            SELECT node,chat,pos,title,substr(body,max(1,instr(lower(body),lower(?))-60),320)
                            FROM selected WHERE instr(lower(body),lower(?))>0 AND trim(body)!='[SKIP]'
                            AND instr(body,'[主动消息上下文]')=0 ORDER BY recent DESC, pos DESC LIMIT ?""",
                        arrayOf<Any>(owner, term, term, limit * 20)
                    ).use { cursor ->
                        buildList {
                            while (size < limit && cursor.moveToNext()) {
                                val chat = cursor.getString(1)
                                val used = perChat[chat] ?: 0
                                if (used >= MAX_PER_CONVERSATION) continue
                                titles[chat] = cursor.getString(3).ifBlank { "未命名会话" }
                                perChat[chat] = used + 1
                                val ref = me.rerere.rikkahub.data.db.entity.MessageNodeRefRow(
                                    cursor.getString(0), chat, cursor.getInt(2))
                                add(ref to cursor.getString(4))
                            }
                        }
                    }
                }

                listOf(UIMessagePart.Text(buildJsonObject {
                    put("success", true)
                    put("hits", picked.size)
                    put("shown", picked.size)
                    put("meta", "当前助手 · 显示 ${picked.size} 条匹配记录")
                    put("results", buildJsonArray {
                        picked.forEach { (ref, snippet) ->
                            add(buildJsonObject {
                                put("conversation_title", titles[ref.conversationId] ?: "未命名会话")
                                put("conversation_id", ref.conversationId)
                                put("message_index", ref.nodeIndex)
                                put("snippet", snippet)
                            })
                        }
                    })
                }.toString()))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("success", false)
                    put("error", "未能搜索当前助手的聊天记录")
                }.toString()))
            }
        }
    }
)
