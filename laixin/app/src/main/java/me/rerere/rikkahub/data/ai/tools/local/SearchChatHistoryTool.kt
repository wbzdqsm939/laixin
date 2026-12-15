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

/** 从 messages JSON 里截出关键词前后的上下文，去掉 JSON 转义噪音。 */
private fun snippetOf(rawText: String, keyword: String): String {
    val lowered = rawText.lowercase()
    val idx = lowered.indexOf(keyword.lowercase())
    if (idx < 0) return rawText.take(120)
    val start = (idx - 60).coerceAtLeast(0)
    val end = (idx + keyword.length + 60).coerceAtMost(rawText.length)
    return rawText.substring(start, end)
        .replace("\\n", " ")
        .replace("\\\"", "\"")
        .replace("\\", "")
        .replace(Regex("\\s+"), " ")
        .trim()
}

fun searchChatHistoryTool(db: AppDatabase): Tool = Tool(
    name = "search_chat_history",
    description = """
        Search the user's own chat history stored in this app (all conversations on this device).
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
                val titles = db.conversationDao().getAllIdAndTitle()
                val order = titles.mapIndexed { index, row -> row.id to index }.toMap()
                val total = db.messageNodeDao().countNodesByText(query)
                val refs = db.messageNodeDao().searchNodeRefsByText(query, limit * 20)
                    .sortedWith(
                        compareBy(
                            { order[it.conversationId] ?: Int.MAX_VALUE },
                            { it.nodeIndex },
                        )
                    )

                // 逐条取消息正文，单条过大时跳过，不让整次搜索失败
                val picked = mutableListOf<Triple<me.rerere.rikkahub.data.db.entity.MessageNodeRefRow, String, String>>()
                val perConversation = mutableMapOf<String, Int>()
                for (ref in refs) {
                    if (picked.size >= limit) break
                    val used = perConversation[ref.conversationId] ?: 0
                    if (used >= MAX_PER_CONVERSATION) continue
                    val raw = runCatching {
                        db.messageNodeDao().getNodesByIds(listOf(ref.id)).firstOrNull()?.messages
                    }.getOrNull() ?: continue
                    perConversation[ref.conversationId] = used + 1
                    picked.add(Triple(ref, raw, snippetOf(raw, query)))
                }

                val titleById = titles.associate { it.id to (it.title ?: "未命名会话") }
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("success", true)
                    put("hits", total)
                    put("shown", picked.size)
                    put("meta", "共命中 $total 条，当前显示 ${picked.size} 条")
                    put("results", buildJsonArray {
                        picked.forEach { (ref, _, snippet) ->
                            add(buildJsonObject {
                                put("conversation_title", titleById[ref.conversationId] ?: "未命名会话")
                                put("conversation_id", ref.conversationId)
                                put("message_index", ref.nodeIndex)
                                put("snippet", snippet)
                            })
                        }
                    })
                }.toString()))
            } catch (e: Exception) {
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("success", false)
                    put("error", e.message ?: "search failed")
                }.toString()))
            }
        }
    }
)
