// DeepSeek export v3. Format and stable IDs follow RikkaHub 3.4.1 DeepSeekImporter (AGPL-3.0).
package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.time.Instant as KInstant
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.*
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant

/** Never interpret a path, URI, or tool invocation from an export. Stage a single selected branch per session. */
internal object DeepSeekArchive {
    private fun stable(value: String) = Uuid.parse(UUID.nameUUIDFromBytes(value.toByteArray()).toString())
    fun fileName(name: String) = "ds-${stable(name)}.json"
    fun sessionName(name: String) = name.startsWith("chat_sessions/") && name.endsWith(".json") &&
        name.count { it == '/' } == 1 && '\\' !in name

    private fun JsonObject.value(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.date(key: String) = value(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }
    private fun JsonObject.objects(key: String) = getValue(key).jsonArray.map { it.jsonObject }

    fun read(dir: File, entries: Set<String>, assistant: Uuid, sink: ChatReceiver, active: () -> Unit): OtherAppChatPayload {
        fun load(key: String) = File(dir, fileName(key)).let {
            JsonInstant.parseToJsonElement(it.readText().removePrefix("\uFEFF")).jsonObject
        }
        importStep(ChatImportIssue.MANIFEST) {
            require(load("manifest.json").value("export_format_version") == "3")
        }
        val sessions = entries.filter(::sessionName)
        checkImport(sessions.isNotEmpty(), ChatImportIssue.NO_CHATS)
        val seen = hashSetOf<String>()
        var placeholders = 0
        var skipped = 0
        sessions.forEach { path ->
            active()
            val session = load(path)
            val sid = requireNotNull(session.value("id"))
            require(sid.isNotBlank() && seen.add(sid))
            val identity = "deepseek:session:$sid"
            val messages = session.objects("messages")
            val all = messages.associateBy { requireNotNull(it.value("id")) }
            require(all.size == messages.size)
            val branch = linkedSetOf<String>()
            var next = session.value("current_message_id")
            while (next != null) {
                active()
                require(branch.add(next))
                next = all.getValue(next).value("parent_id")
            }
            skipped += all.size - branch.size
            val created = session.date("inserted_at") ?: Instant.EPOCH
            var started = false
            branch.toList().asReversed().forEach nodes@{ id ->
                active()
                val row = all.getValue(id)
                val role = when (row.value("role")) {
                    "USER" -> MessageRole.USER
                    "ASSISTANT" -> MessageRole.ASSISTANT
                    // Do not elevate imported text to a system instruction.
                    else -> { skipped++; return@nodes }
                }
                val time = KInstant.fromEpochMilliseconds((row.date("inserted_at") ?: created).toEpochMilli())
                val parts = mutableListOf<UIMessagePart>()
                val links = mutableListOf<UIMessageAnnotation.UrlCitation>()
                fun placeholder(label: String) { placeholders++; parts += UIMessagePart.Text("[$label]") }
                row.objects("fragments").forEach { frag ->
                    val body = frag.value("content").orEmpty()
                    val type = frag.value("type").orEmpty()
                    when {
                        type == "THINK" -> if (body.isNotBlank()) {
                            val elapsed = frag.value("elapsed_secs")?.toDoubleOrNull()?.takeIf { it in 0.0..86400.0 } ?: 0.0
                            parts += UIMessagePart.Reasoning(reasoning = body, createdAt = time, finishedAt = time + elapsed.seconds)
                        }
                        type == "FILE" -> {
                            val files = (frag["files"] as? JsonArray).orEmpty()
                            if (files.isEmpty()) placeholder("附件未迁移")
                            files.forEach { file ->
                                val name = file.jsonObject.value("file_name")?.substringAfterLast('/')?.take(160).orEmpty()
                                placeholder("附件未迁移：$name")
                            }
                        }
                        type.startsWith("TOOL_") -> {
                            placeholder("历史工具，未执行")
                            val sources = (frag["results"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: listOf(frag)
                            sources.take(80).forEach { source ->
                                val url = source.value("url").orEmpty()
                                if (url.startsWith("https://") || url.startsWith("http://")) {
                                    links += UIMessageAnnotation.UrlCitation(source.value("title") ?: url, url)
                                }
                            }
                        }
                        body.isNotBlank() -> parts += UIMessagePart.Text(body)
                        else -> placeholder("未支持的历史片段")
                    }
                }
                if (parts.isEmpty()) { skipped++; return@nodes }
                if (!started) {
                    sink.begin(Conversation(
                        id = stable(identity), assistantId = assistant, title = session.value("title")?.ifBlank { null } ?: "DeepSeek",
                        messageNodes = emptyList(), isPinned = session.value("pinned") == "true", createAt = created,
                        updateAt = session.date("updated_at") ?: created,
                    ))
                    started = true
                }
                val msg = UIMessage(id = stable("$identity:message:$id"), role = role, parts = parts,
                    createdAt = time.toLocalDateTime(TimeZone.currentSystemDefault()), annotations = links.distinctBy { it.url })
                sink.node(MessageNode(id = stable("$identity:node:$id"), messages = listOf(msg)))
            }
            if (started) sink.end()
        }
        return OtherAppChatPayload(OtherAppBackupType.DEEPSEEK, emptyList(), skippedMessages = skipped, placeholderParts = placeholders)
    }
}
