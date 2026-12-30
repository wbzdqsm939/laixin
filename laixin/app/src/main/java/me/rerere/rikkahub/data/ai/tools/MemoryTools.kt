/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.memoryScope

internal suspend fun buildMemoryTools(repo: MemoryRepository, assistant: Assistant, chat: String): List<Tool> {
    if (!assistant.enableMemory || !repo.allowed(assistant)) return emptyList()
    val opts = repo.book(assistant.memoryScope).options
    val actions = buildList {
        if (opts.recall) add("search")
        if (opts.write) {
            add("create")
            if (opts.pin) addAll(listOf("pin", "unpin"))
            if (opts.revise) addAll(listOf("edit", "merge", "archive", "delete"))
        }
    }
    if (actions.isEmpty()) return emptyList()
    return listOf(Tool(
        name = "memory_tool",
        description = buildString {
            appendLine("本助手的长期记忆。search 用 content 检索普通记忆。create 用 content 记录值得保留的用户信息、我的决定/承诺或共同经历。")
            if (opts.pin && opts.write) appendLine("可自主选择少量重要内容设为常驻：create 设 pinned=true，或 pin/unpin 加 id。其余按对话召回。")
            appendLine("允许修改时，edit 用 id 和完整 content（1～4000 字符），可更新未锁定的常驻内容，不改变常驻状态。不得取消或归档用户手动常驻。merge 用 id、other_id 和合并后的 content，后者归档。archive/delete 只归档。不得猜测编号、改动画像或锁定项。")
            appendLine("不要重复记录、存储凭证、敏感信息或虚构经历。仅在用户明确要求时展示原文。")
            if (opts.write) append(opts.guidance())
        },
        parameters = {
            InputSchema.Obj(properties = buildJsonObject {
                putJsonObject("action") { put("type", "string"); putJsonArray("enum") { actions.forEach { add(it) } } }
                putJsonObject("content") { put("type", "string") }
                putJsonObject("id") { put("type", "integer") }
                putJsonObject("other_id") { put("type", "integer") }
                if (opts.pin) putJsonObject("pinned") { put("type", "boolean") }
            }, required = listOf("action"))
        },
        execute = { input -> listOf(UIMessagePart.Text(repo.perform(assistant, chat, input.jsonObject).toString())) }
    ))
}
