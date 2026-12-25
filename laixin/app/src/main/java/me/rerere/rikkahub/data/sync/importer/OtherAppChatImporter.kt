/*
 * 来信
 * 源自 RikkaHub，经橘瓣 OrangeChat 发展而来；保留上游来源与许可证说明
 */

package me.rerere.rikkahub.data.sync.importer

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.time.Instant as KotlinInstant
import kotlin.uuid.Uuid

/** Each source has an independent reader: the two Operit archives are not interchangeable. */
enum class OtherAppBackupType {
    OPERIT1_ROOM,
    OPERIT2_SNAPSHOT,
    RIKKAHUB,
    KELIVO,
}

data class OtherAppChatPayload(
    val source: OtherAppBackupType,
    val conversations: List<Conversation>,
    val skippedMessages: Int = 0,
    val alternatives: Int = 0,
    val skippedExistingConversations: Int = 0,
    val kelivoSnapshot: Boolean = false,
    val rikkaSchema: Int? = null,
    val placeholderParts: Int = 0,
) {
    val nodeCount: Int get() = conversations.sumOf { it.messageNodes.size }
    val messageCount: Int get() = conversations.sumOf { conversation -> conversation.messageNodes.sumOf { it.messages.size } }
    val alternativeCount: Int get() = alternatives

    /** Preview only the rows that can be added; do not re-add a skipped row deleted after preview. */
    internal fun newOnly(existing: Set<String>): OtherAppChatPayload {
        val pending = conversations.filterNot { it.id.toString() in existing }
        return copy(
            conversations = pending,
            skippedExistingConversations = skippedExistingConversations + conversations.size - pending.size,
            alternatives = pending.sumOf { chat -> chat.messageNodes.sumOf { (it.messages.size - 1).coerceAtLeast(0) } },
        )
    }
}

/**
 * Extracts only chat data from a seekable ZIP. Settings, plug-ins and workspace files are skipped.
 */
object OtherAppChatImporter {
    private const val MAX_ENTRIES = 50_000
    private const val MAX_CHAT_ENTRY_BYTES = 512L * 1024 * 1024

    fun read(archive: File, type: OtherAppBackupType, assistantId: Uuid, workDir: File): OtherAppChatPayload {
        require(archive.isFile && archive.length() > 0L)
        return FileChannel.open(archive.toPath()).use { channel ->
            read(channel, channel.size(), type, assistantId, workDir)
        }
    }

    fun read(channel: FileChannel, archiveSize: Long, type: OtherAppBackupType, assistantId: Uuid, workDir: File): OtherAppChatPayload {
        require(archiveSize > 0L && archiveSize == channel.size())
        require(workDir.isDirectory || workDir.mkdirs())
        val kept = mutableSetOf<String>()
        val targets = when (type) {
            OtherAppBackupType.KELIVO -> setOf("chats.json", "database/kelivo.db", "manifest.json")
            OtherAppBackupType.OPERIT1_ROOM -> setOf("app_database", "app_database-wal", "app_database-shm")
            OtherAppBackupType.OPERIT2_SNAPSHOT -> setOf("payload/runtime/data/database/operit2.sqlite")
            OtherAppBackupType.RIKKAHUB -> setOf(
                "rikka_hub.db", "rikka_hub-wal", "rikka_hub-shm", "rikka_hub.db-wal", "rikka_hub.db-shm",
            )
        }
        if (type == OtherAppBackupType.RIKKAHUB) {
            val temp = java.nio.file.Files.createTempDirectory(workDir.toPath(), "rikka-").toFile()
            try {
                scanZip(channel, archiveSize, targets, temp, type, kept)
                require("rikka_hub.db" in kept) { "找不到 RikkaHub 聊天数据库" }
                return parseRikkaHub(File(temp, "rikkahub.sqlite"), assistantId)
            } finally {
                temp.deleteRecursively()
            }
        }
        // Use the ZIP central directory to extract only the known chat payload. The Operit 2
        // snapshot's bundled model catalogue and workspace are skipped without decompression.
        if (type == OtherAppBackupType.KELIVO) {
            // The source DB may also contain credentials. Keep extracted files private and short-lived.
            val temp = java.nio.file.Files.createTempDirectory(workDir.toPath(), "kelivo-").toFile()
            try {
                scanZip(channel, archiveSize, targets, temp, type, kept)
                val legacy = "chats.json" in kept
                val snapshot = "database/kelivo.db" in kept
                require(!(legacy && snapshot)) { "备份包含两套聊天数据，请选择单一版本的备份" }
                if (legacy) return parseKelivo(File(temp, "kelivo_chats.json"), assistantId)
                require(snapshot && "manifest.json" in kept) { "找不到 Kelivo 聊天数据或快照清单" }
                val manifest = JsonInstant.parseToJsonElement(File(temp, "kelivo_manifest.json").readText()).jsonObject
                require(manifest.string("format") == "kelivo-backup" && manifest.int("formatVersion") == 2 &&
                    manifest.string("payloadKind") == "sqlite") { "不支持此 Kelivo 快照格式" }
                require(manifest.string("includeChats") != "false") { "这份 Kelivo 快照未包含聊天记录" }
                return readDatabase(File(temp, "kelivo.sqlite")) { db -> parseKelivoSnapshot(db, assistantId) }
            } finally {
                temp.deleteRecursively()
            }
        }
        scanZip(channel, archiveSize, targets, workDir, type, kept)
        return when (type) {
            OtherAppBackupType.KELIVO -> error("Kelivo handled separately")
            OtherAppBackupType.OPERIT1_ROOM -> {
                require("app_database" in kept) { "Operit 1 Room database not found" }
                parseRoom(File(workDir, "operit1.sqlite"), assistantId, type)
            }
            OtherAppBackupType.OPERIT2_SNAPSHOT -> {
                require("payload/runtime/data/database/operit2.sqlite" in kept) { "Operit 2 database not found" }
                parseOperit2(File(workDir, "operit2.sqlite"), assistantId)
            }
            OtherAppBackupType.RIKKAHUB -> error("RikkaHub handled separately")
        }
    }

    private fun scanZip(channel: FileChannel, length: Long, targets: Set<String>, workDir: File, type: OtherAppBackupType, kept: MutableSet<String>) {
            require(length >= 22) { "Invalid ZIP archive" }
            val searchSize = minOf(length, 22L + 65_535L).toInt()
            val tail = readAt(channel, length - searchSize, searchSize)
            val eocdIndex = (tail.size - 22 downTo 0).firstOrNull {
                getInt(tail, it) == 0x06054b50 && it + 22 + getShort(tail, it + 20) == tail.size
            }
                ?: error("ZIP directory not found")
            val eocdOffset = length - searchSize + eocdIndex
            val disk = getShort(tail, eocdIndex + 4)
            val directoryDisk = getShort(tail, eocdIndex + 6)
            // Some ZIP64 writers (including Kelivo) use a sentinel for the directory disk
        // even on a single volume. Resolve the locator before checking volume numbers.
        val diskCount = getShort(tail, eocdIndex + 8).toLong()
        var count = getShort(tail, eocdIndex + 10).toLong()
        var directorySize = getIntUnsigned(tail, eocdIndex + 12)
        var directoryOffset = getIntUnsigned(tail, eocdIndex + 16)
        var directoryLimit = eocdOffset
        if (disk == 0xffff || directoryDisk == 0xffff || diskCount == 0xffffL ||
            count == 0xffffL || directorySize == 0xffff_ffffL || directoryOffset == 0xffff_ffffL) {
            require(eocdOffset >= 20) { "ZIP64 locator missing" }
            val locator = readAt(channel, eocdOffset - 20, 20)
            require(getInt(locator, 0) == 0x07064b50 && getInt(locator, 4) == 0 && getInt(locator, 16) == 1) {
                "Invalid ZIP64 locator"
            }
            val zip64Offset = getLong(locator, 8)
            require(zip64Offset >= 0 && zip64Offset <= eocdOffset - 76) { "Invalid ZIP64 offset" }
            val zip64 = readAt(channel, zip64Offset, 56)
            require(getInt(zip64, 0) == 0x06064b50 && getLong(zip64, 4) == eocdOffset - 32 - zip64Offset) {
                "Invalid ZIP64 directory"
            }
            require((disk == 0 || disk == 0xffff) && (directoryDisk == 0 || directoryDisk == 0xffff) &&
                getInt(zip64, 16) == 0 && getInt(zip64, 20) == 0 && getLong(zip64, 24) == getLong(zip64, 32)) {
                "Multi-disk ZIP64 is unsupported"
            }
            count = getLong(zip64, 32)
            directorySize = getLong(zip64, 40)
            directoryOffset = getLong(zip64, 48)
            directoryLimit = zip64Offset
        } else {
            require(disk == 0 && directoryDisk == 0 && diskCount == count) { "Multi-disk ZIP is unsupported" }
        }
        require(count in 1..MAX_ENTRIES.toLong()) { "ZIP contains too many entries or no files" }
        require(directoryOffset >= 0 && directorySize >= 0 && directoryOffset <= directoryLimit - directorySize)
        var position = directoryOffset
            var scanned = 0
            while (position < directoryOffset + directorySize) {
                require(++scanned <= MAX_ENTRIES)
                val header = readAt(channel, position, 46)
                require(getInt(header, 0) == 0x02014b50) { "Invalid ZIP directory entry" }
                val flags = getShort(header, 8)
                val method = getShort(header, 10)
                val crc = getIntUnsigned(header, 16)
                var compressed = getIntUnsigned(header, 20)
                var size = getIntUnsigned(header, 24)
                val nameLength = getShort(header, 28)
                val extraLength = getShort(header, 30)
                val commentLength = getShort(header, 32)
                var localOffset = getIntUnsigned(header, 42)
                val recordLength = 46L + nameLength + extraLength + commentLength
                require(recordLength <= directoryOffset + directorySize - position)
                val rest = readAt(channel, position + 46, nameLength + extraLength)
                // All accepted entry paths are ASCII; CP437 is optional on Android.
                val charset = if (flags and 0x800 != 0) Charsets.UTF_8 else StandardCharsets.US_ASCII
                val name = String(rest, 0, nameLength, charset)
                if (size == 0xffff_ffffL || compressed == 0xffff_ffffL || localOffset == 0xffff_ffffL) {
                    var extraPos = nameLength
                    while (extraPos + 4 <= rest.size) {
                        val kind = getShort(rest, extraPos)
                        val extraSize = getShort(rest, extraPos + 2)
                        val start = extraPos + 4
                        if (start + extraSize > rest.size) break
                        if (kind == 1) {
                            var p = start
                            if (size == 0xffff_ffffL) { require(p + 8 <= start + extraSize); size = getLong(rest, p); p += 8 }
                            if (compressed == 0xffff_ffffL) { require(p + 8 <= start + extraSize); compressed = getLong(rest, p); p += 8 }
                            if (localOffset == 0xffff_ffffL) { require(p + 8 <= start + extraSize); localOffset = getLong(rest, p) }
                            break
                        }
                        extraPos = start + extraSize
                    }
                }
                require(compressed >= 0 && size >= 0 && localOffset >= 0)
                if (name in targets) {
                    require(kept.add(name)) { "Duplicate chat data entry" }
                    require(flags and 1 == 0) { "Encrypted chat data is unsupported" }
                    require(method == 0 || method == 8) { "Unsupported ZIP compression method" }
                    if (type == OtherAppBackupType.KELIVO && name == "manifest.json") {
                    require(size <= 4L * 1024 * 1024) { "Kelivo 备份清单过大" }
                }
                require(size in 0..MAX_CHAT_ENTRY_BYTES) { "Chat data entry is too large" }
                    val local = readAt(channel, localOffset, 30)
                    require(getInt(local, 0) == 0x04034b50) { "Invalid local ZIP header" }
                    require(getShort(local, 8) == method && getShort(local, 6) and 1 == 0)
                    val dataOffset = localOffset + 30L + getShort(local, 26) + getShort(local, 28)
                    require(dataOffset >= 0 && compressed <= length - dataOffset)
                    val fixed = File(workDir, fixedName(type, name))
                    require(!fixed.exists())
                    val crcCheck = CRC32()
                    var written = 0L
                    val compressedStream = BoundedChannelInputStream(channel, dataOffset, compressed)
                    val decoded: InputStream = when (method) {
                        0 -> compressedStream
                        else -> InflaterInputStream(compressedStream, Inflater(true), 64 * 1024)
                    }
                    decoded.use { source ->
                        fixed.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = source.read(buffer)
                                if (n < 0) break
                                written += n
                                require(written <= size && written <= MAX_CHAT_ENTRY_BYTES) { "Invalid ZIP entry size" }
                                crcCheck.update(buffer, 0, n)
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                    require(written == size && crcCheck.value == crc) { "Chat data entry checksum mismatch" }
                }
                position += recordLength
            }
            require(scanned.toLong() == count && position == directoryOffset + directorySize) { "Incomplete ZIP directory" }
    }

    private class BoundedChannelInputStream(
        private val channel: FileChannel,
        private var position: Long,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            val count = read(one, 0, 1)
            return if (count < 0) -1 else one[0].toInt() and 0xff
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (remaining <= 0) return -1
            val limit = minOf(length.toLong(), remaining, 64L * 1024).toInt()
            val target = ByteBuffer.wrap(buffer, offset, limit)
            val count = channel.read(target, position)
            require(count > 0) { "Unexpected end of compressed entry" }
            position += count
            remaining -= count
            return count
        }
        override fun close() = Unit
    }

    private fun readAt(channel: FileChannel, position: Long, size: Int): ByteArray {
        require(position >= 0 && size >= 0 && position <= channel.size() - size)
        val buffer = ByteBuffer.allocate(size)
        var at = position
        while (buffer.hasRemaining()) {
            val count = channel.read(buffer, at)
            require(count > 0) { "Unexpected end of archive" }
            at += count
        }
        return buffer.array()
    }
    private fun getShort(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
    private fun getInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
    private fun getIntUnsigned(bytes: ByteArray, offset: Int): Long = getInt(bytes, offset).toLong() and 0xffff_ffffL
    private fun getLong(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun fixedName(type: OtherAppBackupType, entry: String): String = when (type) {
        OtherAppBackupType.KELIVO -> when (entry) {
            "database/kelivo.db" -> "kelivo.sqlite"
            "manifest.json" -> "kelivo_manifest.json"
            else -> "kelivo_chats.json"
        }
        OtherAppBackupType.OPERIT1_ROOM -> when (entry) {
            "app_database" -> "operit1.sqlite"
            "app_database-wal" -> "operit1.sqlite-wal"
            else -> "operit1.sqlite-shm"
        }
        OtherAppBackupType.OPERIT2_SNAPSHOT -> "operit2.sqlite"
        OtherAppBackupType.RIKKAHUB -> when (entry) {
            "rikka_hub.db" -> "rikkahub.sqlite"
            "rikka_hub-wal", "rikka_hub.db-wal" -> "rikkahub.sqlite-wal"
            else -> "rikkahub.sqlite-shm"
        }
    }

    private fun kelivoInstant(value: Long): Instant = when {
        value >= 100_000_000_000_000L -> Instant.ofEpochSecond(value / 1_000_000, value % 1_000_000 * 1000)
        value >= 100_000_000_000L -> Instant.ofEpochMilli(value)
        else -> Instant.ofEpochSecond(value)
    }

    // Read one revision at a time. In particular, never project tool payloads into Android's
    // CursorWindow: a single historical result can be several MB and include private arguments.
    private fun parseKelivoSnapshot(db: SQLiteDatabase, assistantId: Uuid): OtherAppChatPayload {
        require(listOf("conversation_rows", "message_rows", "message_part_rows").all { db.hasTable(it) }) {
            "Kelivo 快照的聊天表不完整"
        }
        val chats = linkedMapOf<String, Conversation>()
        val selections = mutableMapOf<String, JsonObject>()
        db.rawQuery("""
            SELECT id, title, created_at, updated_at, is_pinned, version_selections_json
            FROM conversation_rows ORDER BY updated_at DESC, id
        """.trimIndent(), null).use { rows ->
            while (rows.moveToNext()) {
                val id = rows.stringOr("id", "")
                require(id.isNotBlank() && id !in chats && chats.size < 100_000) { "Kelivo 会话标识无效或重复" }
                val created = rows.longOr("created_at", 0)
                val versions = rows.stringOr("version_selections_json", "")
                selections[id] = if (versions.isBlank() || versions == "null") JsonObject(emptyMap())
                    else JsonInstant.parseToJsonElement(versions).jsonObject
                chats[id] = Conversation(
                    id = stableUuid("kelivo:conversation:$id"), assistantId = assistantId,
                    title = rows.stringOr("title", "").ifBlank { "Kelivo 对话" },
                    isPinned = rows.intOr("is_pinned", 0) != 0, messageNodes = emptyList(),
                    createAt = kelivoInstant(created), updateAt = kelivoInstant(rows.longOr("updated_at", created)),
                )
            }
        }
        val groups = mutableMapOf<String, LinkedHashMap<String, java.util.SortedMap<Int, UIMessage>>>()
        val seen = hashSetOf<String>()
        var skipped = 0
        var alternatives = 0
        val query = """
            SELECT m.conversation_id AS cid, m.id AS mid, m.role, m.timestamp, m.group_id, m.version,
                   m.prompt_tokens, m.completion_tokens, m.total_tokens, m.cached_tokens, m.translation,
                   m.reasoning_start_at, m.reasoning_finished_at, p.kind,
                   CASE WHEN p.kind IN ('text','reasoning') THEN p.payload ELSE NULL END AS body
            FROM message_rows m LEFT JOIN message_part_rows p
              ON p.conversation_id=m.conversation_id AND p.revision_id=m.id
            ORDER BY m.conversation_id, m.message_order, m.id, p.ordinal
        """.trimIndent()
        db.rawQuery(query, null).use { rows ->
            var more = rows.moveToFirst()
            while (more) {
                val cid = rows.stringOr("cid", "")
                val id = rows.stringOr("mid", "")
                require(cid in chats && id.isNotBlank() && seen.size < 2_000_000 && seen.add(id)) {
                    "Kelivo 消息标识无效、重复或缺少会话"
                }
                val role = when (rows.stringOr("role", "")) {
                    "user" -> MessageRole.USER
                    "assistant" -> MessageRole.ASSISTANT
                    "system" -> MessageRole.SYSTEM
                    else -> null
                }
                val groupId = rows.stringOr("group_id", "").ifBlank { id }
                val version = rows.intOr("version", 0)
                val time = rows.longOr("timestamp", 0)
                val start = kelivoInstant(rows.longOr("reasoning_start_at", time))
                val end = kelivoInstant(rows.longOr("reasoning_finished_at", time))
                val translation = rows.stringOr("translation", "").takeIf { it.isNotBlank() }
                val usage = TokenUsage(
                    promptTokens = rows.intOr("prompt_tokens", 0), completionTokens = rows.intOr("completion_tokens", 0),
                    totalTokens = rows.intOr("total_tokens", 0), cachedTokens = rows.intOr("cached_tokens", 0),
                ).takeIf { it.promptTokens > 0 || it.completionTokens > 0 || it.totalTokens > 0 || it.cachedTokens > 0 }
                val parts = mutableListOf<UIMessagePart>()
                do {
                    val body = rows.stringOr("body", "")
                    when (rows.stringOr("kind", "")) {
                        "text" -> if (body.isNotEmpty()) parts.add(UIMessagePart.Text(body))
                        "reasoning" -> if (body.isNotBlank()) parts.add(UIMessagePart.Reasoning(
                            reasoning = body, createdAt = KotlinInstant.fromEpochMilliseconds(start.toEpochMilli()),
                            finishedAt = KotlinInstant.fromEpochMilliseconds(end.toEpochMilli()),
                        ))
                        "tool_call" -> parts.add(UIMessagePart.Text("[历史工具调用，未导入参数和结果]"))
                        "image" -> parts.add(UIMessagePart.Text("[图片未导入]"))
                        "file" -> parts.add(UIMessagePart.Text("[文件未导入]"))
                        "" -> Unit
                        else -> parts.add(UIMessagePart.Text("[未支持的消息片段]"))
                    }
                    more = rows.moveToNext()
                } while (more && rows.stringOr("mid", "") == id && rows.stringOr("cid", "") == cid)
                if (role == null || parts.isEmpty()) {
                    skipped++
                    continue
                }
                val versions = groups.getOrPut(cid) { linkedMapOf() }.getOrPut(groupId) { sortedMapOf() }
                require(version !in versions) { "Kelivo 消息版本重复" }
                versions[version] = UIMessage(
                    id = stableUuid("kelivo:message:$id"), role = role, parts = parts,
                    createdAt = localDateTime(kelivoInstant(time)), usage = usage, translation = translation,
                )
            }
        }
        val imported = chats.map { (cid, chat) ->
            val nodes = groups[cid].orEmpty().map { (groupId, versions) ->
                val selected = selections[cid]?.int(groupId)
                val index = versions.keys.indexOfFirst { it == selected }.takeIf { it >= 0 } ?: (versions.size - 1)
                alternatives += versions.size - 1
                MessageNode(id = stableUuid("kelivo:node:$cid:$groupId"), messages = versions.values.toList(), selectIndex = index)
            }
            chat.copy(messageNodes = nodes)
        }
        return OtherAppChatPayload(OtherAppBackupType.KELIVO, imported, skipped, alternatives, kelivoSnapshot = true)
    }

    private fun parseKelivo(file: File, assistantId: Uuid): OtherAppChatPayload {
        val root = JsonInstant.parseToJsonElement(file.readText()).jsonObject
        val conversations = root["conversations"]?.jsonArray ?: error("Kelivo conversations missing")
        val messageItems = root["messages"]?.jsonArray ?: error("Kelivo messages missing")
        val allMessages = messageItems.map { it.jsonObject }.associateBy { it.string("id") ?: error("Kelivo message id missing") }
        require(allMessages.size == messageItems.size) { "Duplicate Kelivo message id" }
        val toolEvents = root["toolEvents"] as? JsonObject ?: JsonObject(emptyMap())
        require(conversations.size <= 100_000 && allMessages.size <= 2_000_000)
        var skipped = 0
        var alternatives = 0
        val imported = conversations.mapNotNull { element ->
            val source = element.jsonObject
            val sourceId = source.string("id") ?: return@mapNotNull null
            val ids = source["messageIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            // Keep the complete exported history; truncateIndex controls Kelivo's active context,
            // not whether older messages should survive a migration.
            val selectedVersions = source["versionSelections"] as? JsonObject ?: JsonObject(emptyMap())
            val grouped = linkedMapOf<String, MutableList<JsonObject>>()
            for (id in ids) {
                val message = allMessages[id]
                if (message == null) {
                    skipped++
                    continue
                }
                val groupId = message.string("groupId")?.takeIf { it.isNotBlank() } ?: id
                grouped.getOrPut(groupId) { mutableListOf() }.add(message)
            }
            val nodes = grouped.mapNotNull { (groupId, versions) ->
                val candidates = versions.sortedWith(compareBy<JsonObject> { it.int("version") ?: 0 }.thenBy { it.string("id") })
                    .mapNotNull { message -> kelivoMessage(message, groupId, toolEvents[message.string("id")] as? JsonArray) }
                skipped += versions.size - candidates.size
                if (candidates.isEmpty()) {
                    return@mapNotNull null
                }
                alternatives += (candidates.size - 1).coerceAtLeast(0)
                val selected = selectedVersions[groupId]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                val selectedIndex = selected?.let { wanted ->
                    candidates.indexOfFirst { it.first == wanted }.takeIf { it >= 0 }
                } ?: candidates.lastIndex
                MessageNode(
                    id = stableUuid("kelivo:node:$sourceId:$groupId"),
                    messages = candidates.map { it.second },
                    selectIndex = selectedIndex,
                )
            }
            val created = parseTimestamp(source.string("createdAt")) ?: Instant.now()
            val updated = parseTimestamp(source.string("updatedAt")) ?: created
            Conversation(
                id = stableUuid("kelivo:conversation:$sourceId"),
                assistantId = assistantId,
                title = source.string("title").orEmpty().ifBlank { "Kelivo 对话" },
                messageNodes = nodes,
                isPinned = source["isPinned"]?.jsonPrimitive?.booleanOrNull ?: false,
                createAt = created,
                updateAt = updated,
                chatSuggestions = source["chatSuggestions"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            )
        }
        return OtherAppChatPayload(OtherAppBackupType.KELIVO, imported, skipped, alternatives)
    }

    private fun kelivoMessage(source: JsonObject, groupId: String, events: JsonArray?): Pair<Int, UIMessage>? {
        val role = when (source.string("role")) {
            "user" -> MessageRole.USER
            "assistant" -> MessageRole.ASSISTANT
            "system" -> MessageRole.SYSTEM
            "tool" -> MessageRole.TOOL
            else -> return null
        }
        val text = source.string("content").orEmpty()
        val timestamp = parseTimestamp(source.string("timestamp")) ?: Instant.EPOCH
        val parts = buildList {
            source.string("reasoningText")?.takeIf { it.isNotBlank() }?.let {
                val start = parseTimestamp(source.string("reasoningStartAt")) ?: timestamp
                add(UIMessagePart.Reasoning(
                    reasoning = it,
                    createdAt = KotlinInstant.fromEpochMilliseconds(start.toEpochMilli()),
                    finishedAt = parseTimestamp(source.string("reasoningFinishedAt"))
                        ?.let { done -> KotlinInstant.fromEpochMilliseconds(done.toEpochMilli()) },
                ))
            }
            if (text.isNotBlank()) add(UIMessagePart.Text(text))
            events.orEmpty().forEach { event ->
                val tool = event as? JsonObject ?: return@forEach
                val name = tool.string("name").orEmpty()
                val arguments = tool["arguments"]?.toString().orEmpty()
                val result = (tool["content"] as? JsonPrimitive)?.contentOrNull ?: tool["content"]?.toString().orEmpty()
                add(UIMessagePart.Text("[历史工具记录 $name]\n$arguments\n$result"))
            }
        }
        if (parts.isEmpty()) return null
        val usage = TokenUsage(
            promptTokens = source.int("promptTokens") ?: 0,
            completionTokens = source.int("completionTokens") ?: 0,
            cachedTokens = source.int("cachedTokens") ?: 0,
            totalTokens = source.int("totalTokens") ?: 0,
        ).takeIf { it.promptTokens + it.completionTokens + it.cachedTokens + it.totalTokens > 0 }
        val id = source.string("id") ?: "$groupId:${source.int("version") ?: 0}"
        return (source.int("version") ?: 0) to UIMessage(
            id = stableUuid("kelivo:message:$id"),
            role = role,
            parts = parts,
            createdAt = localDateTime(timestamp),
            usage = usage,
            translation = source.string("translation")?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseRoom(file: File, assistantId: Uuid, type: OtherAppBackupType): OtherAppChatPayload =
        readDatabase(file) { db ->
            require(db.hasTable("chats") && db.hasTable("messages")) { "Operit 1 database schema not recognized" }
            val chats = mutableListOf<Conversation>()
            db.rawQuery("SELECT * FROM chats ORDER BY displayOrder, createdAt", null).use { rows ->
                while (rows.moveToNext()) {
                    val sourceId = rows.stringOr("id", "")
                    if (sourceId.isBlank()) continue
                    val chatId = rows.stringOr("id", "")
                    val nodes = mutableListOf<MessageNode>()
                    db.rawQuery("SELECT * FROM messages WHERE chatId=? ORDER BY orderIndex, timestamp, messageId", arrayOf(chatId)).use { messages ->
                        while (messages.moveToNext()) {
                            val timestamp = messages.longOr("timestamp", 0L)
                            val selected = messages.intOr("selectedVariantIndex", 0)
                            val variants = mutableListOf<Pair<Int, UIMessage>>()
                            if (db.hasTable("message_variants")) {
                                db.rawQuery(
                                    "SELECT * FROM message_variants WHERE chatId=? AND messageTimestamp=? ORDER BY variantIndex",
                                    arrayOf(chatId, timestamp.toString()),
                                ).use { variantRows ->
                                    while (variantRows.moveToNext()) {
                                        val candidateIndex = variantRows.intOr("variantIndex", 0)
                                        variants += candidateIndex to roomMessage(variantRows, messages.stringOr("sender", "ai"), timestamp)
                                    }
                                }
                            }
                            if (variants.none { it.first == selected }) {
                                variants += selected to roomMessage(messages, messages.stringOr("sender", "ai"), timestamp)
                            }
                            val ordered = variants.distinctBy { it.first }.sortedBy { it.first }
                            val selectedPosition = ordered.indexOfFirst { it.first == selected }.coerceAtLeast(0)
                            nodes += MessageNode(
                                id = stableUuid("operit1:node:$chatId:${messages.longOr("messageId", timestamp)}"),
                                messages = ordered.mapIndexed { index, pair -> pair.second.copy(
                                    id = stableUuid("operit1:message:$chatId:$timestamp:$index:${pair.first}")
                                ) },
                                selectIndex = selectedPosition,
                            )
                        }
                    }
                    chats += Conversation(
                        id = stableUuid("operit1:conversation:$sourceId"), assistantId = assistantId,
                        title = rows.stringOr("title", "Operit 对话").ifBlank { "Operit 对话" },
                        messageNodes = nodes,
                        createAt = Instant.ofEpochMilli(rows.longOr("createdAt", 0L)),
                        updateAt = Instant.ofEpochMilli(rows.longOr("updatedAt", 0L)),
                        isPinned = rows.intOr("pinned", 0) != 0,
                    )
                }
            }
            OtherAppChatPayload(type, chats, alternatives = chats.sumOf { c -> c.messageNodes.sumOf { (it.messages.size - 1).coerceAtLeast(0) } })
        }

    private fun roomMessage(row: Cursor, sender: String, timestamp: Long): UIMessage {
        val role = when (sender.lowercase()) {
            "user" -> MessageRole.USER
            "system" -> MessageRole.SYSTEM
            "tool" -> MessageRole.TOOL
            else -> MessageRole.ASSISTANT
        }
        val text = row.stringOr("content", "")
        val parts = listOf(UIMessagePart.Text(if (sender == "summary") "[原会话摘要]\n$text" else text))
        val usage = TokenUsage(
            promptTokens = row.intOr("inputTokens", 0),
            completionTokens = row.intOr("outputTokens", 0),
            cachedTokens = row.intOr("cachedInputTokens", 0),
            totalTokens = row.intOr("inputTokens", 0) + row.intOr("outputTokens", 0),
        ).takeIf { it.promptTokens + it.completionTokens + it.cachedTokens + it.totalTokens > 0 }
        return UIMessage(role = role, parts = parts, createdAt = localDateTime(Instant.ofEpochMilli(timestamp)), usage = usage)
    }

    private fun parseRikkaHub(file: File, assistantId: Uuid): OtherAppChatPayload = readDatabase(file) { db ->
        require(db.hasTable("ConversationEntity")) { "找不到 RikkaHub 会话表" }
        val schema = db.rawQuery("PRAGMA user_version", null).use { check(it.moveToFirst()); it.getInt(0) }
        val split = db.hasTable("message_node")
        val columns = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(ConversationEntity)", null).use { info ->
            while (info.moveToNext()) columns.add(info.getString(1))
        }
        require("id" in columns && (split || "nodes" in columns)) { "缺少聊天记录" }
        // Never SELECT *: the upstream schema can include large legacy nodes, config and workspace data.
        val fields = listOf("id", "title", "create_at", "update_at", "is_pinned", "suggestions")
            .filter { it in columns }.joinToString(",")
        val order = if ("update_at" in columns) "update_at, id" else "id"
        val conversations = mutableListOf<Conversation>()
        val ids = hashSetOf<String>()
        val decoder = RikkaMessages()
        db.rawQuery("SELECT $fields FROM ConversationEntity ORDER BY $order", null).use { rows ->
            while (rows.moveToNext()) {
                val sourceId = rows.stringOr("id", "")
                require(sourceId.isNotBlank() && ids.size < 100_000 && ids.add(sourceId))
                val created = rows.longOr("create_at", 0L)
                val nodes = mutableListOf<MessageNode>()
                if (split) {
                    db.rawQuery(
                        "SELECT id,messages,select_index FROM message_node WHERE conversation_id=? ORDER BY node_index,id",
                        arrayOf(sourceId),
                    ).use { records ->
                        while (records.moveToNext()) {
                            decoder.node(
                                sourceId, records.stringOr("id", ""), nodes.size,
                                JsonInstant.parseToJsonElement(records.stringOr("messages", "")).jsonArray,
                                records.intOr("select_index", 0), created, split = true,
                            )?.let(nodes::add)
                        }
                    }
                }
                if (nodes.isEmpty() && "nodes" in columns) {
                    db.rawQuery("SELECT nodes FROM ConversationEntity WHERE id=?", arrayOf(sourceId)).use { old ->
                        check(old.moveToFirst())
                        val raw = old.stringOr("nodes", "[]").ifBlank { "[]" }
                        for (item in JsonInstant.parseToJsonElement(raw).jsonArray) {
                            val node = item.jsonObject
                            decoder.node(
                                sourceId, node.string("id") ?: "legacy-${nodes.size}", nodes.size,
                                node.getValue("messages").jsonArray, node.int("selectIndex") ?: node.int("select_index") ?: 0,
                                created, split = false,
                            )?.let(nodes::add)
                        }
                    }
                }
                conversations += Conversation(
                    id = stableUuid("rikkahub:conversation:$sourceId"), assistantId = assistantId,
                    title = rows.stringOr("title", "").ifBlank { "RikkaHub 对话" }, messageNodes = nodes,
                    createAt = Instant.ofEpochMilli(created), updateAt = Instant.ofEpochMilli(rows.longOr("update_at", created)),
                    isPinned = rows.intOr("is_pinned", 0) != 0,
                    chatSuggestions = rows.stringOr("suggestions", "[]").let { raw ->
                        runCatching { JsonInstant.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
                    },
                )
            }
        }
        OtherAppChatPayload(
            OtherAppBackupType.RIKKAHUB, conversations, alternatives = decoder.alternatives,
            rikkaSchema = schema, placeholderParts = decoder.placeholders,
        )
    }

    /** Decode chat fields independently of the source app's polymorphic tool/attachment classes. */
    private class RikkaMessages {
        var alternatives = 0
        var placeholders = 0
        private var total = 0

        fun node(
            chat: String, key: String, index: Int, revisions: JsonArray, selected: Int, created: Long, split: Boolean,
        ): MessageNode? {
            if (revisions.isEmpty()) return null
            require(key.isNotBlank() && revisions.size <= 2_000_000 - total)
            total += revisions.size
            alternatives += revisions.size - 1
            // Preserve the 2.5.9–15 ID mapping, including the inner namespace used for split tables.
            val nodeId = if (split) stableUuid("rikkahub:node:$key").toString() else key
            val messages = revisions.mapIndexed { version, revision ->
                val row = revision.jsonObject
                val rawId = row.string("id").orEmpty().ifBlank { "$key:$index:$version" }
                val id = if (split) stableUuid("rikkahub:message:$chat:$rawId").toString() else rawId
                val role = when (row.string("role")?.lowercase()) {
                    "user" -> MessageRole.USER
                    "assistant" -> MessageRole.ASSISTANT
                    "system" -> MessageRole.SYSTEM
                    "tool" -> MessageRole.TOOL
                    else -> error("不支持该 RikkaHub 消息角色")
                }
                val time = row.string("createdAt")
                val instant = time?.let(::parseTimestamp) ?: Instant.ofEpochMilli(created)
                val local = time?.let { runCatching { kotlinx.datetime.LocalDateTime.parse(it) }.getOrNull() }
                val parts = row.getValue("parts").jsonArray.map { part ->
                    val p = part.jsonObject
                    when (p.string("type")) {
                        "text" -> UIMessagePart.Text(requireNotNull(p.string("text")))
                        "reasoning" -> {
                            val start = p.string("createdAt")?.let(::parseTimestamp) ?: instant
                            val end = p.string("finishedAt")?.let(::parseTimestamp) ?: start
                            UIMessagePart.Reasoning(
                                requireNotNull(p.string("reasoning")),
                                createdAt = KotlinInstant.fromEpochMilliseconds(start.toEpochMilli()),
                                finishedAt = KotlinInstant.fromEpochMilliseconds(end.toEpochMilli()),
                            )
                        }
                        "voice_message" -> placeholder("[语音未随聊天迁移]" + p.string("transcript")?.let { "\n$it" }.orEmpty())
                        "image" -> placeholder("[图片未随聊天迁移]")
                        "document", "file", "video", "audio" -> placeholder("[附件未随聊天迁移]")
                        "tool", "tool_call", "tool_result" -> placeholder("[历史工具记录，未导入参数和结果]")
                        else -> placeholder("[未支持的消息片段]")
                    }
                }.ifEmpty { listOf(placeholder("[空消息]")) }
                UIMessage(
                    id = stableUuid("rikkahub:message:$chat:$id"), role = role, parts = parts,
                    createdAt = local ?: localDateTime(instant),
                    finishedAt = row.string("finishedAt")?.let { value ->
                        runCatching { kotlinx.datetime.LocalDateTime.parse(value) }.getOrNull()
                            ?: parseTimestamp(value)?.let(::localDateTime)
                    },
                    modelId = row.string("modelId")?.let { runCatching { Uuid.parse(it) }.getOrNull() },
                    translation = row.string("translation"),
                    usage = row["usage"]?.let { runCatching { JsonInstant.decodeFromString<TokenUsage>(it.toString()) }.getOrNull() },
                )
            }
            return MessageNode(
                id = stableUuid("rikkahub:node:$chat:$index:$nodeId"), messages = messages,
                selectIndex = selected.coerceIn(messages.indices),
            )
        }

        private fun placeholder(text: String): UIMessagePart.Text {
            placeholders++
            return UIMessagePart.Text(text)
        }
    }

    private fun parseOperit2(file: File, assistantId: Uuid): OtherAppChatPayload = readDatabase(file) { db ->
        require(db.hasTable("chats") && db.hasTable("messages") && db.hasTable("message_parts")) {
            "Operit 2 database schema not recognized"
        }
        val conversations = mutableListOf<Conversation>()
        db.rawQuery("SELECT * FROM chats ORDER BY displayOrder, createdAt", null).use { chats ->
            while (chats.moveToNext()) {
                val sourceId = chats.stringOr("id", "")
                if (sourceId.isBlank()) continue
                val nodes = mutableListOf<MessageNode>()
                db.rawQuery("SELECT * FROM messages WHERE chatId=? ORDER BY orderIndex, timestamp, messageId", arrayOf(sourceId)).use { messages ->
                    while (messages.moveToNext()) {
                        val timestamp = messages.longOr("timestamp", 0L)
                        val selected = messages.intOr("selectedVariantIndex", 0)
                        val variants = mutableListOf<Int>()
                        if (db.hasTable("message_variants")) {
                            db.rawQuery("SELECT variantIndex FROM message_variants WHERE chatId=? AND messageTimestamp=? ORDER BY variantIndex", arrayOf(sourceId, timestamp.toString())).use { rows ->
                                while (rows.moveToNext()) variants += rows.getInt(0)
                            }
                        }
                        if (selected !in variants) variants += selected
                        val candidateIndexes = variants.distinct().sorted()
                        val messagesForNode = candidateIndexes.mapIndexed { index, variant ->
                            val parts = mutableListOf<UIMessagePart>()
                            db.rawQuery(
                                "SELECT kind,content,toolCallId,toolName,attributesJson,argumentsJson,sequence FROM message_parts " +
                                    "WHERE chatId=? AND messageTimestamp=? AND variantIndex=? ORDER BY sequence",
                                arrayOf(sourceId, timestamp.toString(), variant.toString()),
                            ).use { partRows ->
                                while (partRows.moveToNext()) parts += operitPart(
                                    kind = partRows.stringOr("kind", "text"), content = partRows.stringOr("content", ""),
                                    callId = partRows.stringOr("toolCallId", ""), toolName = partRows.stringOr("toolName", ""),
                                    attrs = partRows.stringOr("attributesJson", "{}"), args = partRows.stringOr("argumentsJson", "{}"),
                                    stable = "$sourceId:$timestamp:$variant:${partRows.longOr("sequence", 0L)}",
                                )
                            }
                            val role = roleFromSender(messages.stringOr("sender", "assistant"))
                            UIMessage(
                                id = stableUuid("operit2:message:$sourceId:$timestamp:$variant:$index"),
                                role = role,
                                parts = parts,
                                createdAt = localDateTime(Instant.ofEpochMilli(timestamp)),
                                usage = TokenUsage(
                                    promptTokens = messages.intOr("inputTokens", 0),
                                    completionTokens = messages.intOr("outputTokens", 0),
                                    cachedTokens = messages.intOr("cachedInputTokens", 0),
                                    totalTokens = messages.intOr("inputTokens", 0) + messages.intOr("outputTokens", 0),
                                ).takeIf { it.promptTokens + it.completionTokens + it.cachedTokens + it.totalTokens > 0 },
                            )
                        }
                        nodes += MessageNode(
                            id = stableUuid("operit2:node:$sourceId:$timestamp"),
                            messages = messagesForNode,
                            selectIndex = candidateIndexes.indexOf(selected).coerceAtLeast(0),
                        )
                    }
                }
                val created = chats.longOr("createdAt", 0L)
                conversations += Conversation(
                    id = stableUuid("operit2:conversation:$sourceId"), assistantId = assistantId,
                    title = chats.stringOr("title", "Operit 2 对话").ifBlank { "Operit 2 对话" },
                    messageNodes = nodes, createAt = Instant.ofEpochMilli(created),
                    updateAt = Instant.ofEpochMilli(chats.longOr("updatedAt", created)),
                    isPinned = chats.intOr("pinned", 0) != 0,
                )
            }
        }
        OtherAppChatPayload(OtherAppBackupType.OPERIT2_SNAPSHOT, conversations,
            alternatives = conversations.sumOf { c -> c.messageNodes.sumOf { (it.messages.size - 1).coerceAtLeast(0) } })
    }

    private fun operitPart(kind: String, content: String, callId: String, toolName: String,
                           attrs: String, args: String, stable: String): UIMessagePart {
        val metadata = runCatching { JsonInstant.parseToJsonElement(attrs) as? JsonObject }.getOrNull()
        return when (kind.lowercase()) {
            "text" -> UIMessagePart.Text(content, metadata)
            "reasoning", "thinking" -> UIMessagePart.Reasoning(content, metadata = metadata)
            "tool", "tool_call", "toolcall", "tool_result", "toolresult" -> UIMessagePart.Text("[历史工具记录 $toolName]\n$args\n$content", metadata)
            "image", "video", "audio", "document", "voice_message" -> UIMessagePart.Text("[Operit 媒体附件未随聊天记录迁移]", metadata)
            else -> UIMessagePart.Text(content.ifBlank { "[$kind]" }, metadata)
        }
    }

    private fun roleFromSender(sender: String): MessageRole = when (sender.lowercase()) {
        "user" -> MessageRole.USER
        "system" -> MessageRole.SYSTEM
        "tool" -> MessageRole.TOOL
        else -> MessageRole.ASSISTANT
    }

    private inline fun <T> readDatabase(file: File, block: (SQLiteDatabase) -> T): T {
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        return try { block(db) } finally { db.close() }
    }

    private fun SQLiteDatabase.hasTable(name: String): Boolean = rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1", arrayOf(name),
    ).use { it.moveToFirst() }

    private fun Cursor.index(name: String): Int = getColumnIndex(name)
    private fun Cursor.stringOr(name: String, default: String): String = index(name).takeIf { it >= 0 && !isNull(it) }?.let(::getString) ?: default
    private fun Cursor.longOr(name: String, default: Long): Long = index(name).takeIf { it >= 0 && !isNull(it) }?.let(::getLong) ?: default
    private fun Cursor.intOr(name: String, default: Int): Int = index(name).takeIf { it >= 0 && !isNull(it) }?.let(::getInt) ?: default

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    private fun parseTimestamp(raw: String?): Instant? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(raw).atZone(ZoneId.systemDefault()).toInstant() }.getOrNull()
    }
    private fun localDateTime(time: Instant) = KotlinInstant.fromEpochMilliseconds(time.toEpochMilli())
        .toLocalDateTime(TimeZone.currentSystemDefault())
    private fun stableUuid(value: String): Uuid = Uuid.parse(UUID.nameUUIDFromBytes(value.toByteArray(StandardCharsets.UTF_8)).toString())
}
