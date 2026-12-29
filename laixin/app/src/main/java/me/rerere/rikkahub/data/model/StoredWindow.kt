package me.rerere.rikkahub.data.model

import kotlin.uuid.Uuid

/** The immutable read set. Absence from a page is never a delete instruction. */
data class StoredWindow internal constructor(
    val owner: Uuid,
    val start: Int,
    val total: Int,
    val version: String,
    val epoch: String,
    val base: List<MessageNode>,
    val header: Conversation,
) {
    init {
        require(start in 0..total && base.size <= total - start)
        require(header.id == owner && header.window == null && header.messageNodes.isEmpty())
    }

    /** Only explicit, single-node deletes can shrink a window. New nodes belong after the durable tail. */
    internal fun plan(next: Conversation, delete: Uuid? = null): WindowDelta {
        require(next.id == owner && next.window === this)
        val removed = if (delete == null) -1 else base.indexOfFirst { it.id == delete }.also { require(it >= 0) }
        val retained = if (removed < 0) base else base.filterIndexed { i, _ -> i != removed }
        val nodes = next.messageNodes
        require(nodes.size >= retained.size) { "不能把未加载的记录当成删除" }
        require(nodes.size == retained.size || (removed < 0 && start + base.size == total)) { "只能在末尾追加" }
        require(nodes.distinctBy { it.id }.size == nodes.size)
        val changed = nodes.indices.filter { index ->
            val n = nodes[index]
            require(n.selectIndex in n.messages.indices)
            val old = retained.getOrNull(index) ?: return@filter true
            require(n.id == old.id) { "节点顺序已变化，请重新载入" }
            old.selectIndex != n.selectIndex || old.messages != n.messages
        }
        return WindowDelta(removed, retained.size, changed)
    }
}

internal data class WindowDelta(val removed: Int, val retained: Int, val changed: List<Int>)
