/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import me.rerere.ai.provider.*
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemory
import kotlin.uuid.Uuid

class MemoryRepository(private val db: AppDatabase, private val store: SettingsStore) {
    companion object {
        const val GLOBAL_MEMORY_ID = "__global__"
    }
    private val dao = db.memoryDao()
    private val codec = ShelfCodec.json
    private val vectors = LinkedHashMap<Triple<String, Int, String>, List<Float>>(128, 0.75f, true)

    private fun List<MemoryEntity>.entries() = mapNotNull(ShelfCodec::entry).sortedByDescending { it.id }
    private fun List<MemoryEntity>.state(): ShelfState = singleOrNull()?.let {
        codec.decodeFromString(ShelfState.serializer(), it.content)
    } ?: ShelfState()

    fun getMemoriesOfAssistantFlow(assistantId: String) = dao.getMemoriesOfAssistantFlow(assistantId)
        .map { rows -> rows.entries().filterNot { it.now.archived }.map { it.reference() } }
    fun getGlobalMemoriesFlow() = getMemoriesOfAssistantFlow(GLOBAL_MEMORY_ID)

    internal fun watch(scope: String) = kotlinx.coroutines.flow.combine(
        dao.getMemoriesOfAssistantFlow(scope), dao.getMemoriesOfAssistantFlow(ShelfCodec.settingsKey(scope))
    ) { pages, state -> ShelfBook(scope, state.state(), pages.entries()) }

    internal fun diaries(scope: String) = dao.getMemoriesOfAssistantFlow(ShelfCodec.diaryKey(scope)).map { it.entries() }

    internal suspend fun book(scope: String) = db.withTransaction {
        ShelfBook(scope, dao.getMemoriesOfAssistant(ShelfCodec.settingsKey(scope)).state(),
            dao.getMemoriesOfAssistant(scope).entries())
    }

    private suspend fun saveState(scope: String, state: ShelfState) {
        val key = ShelfCodec.settingsKey(scope)
        val previous = dao.getMemoriesOfAssistant(key).singleOrNull()
        val data = codec.encodeToString(ShelfState.serializer(), state)
        if (previous == null) dao.insertMemory(MemoryEntity(assistantId = key, content = data))
        else dao.updateMemory(previous.copy(content = data))
    }

    internal suspend fun configure(scope: String, change: (ShelfOptions) -> ShelfOptions) = db.withTransaction {
        val old = dao.getMemoriesOfAssistant(ShelfCodec.settingsKey(scope)).state()
        val next = change(old.options)
        require(next.profile.size <= 40 && next.profile.all { it.name.length <= 48 && it.text.length <= 1200 })
        require(next.instructions.length <= 2000)
        val toggle = next.organize != old.options.organize || next.diary != old.options.diary
        saveState(scope, old.copy(options = next, turns = if (toggle) 0 else old.turns,
            recentTurns = if (toggle) emptyList() else old.recentTurns,
            lastTurn = if (toggle) "" else old.lastTurn,
            status = if (toggle) "已更新 · 从新对话轮次开始" else old.status))
        if (next.embedding != old.options.embedding || !next.recall) clearCache(scope)
    }

    private fun clearCache(scope: String) = synchronized(vectors) {
        vectors.keys.removeAll { it.first.startsWith("$scope:") }
    }

    private suspend fun insert(scope: String, version: PageVersion): ShelfEntry {
        val page = MemoryPage(version.copy(at = System.currentTimeMillis()))
        val id = dao.insertMemory(MemoryEntity(assistantId = scope, content = ShelfCodec.encode(page))).toInt()
        return ShelfEntry(id, page)
    }

    private suspend fun save(scope: String, item: ShelfEntry, page: MemoryPage): ShelfEntry {
        val row = requireNotNull(dao.getMemoryById(item.id))
        check(row.assistantId == scope && ShelfCodec.entry(row) == item) { "记忆已变化，请刷新" }
        val encoded = ShelfCodec.encode(page)
        require(encoded.toByteArray().size <= 768 * 1024) { "内容或历史太长，请精简" }
        dao.updateMemory(row.copy(content = encoded))
        clearCache(scope)
        return item.copy(page = page)
    }

    internal suspend fun manual(scope: String, item: ShelfEntry?, action: String, text: String = "") = db.withTransaction {
        if (item == null) {
            require(action in setOf("create", "createPin") && text.isNotBlank() && text.length <= 12000)
            insert(scope, PageVersion(text.trim(), pinned = action == "createPin"))
        } else {
            val old = item.now
            when (action) {
                "delete" -> {
                    val row = requireNotNull(dao.getMemoryById(item.id))
                    require(row.assistantId == scope && ShelfCodec.entry(row) == item)
                    dao.deleteMemory(item.id); clearCache(scope)
                }
                "undo" -> save(scope, item, item.page.undo())
                else -> {
                    val next = when (action) {
                        "edit" -> {
                            require(text.isNotBlank() && text.length <= 12000)
                            old.copy(text = text.trim())
                        }
                        "pin" -> old.copy(pinned = !old.pinned)
                        "lock" -> old.copy(locked = !old.locked)
                        "archive" -> old.copy(archived = !old.archived)
                        else -> error("未知操作")
                    }
                    save(scope, item, item.page.changed(next.copy(source = "手动操作", at = System.currentTimeMillis())))
                }
            }
        }
        Unit
    }

    suspend fun deleteMemoriesOfAssistant(assistantId: String) = db.withTransaction {
        dao.deleteMemoriesOfAssistant(assistantId)
        dao.deleteMemoriesOfAssistant(ShelfCodec.settingsKey(assistantId))
        dao.deleteMemoriesOfAssistant(ShelfCodec.diaryKey(assistantId))
        clearCache(assistantId)
    }

    internal fun allowed(assistant: Assistant): Boolean {
        val live = store.settingsFlow.value.getAssistantById(assistant.id) ?: return false
        return live.enableMemory && live.memoryScope == assistant.memoryScope
    }

    /** Every operation is checked against the current bank, not just against a database-wide numeric ID. */
    internal suspend fun perform(assistant: Assistant, chat: String, input: JsonObject): JsonElement = db.withTransaction {
        check(allowed(assistant)) { "记忆库或授权已变更" }
        val scope = assistant.memoryScope
        val book = book(scope)
        val action = input["action"]?.jsonPrimitive?.contentOrNull
        val content = input["content"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val options = book.options
        val id = input["id"]?.jsonPrimitive?.intOrNull
        if (action == "search") {
            require(options.recall && content.isNotBlank())
            val hits = ShelfRecall.rank(book.active, content.take(600), "", options.count)
            return@withTransaction JsonArray(hits.map { codec.encodeToJsonElement(AssistantMemory.serializer(), it.reference()) })
        }
        check(options.write) { "此记忆库未允许 AI 写入" }
        if (action in setOf("create", "edit", "merge")) require(content.length in 1..4000) { "记忆正文须为 1～4000 个字符，当前为 ${content.length} 个" }
        val from = assistant.name.ifBlank { assistant.id.toString().take(8) }
        val change = PageVersion(content, source = "AI · $from", chat = chat, at = System.currentTimeMillis(), author = assistant.id.toString())
        val result = if (action == "create") {
            val pin = input["pinned"]?.jsonPrimitive?.booleanOrNull == true
            require(!pin || options.pin)
            book.active.firstOrNull { it.now.text == content } ?: insert(scope, change.copy(pinned = pin))
        } else {
            val item = book.get(requireNotNull(id))
            val old = item.now
            require(!old.locked) { "这条记忆已锁定，AI 不能修改" }
            require(!old.archived) { "这条记忆已归档，AI 不能修改" }
            val next = when (action) {
                "pin" -> { require(options.pin && !old.pinned); change.copy(text = old.text, pinned = true) }
                "unpin" -> { require(options.pin && old.pinned && old.source.startsWith("AI")) { "只能在有常驻权限时取消 AI 自选的常驻" }; change.copy(text = old.text) }
                "edit" -> { book.editContent(item, change) }
                "delete", "archive" -> { require(book.canChange(item)) { "不允许归档该记忆，请检查修改权限和常驻来源" }; change.copy(text = old.text, archived = true) }
                "merge" -> {
                    val other = book.get(requireNotNull(input["other_id"]?.jsonPrimitive?.intOrNull))
                    require(other.id != id && book.canChange(item) && book.canChange(other) && !old.pinned && !other.now.pinned) { "只能合并两条不同且可修改的普通记忆" }
                    save(scope, other, other.page.changed(change.copy(text = other.now.text, archived = true, source = "AI 合并到 #$id")))
                    change.copy(source = "AI 合并 #${other.id} · $from")
                }
                else -> error("未知的记忆操作")
            }
            save(scope, item, item.page.changed(next))
        }
        codec.encodeToJsonElement(AssistantMemory.serializer(), result.reference())
    }

    /** Only an explicitly selected embeddings service receives ordinary memories. No API is used by default. */
    private suspend fun semantic(book: ShelfBook, prompt: String, settings: Settings, manager: ProviderManager): Map<Int, Double> {
        val model = settings.findModelById(Uuid.parse(book.options.embedding)) ?: return emptyMap()
        val provider = model.findProvider(settings.providers) as? ProviderSetting.OpenAI ?: return emptyMap()
        require(provider.enabled && model.type == ModelType.EMBEDDING)
        val engine = manager.getProviderByType(provider)
        val tag = "${book.scope}:${provider.id}:${provider.baseUrl}:${model.id}:${model.modelId}"
        val pages = book.active.filterNot { it.now.pinned }
        fun key(it: ShelfEntry) = Triple(tag, it.id, it.now.text)
        val missing = synchronized(vectors) { pages.filterNot { key(it) in vectors }.take(24) }
        val batch = listOf(prompt) + missing.map { it.now.text.take(1500) }
        val response = engine.generateEmbedding(provider, EmbeddingGenerationParams(model, batch,
            customHeaders = model.customHeaders)).embeddings
        require(response.size == batch.size && response.all { it.size in 1..8192 })
        return synchronized(vectors) {
            missing.forEachIndexed { i, page -> vectors[key(page)] = response[i + 1] }
            while (vectors.size > 384) vectors.remove(vectors.keys.first())
            pages.mapNotNull { page -> vectors[key(page)]?.let { page.id to ShelfRecall.cosine(response.first(), it) } }.toMap()
        }
    }

    internal suspend fun recall(assistant: Assistant, history: List<UIMessage>, settings: Settings,
                                manager: ProviderManager, remote: Boolean): List<AssistantMemory> = withContext(Dispatchers.Default) {
        if (!assistant.enableMemory || !allowed(assistant)) return@withContext emptyList()
        val snapshot = book(assistant.memoryScope)
        if (!snapshot.options.recall) return@withContext snapshot.prompt(emptyList())
        val (query, before) = ShelfRecall.query(history)
        val similarities = if (remote && query.isNotBlank() && snapshot.options.embedding.isNotBlank() &&
            snapshot.active.any { !it.now.pinned }) {
            try {
                withTimeoutOrNull(5000) { semantic(snapshot, "$query\n$before", settings, manager) }.orEmpty()
            } catch (_: Exception) { currentCoroutineContext().ensureActive(); emptyMap() }
        } else emptyMap()
        if (!allowed(assistant)) return@withContext emptyList()
        val current = if (snapshot.options.embedding.isNotBlank()) book(snapshot.scope) else snapshot
        current.prompt(ShelfRecall.rank(current.active, query, before, current.options.count, similarities))
    }

    /** Explicit second consent is required for old chat text, not inferred from memory embedding settings. */
    internal suspend fun rerankHistory(a: Assistant, prompt: String, texts: List<String>, settings: Settings,
        manager: ProviderManager, consent: () -> Boolean): List<Double> {
        if (!allowed(a) || !consent() || texts.isEmpty() || texts.size > 12) return emptyList()
        val opts = book(a.memoryScope).options
        if (!opts.recall || opts.embedding.isBlank()) return emptyList()
        val model = settings.findModelById(Uuid.parse(opts.embedding)) ?: return emptyList()
        val provider = model.findProvider(settings.providers) as? ProviderSetting.OpenAI ?: return emptyList()
        if (!provider.enabled || model.type != ModelType.EMBEDDING || !allowed(a) || !consent()) return emptyList()
        val live = store.settingsFlow.value
        if (live.findModelById(model.id)?.findProvider(live.providers) != provider ||
            book(a.memoryScope).options != opts || !consent()) return emptyList()
        val batch = listOf(prompt.take(600)) + texts.map { it.take(480) }
        val rows = manager.getProviderByType(provider).generateEmbedding(provider,
            EmbeddingGenerationParams(model, batch, customHeaders = model.customHeaders)).embeddings
        if (rows.size != batch.size || rows.any { it.size !in 1..8192 || it.size != rows.first().size } || !allowed(a) || !consent() || book(a.memoryScope).options != opts) return emptyList()
        return rows.drop(1).map { ShelfRecall.cosine(rows.first(), it) }
    }
    private val dreamLock = kotlinx.coroutines.sync.Mutex()

    /** Called only after a successful, persisted, interactive reply. Record IDs, never another transcript. */
    internal suspend fun noteTurn(a: Assistant, chatId: String, last: UIMessage): Boolean = db.withTransaction {
        if (!allowed(a)) return@withTransaction false
        val scope = a.memoryScope
        val state = dao.getMemoriesOfAssistant(ShelfCodec.settingsKey(scope)).state()
        val opts = state.options
        if (!opts.organize && !opts.diary) return@withTransaction false
        val turn = "$chatId:${last.id}"
        if (turn in state.recentTurns) return@withTransaction false
        val turns = (state.turns + 1).coerceAtMost(1000)
        val day = java.time.LocalDate.now().toString()
        val due = (opts.organize && turns >= opts.interval) || (opts.diary && day != state.diaryDate)
        saveState(scope, state.copy(turns = turns, lastTurn = turn, recentTurns = (state.recentTurns + turn).takeLast(60),
            status = if (due) "等待对话空闲 60 秒" else state.status))
        due
    }

    internal suspend fun dream(a: Assistant, conversation: me.rerere.rikkahub.data.model.Conversation,
                               manager: ProviderManager) = dreamLock.withLock {
        val scope = a.memoryScope
        val messages = conversation.currentMessages
        val last = messages.lastOrNull() ?: return@withLock
        val turn = "${conversation.id}:${last.id}"
        if (conversation.assistantId != a.id || !allowed(a)) return@withLock
        val book = this@MemoryRepository.book(scope)
        val options = book.options
        val state = book.state
        if (state.lastTurn != turn) return@withLock
        val today = java.time.LocalDate.now().toString()
        val sort = options.organize && state.turns >= options.interval
        val journal = options.diary && today != state.diaryDate
        if (!sort && !journal) return@withLock
        val chat = conversation.id.toString()
        val authorized = state.recentTurns.toSet()
        val transcript = buildList<String> {
            for (i in messages.indices.reversed()) {
                val msg = messages[i]
                if (msg.role != me.rerere.ai.core.MessageRole.ASSISTANT) continue
                if (msg.id.toString() == state.completed[chat]) break
                if ("$chat:${msg.id}" !in authorized) continue
                val user = messages.getOrNull(i - 1)?.takeIf { it.role == me.rerere.ai.core.MessageRole.USER }
                add("用户：${user?.toText().orEmpty().takeLast(750)}\n助手：${msg.toText().takeLast(900)}")
                if (size >= 12) break
            }
        }.asReversed().joinToString("\n").takeLast(10500)
        if (transcript.isBlank()) return@withLock
        val ordinary = book.active.filter { !it.now.pinned && !it.now.locked }
        val candidates = (ShelfRecall.rank(ordinary, transcript.takeLast(600), "", 12) + ordinary).distinctBy { it.id }.take(24)
        val prompt = DreamFormat.prompt(transcript, candidates, options, sort, journal)
        try {
            val settings = store.settingsFlow.value
            val live = requireNotNull(settings.getAssistantById(a.id))
            val modelId = if (options.model.isBlank()) live.chatModelId ?: settings.chatModelId else Uuid.parse(options.model)
            val model = requireNotNull(settings.findModelById(modelId))
            val provider = requireNotNull(model.findProvider(settings.providers))
            require(provider.enabled && model.type == ModelType.CHAT)
            if (!allowed(a) || this@MemoryRepository.book(scope) != book) return@withLock
            val result = kotlinx.coroutines.withTimeoutOrNull(90000) {
                manager.getProviderByType(provider).generateText(provider,
                    listOf(UIMessage.user(prompt)), TextGenerationParams(model.copy(tools = emptySet()),
                        maxTokens = 2000, customHeaders = model.customHeaders))
            } ?: error("timeout")
            val raw = result.choices.firstOrNull()?.message?.toText().orEmpty()
            val generated = DreamFormat.parse(raw, sort, journal)
            db.withTransaction {
                if (!allowed(a) || this@MemoryRepository.book(scope) != book || !db.conversationDao().existsById(chat)) return@withTransaction
                val author = a.name.ifBlank { a.id.toString().take(8) }
                val origin = "自动做梦 · $author"
                var edits = 0
                val touched = mutableSetOf<Int>()
                val texts = book.active.mapTo(mutableSetOf()) { it.now.text.trim() }
                for (draft in generated.memories) {
                    if (!sort || draft.text.isBlank() || draft.text.length > 2000) continue
                    val ids = draft.replace.distinct()
                    if (ids.any { id -> id in touched || candidates.none { it.id == id } }) continue
                    if (ids.isNotEmpty() && !options.revise) continue
                    if (!texts.add(draft.text.trim())) continue
                    val revision = PageVersion(draft.text.trim(), source = origin, chat = chat,
                        author = a.id.toString(), at = System.currentTimeMillis())
                    if (ids.isEmpty()) insert(scope, revision) else {
                        ids.forEachIndexed { i, id ->
                            val item = book.get(id)
                            val next = if (i == 0) revision.copy(source = "$origin · 整理 #${ids.joinToString()}")
                                else revision.copy(archived = true, text = item.now.text, source = "$origin · 并入 #${ids.first()}")
                            save(scope, item, item.page.changed(next))
                        }
                    }
                    touched.addAll(ids); edits++
                }
                if (journal) insert(ShelfCodec.diaryKey(scope), PageVersion(generated.diary,
                    source = "梦境日记 · $author · AI 虚构", chat = chat, author = a.id.toString()))
                val completed = if (sort) (state.completed - chat + (chat to last.id.toString())).toList().takeLast(80).toMap() else state.completed
                saveState(scope, state.copy(turns = if (sort) 0 else state.turns,
                    diaryDate = if (journal) today else state.diaryDate,
                    status = listOfNotNull(if (sort) "整理 $edits 条" else null, if (journal) "新日记 1 篇" else null).joinToString(" · "),
                    updated = System.currentTimeMillis(), completed = completed))
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            db.withTransaction {
                if (allowed(a) && this@MemoryRepository.book(scope).state == state) saveState(scope, state.copy(
                    status = "本次未写入，请核对模型、网络和 JSON 输出。下次达到条件会再试。", updated = System.currentTimeMillis()))
            }
        }
    }
}
