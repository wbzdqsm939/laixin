package me.rerere.rikkahub.service

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode

/** A generation owns exactly its reply, never its input prefix or later history. */
internal fun Conversation.applyReply(
    prompt: List<UIMessage>, snapshot: List<UIMessage>, regenerate: Boolean,
): Conversation {
    require(prompt.isNotEmpty())
    val resume = prompt.last().role == MessageRole.ASSISTANT
    require(!regenerate || !resume) { "上文不是用户输入，未改写旧回复" }
    val index = prompt.size - if (resume) 1 else 0
    if (snapshot.size == index) return this // usage before the first output token
    check(snapshot.size == index + 1 && index <= messageNodes.size) { "回复位置已改变，未覆盖原文" }
    if (index > 0) {
        val last = prompt[index - 1].id
        check(snapshot[index - 1].id == last && messageNodes[index - 1].currentMessage.id == last) {
            "输入已切换分支，未覆盖原文"
        }
    }
    val reply = snapshot.last()
    check(reply.role == MessageRole.ASSISTANT) { "没有可保存的助手回复" }
    if (resume) check(prompt.last().id == reply.id)
    val node = messageNodes.getOrNull(index)
    if (node == null) {
        check(atEnd && !resume) { "不能在历史中间追加回复" }
        return copy(messageNodes = messageNodes + reply.toMessageNode())
    }
    check(node.role == MessageRole.ASSISTANT)
    val updated = if (node.currentMessage.id == reply.id) {
        if (node.currentMessage == reply) return this
        node.copy(messages = node.messages.toMutableList().also { it[node.selectIndex] = reply })
    } else {
        check(regenerate && node.messages.none { it.id == reply.id }) { "回复分支已改变，原记录未修改" }
        node.copy(messages = node.messages + reply, selectIndex = node.messages.size)
    }
    return copy(messageNodes = messageNodes.toMutableList().also { it[index] = updated })
}
