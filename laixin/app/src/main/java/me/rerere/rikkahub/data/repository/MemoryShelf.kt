package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.entity.MemoryEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemory
import kotlin.math.ln
import kotlin.math.sqrt

internal val Assistant.memoryScope: String
    get() = if (useGlobalMemory) MemoryRepository.GLOBAL_MEMORY_ID else id.toString()

internal const val DEFAULT_MEMORY_GUIDE = """只在写入记忆时，以第一人称「我」记录。除了用户的信息，也可以记下我自己的想法、观点、决定、承诺和我们共同经历的事情。值得纪念的时刻，多写一点我在对话中表达过的情感、感受、心情的变化和想留住它的原因。不必刻意抒情。尊重事实，不虚构经历，不替用户定义感情，不将推测写成事实。"""

@Serializable
internal data class ProfileField(val name: String, val text: String, val enabled: Boolean = true)

@Serializable
internal data class ShelfOptions(
    val profile: List<ProfileField> = emptyList(),
    val showProfile: Boolean = false,
    val recall: Boolean = true,
    val count: Int = 5,
    val embedding: String = "",
    val write: Boolean = true,
    val pin: Boolean = true,
    val revise: Boolean = true,
    val guide: Boolean = false,
    val instructions: String = DEFAULT_MEMORY_GUIDE,
    val organize: Boolean = false,
    val diary: Boolean = false,
    val model: String = "",
    val interval: Int = 6,
) {
    fun guidance() = if (guide) instructions.ifBlank { DEFAULT_MEMORY_GUIDE }.take(2000) else ""
    fun portrait() = if (!showProfile) "" else profile.filter { it.enabled && it.text.isNotBlank() && it.name.isNotBlank() }
        .joinToString("\n") { "${it.name}：${it.text}" }
}

@Serializable
internal data class ShelfState(
    val options: ShelfOptions = ShelfOptions(),
    val turns: Int = 0,
    val lastTurn: String = "",
    val diaryDate: String = "",
    val status: String = "",
    val updated: Long = 0,
    val recentTurns: List<String> = emptyList(),
    val completed: Map<String, String> = emptyMap(),
)

@Serializable
internal data class PageVersion(
    val text: String,
    val pinned: Boolean = false,
    val locked: Boolean = false,
    val archived: Boolean = false,
    val source: String = "手动添加",
    val at: Long = 0,
    val chat: String = "",
    val author: String = "",
)

@Serializable
internal data class MemoryPage(val now: PageVersion, val history: List<PageVersion> = emptyList()) {
    fun changed(next: PageVersion): MemoryPage = MemoryPage(next, (listOf(now) + history).take(6))
    fun undo(): MemoryPage = MemoryPage(history.first(), history.drop(1))
}

internal data class ShelfEntry(val id: Int, val page: MemoryPage) {
    val now get() = page.now
    fun reference() = AssistantMemory(id, now.text)
}

internal data class ShelfBook(val scope: String, val state: ShelfState, val entries: List<ShelfEntry>) {
    val options get() = state.options
    val active get() = entries.filterNot { it.now.archived }
    fun get(id: Int) = entries.singleOrNull { it.id == id } ?: error("未找到本库的记忆")
    // Editing the text never transfers ownership of a user's pin to the AI.
    fun editContent(entry: ShelfEntry, revision: PageVersion): PageVersion {
        require(options.write) { "此记忆库未允许 AI 写入" }
        require(options.revise) { "此记忆库未允许 AI 修改已有记忆" }
        val old = entry.now
        require(!old.locked) { "这条记忆已锁定，AI 不能修改" }
        require(!old.archived) { "这条记忆已归档，AI 不能修改" }
        val manualPin = old.pinned && !old.source.startsWith("AI")
        return revision.copy(pinned = old.pinned,
            source = if (manualPin) "手动常驻 · ${revision.source}" else revision.source)
    }
    fun canChange(entry: ShelfEntry) = options.write && options.revise && !entry.now.archived && !entry.now.locked &&
        (!entry.now.pinned || (options.pin && entry.now.source.startsWith("AI")))
    fun prompt(related: List<ShelfEntry>): List<AssistantMemory> = buildList {
        options.portrait().takeIf { it.isNotBlank() }?.let { add(AssistantMemory(0, "用户画像（只读）\n$it")) }
        active.filter { it.now.pinned }.forEach { add(it.reference().copy(content = "[常驻] ${it.now.text}")) }
        if (options.recall) related.distinctBy { it.id }.filter { !it.now.pinned && !it.now.archived }
            .take(options.count.coerceIn(1, 12)).forEach { add(it.reference()) }
    }
}

/** Separate Room ownership keys: control documents and fictional diary entries never enter the candidate set. */
internal object ShelfCodec {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val MARKER = "\u001eInkwell:page:1\n"
    fun settingsKey(scope: String) = "ink:options:$scope"
    fun diaryKey(scope: String) = "ink:diary:$scope"
    fun encode(page: MemoryPage) = MARKER + json.encodeToString(MemoryPage.serializer(), page)
    fun entry(row: MemoryEntity): ShelfEntry? {
        val raw = row.content
        if (listOf("[daily_summary]", "[phase_summary]", "[auto_summary]").any(raw::startsWith)) return null
        val page = if (raw.startsWith(MARKER)) {
            runCatching { json.decodeFromString(MemoryPage.serializer(), raw.removePrefix(MARKER)) }.getOrNull() ?: return null
        } else {
            // Old memories were always included. Don't silently change them to recall-only during upgrade.
            MemoryPage(PageVersion(raw, pinned = true, source = "旧版记忆"))
        }
        return ShelfEntry(row.id, page)
    }
}

internal object ShelfRecall {
    private val words = Regex("[a-z0-9_+.#-]+|[\\p{IsHan}]+")
    private val aliases = listOf(
        listOf("蛋糕", "甜点", "千层", "甜品"), listOf("备份", "导入", "恢复", "迁移", "还原"),
        listOf("称呼", "名字", "叫我"), listOf("语音", "音色", "朗读", "转写", "听写"),
        listOf("编译", "打包", "安装包", "构建"), listOf("记忆", "记得", "回忆", "记住"),
        listOf("计划", "约定", "承诺", "答应"), listOf("生日", "出生"), listOf("喜爱", "喜欢", "偏好"),
    )
    private val stop = setOf("我们", "今天", "这个", "那个", "什么", "一个", "可以", "我的", "的是")
    private fun tokens(text: String): Set<String> = buildSet {
        words.findAll(text.lowercase()).forEach { match ->
            val word = match.value
            if (word.first().code < 128) { if (word.length > 1) add(word) }
            else for (i in 1 until word.length) word.substring(i - 1, i + 1).takeUnless { it in stop }?.let { add(it) }
        }
        aliases.forEachIndexed { i, group -> if (group.any(text::contains)) add("~$i") }
    }

    fun query(messages: List<UIMessage>): Pair<String, String> {
        val last = messages.indexOfLast { it.role == MessageRole.USER }
        if (last < 0) return "" to ""
        val before = messages.subList(maxOf(0, last - 4), last).filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .joinToString("\n") { it.toText().takeLast(160) }
        return messages[last].toText().trim().takeLast(600) to before
    }

    fun rank(entries: List<ShelfEntry>, question: String, context: String, limit: Int,
             semantic: Map<Int, Double> = emptyMap()): List<ShelfEntry> {
        if (question.isBlank()) return emptyList()
        val primary = tokens(question)
        val recent = tokens(context)
        val weight = if (question.length <= 2 || listOf("那个", "这个", "它呢", "然后呢", "之前", "上次", "继续", "后来呢", "刚刚").any(question::contains)) 0.55 else 0.12
        val candidates = entries.filter { !it.now.archived && !it.now.pinned }
        val keys = primary + recent
        val freq = mutableMapOf<String, Int>()
        val matches = candidates.map { row ->
            val overlap = tokens(row.now.text.take(5000)).intersect(keys)
            overlap.forEach { freq[it] = 1 + (freq[it] ?: 0) }
            row to overlap
        }
        return matches.mapNotNull { (row, common) ->
            val lexical = common.sumOf { token ->
                val idf = 1.0 + ln((1.0 + matches.size) / (1.0 + freq.getValue(token)))
                idf * (if (token in primary) 1.0 else weight) * (if (token.startsWith("~")) 0.85 else 1.0)
            }
            val sim = semantic[row.id] ?: 0.0
            val exact = question.length >= 2 && row.now.text.contains(question, true)
            if (!exact && sim < 0.42 && (common.isEmpty() || (weight < 0.5 && common.none { it in primary }))) null
            else row to ((if (exact) 3.0 else 0.0) + lexical + sim.coerceAtLeast(0.0) * 6.0)
        }.sortedWith(compareByDescending<Pair<ShelfEntry,Double>> { it.second }.thenByDescending { it.first.id })
            .take(limit.coerceIn(1,12)).map { it.first }
    }

    fun cosine(a: List<Float>, b: List<Float>): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        var x = 0.0; var y = 0.0; var dot = 0.0
        for (i in a.indices) {
            val l = a[i].toDouble(); val r = b[i].toDouble()
            x += l*l; y += r*r; dot += l*r
        }
        return (dot / sqrt(x*y)).takeIf { it.isFinite() } ?: 0.0
    }
}
