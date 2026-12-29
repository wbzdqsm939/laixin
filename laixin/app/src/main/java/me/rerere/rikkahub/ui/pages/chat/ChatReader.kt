package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MAX_VIEW
import me.rerere.rikkahub.data.repository.READ_PAGE
import kotlin.uuid.Uuid

internal fun MessageNode.isReadable(): Boolean {
    val m = currentMessage
    val text = m.toText()
    return !(m.role == MessageRole.ASSISTANT && text.trim() == "[SKIP]") &&
        !(m.role == MessageRole.USER && "[主动消息上下文]" in text)
}

/** A read-only viewport. It never calls saveConversation or changes the generation's position. */
internal class ChatReader(
    private val repo: ConversationRepository,
    private val live: StateFlow<Conversation>,
    private val error: (Exception) -> Unit,
) {
    private var page by mutableStateOf<Conversation?>(null)
    var busy by mutableStateOf(false)
        private set
    private var serial = 0L
    val browsing: Boolean get() = page != null
    var active by mutableStateOf(false)
        private set

    fun display(tail: Conversation): Conversation {
        val p = page ?: return tail
        if (p.id != tail.id || p.assistantId != tail.assistantId) return tail
        if (tail.offset >= p.offset + p.messageNodes.size || tail.offset + tail.messageNodes.size <= p.offset) return p
        val rows = p.messageNodes.mapIndexed { i, original ->
            tail.messageNodes.getOrNull(p.offset + i - tail.offset)?.takeIf { it.id == original.id } ?: original
        }
        // If a live response extends the overlapping last page, show it without rebasing a write window.
        val end = p.offset + rows.size
        val liveEnd = tail.offset + tail.messageNodes.size
        val extra = if (p.atEnd && tail.atEnd && p.window?.epoch == tail.window?.epoch &&
            end >= tail.offset && liveEnd > end && liveEnd - p.offset <= MAX_VIEW)
            tail.messageNodes.drop(end - tail.offset) else emptyList()
        return p.copy(messageNodes = rows + extra)
    }

    fun latest(state: LazyListState) {
        ++serial
        page = null
        busy = false
        active = true
        state.requestScrollToItem(live.value.messageNodes.size + 8)
    }

    suspend fun jump(state: LazyListState, key: String, byMessage: Boolean = false) {
        val tail = live.value
        val token = ++serial
        busy = true
        try {
            val at = key.removePrefix("#").toIntOrNull()?.takeIf { key.startsWith('#') }
            val result = when {
                at != null -> repo.windows.page(tail.id, (at - 48).coerceAtLeast(0), focus = at)
                else -> repo.windows.page(tail.id, target = key, byMessage = byMessage)
            }
            if (serial != token) return
            val p = checkNotNull(result) { "原消息已删除或位置已改变" }
            check(p.assistantId == tail.assistantId)
            val index = p.messageNodes.indexOfFirst { when {
                at != null -> false
                byMessage -> it.currentMessage.id.toString() == key
                else -> it.id.toString() == key
            } }.let { if (at == null) it else at - p.offset }
            check(index in p.messageNodes.indices) { "原消息已变化" }
            page = p
            state.requestScrollToItem(p.messageNodes.take(index).count { it.isReadable() })
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (serial == token) error(e) }
        finally { if (serial == token) { busy = false; active = true } }
    }

    suspend fun refresh(state: LazyListState) {
        val old = page ?: return
        if (old.assistantId != live.value.assistantId) { latest(state); return }
        if (old.window?.version == live.value.window?.version || busy) return
        move(state, 0)
    }

    suspend fun move(state: LazyListState, direction: Int) {
        if (!active || busy) return
        val old = page ?: live.value
        if (old.window == null) return
        if (direction < 0 && old.offset == 0 || direction > 0 && old.atEnd) return
        val first = when {
            direction < 0 -> (old.offset - READ_PAGE).coerceAtLeast(0)
            direction > 0 -> minOf(old.offset + minOf(READ_PAGE, old.messageNodes.size / 2),
                (old.totalNodes - MAX_VIEW).coerceAtLeast(0))
            else -> old.offset
        }
        val token = ++serial
        busy = true
        try {
            val focus = when {
                direction < 0 -> old.offset - 1
                direction > 0 -> old.offset + old.messageNodes.size
                else -> old.offset + state.firstVisibleItemIndex
            }
            val next = checkNotNull(repo.windows.page(old.id, first.coerceAtMost(focus), MAX_VIEW, focus = focus))
            if (token != serial) return
            if (next.assistantId != live.value.assistantId || next.messageNodes.isEmpty()) { latest(state); return }
            val previous = old.messageNodes.filter { it.isReadable() }
            val anchor = previous.getOrNull(state.firstVisibleItemIndex)?.id
            val dest = next.messageNodes.asSequence().filter { it.isReadable() }.indexOfFirst { it.id == anchor }
            if (dest >= 0) state.requestScrollToItem(dest, state.firstVisibleItemScrollOffset)
            else if (direction != 0) state.requestScrollToItem(if (direction < 0) next.messageNodes.size else 0)
            page = next
            // Keep only this page. Stable node IDs (not absolute array indices) are the anchors.
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (serial == token) error(e) }
        finally { if (serial == token) busy = false }
    }

    fun favorite(id: Uuid, set: Boolean) {
        val p = page ?: return
        page = p.copy(messageNodes = p.messageNodes.map { if (it.id == id) it.copy(isFavorite = set) else it })
    }
}
