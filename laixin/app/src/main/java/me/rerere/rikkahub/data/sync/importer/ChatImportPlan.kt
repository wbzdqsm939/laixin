package me.rerere.rikkahub.data.sync.importer

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.uuid.Uuid
import kotlinx.coroutines.ensureActive
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant

/** A header never carries message bodies. The Android preview uses the disk sink, not a List of chats. */
internal interface ChatReceiver {
    fun begin(header: Conversation)
    fun node(node: MessageNode)
    fun end()
}

internal data class ChatCounts(val chats: Int, val nodes: Int, val messages: Int) {
    val alternatives get() = messages - nodes
}

private class Counter {
    var chats = 0
    var nodes = 0
    var messages = 0
    fun add(node: MessageNode) {
        check(node.messages.isNotEmpty() && node.selectIndex in node.messages.indices)
        nodes++
        messages += node.messages.size
    }
    fun snapshot() = ChatCounts(chats, nodes, messages)
}

// The source ZIP and SQLite files (possibly containing credentials) never survive a preview.
// Only sanitized records for new chats enter the anonymous, application-private stream below.
internal class ChatImportPlan private constructor(
    val assistantId: Uuid,
    val total: ChatCounts,
    val pending: ChatCounts,
    val skippedMessages: Int,
    val rikkaSchema: Int?,
    val kelivoFormat: Int?,
    val placeholderParts: Int,
    private val input: FileInputStream,
    private val checksum: Long,
) : Closeable {
    override fun close() = input.close()

    /** Called exactly once, inside one Room transaction. A short read or discrepancy rolls it back. */
    suspend fun replay(
        addHeader: suspend (Conversation) -> Boolean,
        addNode: suspend (Conversation, Int, MessageNode) -> Unit,
    ): ChatCounts {
        val crc = CRC32()
        val read = Counter()
        val inserted = Counter()
        val context = coroutineContext
        DataInputStream(CheckedInputStream(input.buffered(), crc)).use { stream ->
            var chat: Conversation? = null
            var position = 0
            var insert = false
            while (true) {
                context.ensureActive()
                when (stream.readUnsignedByte()) {
                    HEADER -> {
                        check(chat == null && ++read.chats <= pending.chats)
                        val next = JsonInstant.decodeFromString<Conversation>(stream.record())
                        check(next.assistantId == assistantId && next.messageNodes.isEmpty())
                        chat = next
                        position = 0
                        insert = addHeader(next)
                        if (insert) inserted.chats++
                    }
                    NODE -> {
                        val current = checkNotNull(chat)
                        val node = JsonInstant.decodeFromString<MessageNode>(stream.record())
                        read.add(node)
                        check(read.nodes <= pending.nodes && read.messages <= pending.messages)
                        if (insert) {
                            addNode(current, position, node)
                            inserted.add(node)
                        }
                        position++
                    }
                    END_CHAT -> {
                        checkNotNull(chat)
                        chat = null
                    }
                    END_FILE -> {
                        check(chat == null && stream.read() == -1 && read.snapshot() == pending && crc.value == checksum)
                        context.ensureActive()
                        return inserted.snapshot()
                    }
                    else -> error("预览数据损坏")
                }
            }
        }
    }

    companion object {
        private const val HEADER = 1
        private const val NODE = 2
        private const val END_CHAT = 3
        private const val END_FILE = 4
        private const val MAX_RECORD = 16 * 1024 * 1024

        private fun DataInputStream.record(): String {
            val n = readInt()
            check(n in 1..MAX_RECORD)
            return ByteArray(n).also { readFully(it) }.decodeToString(throwOnInvalidSequence = true)
        }

        fun create(
            directory: File, assistant: Uuid, existing: Set<String>, checkActive: () -> Unit,
            parse: (ChatReceiver) -> OtherAppChatPayload,
        ): ChatImportPlan {
            val file = importStep(ChatImportIssue.STAGE) { File.createTempFile("plan-", ".tmp", directory) }
            var owned: FileInputStream? = null
            try {
                val total = Counter()
                val pending = Counter()
                val checksum = CRC32()
                val seen = hashSetOf<Uuid>()
                val output = importStep(ChatImportIssue.STAGE) {
                    DataOutputStream(CheckedOutputStream(file.outputStream().buffered(65536), checksum))
                }
                val summary = output.use { stream ->
                    val reader = FileInputStream(file)
                    owned = reader
                    // Linux/Android keeps the descriptor valid and discards it even on process death.
                    checkImport(file.delete(), ChatImportIssue.STAGE)
                    var inChat = false
                    var include = false
                    var budget = 0L
                    var bytes = 0L
                    fun write(tag: Int, value: String) = importStep(ChatImportIssue.STAGE) {
                        val encoded = value.encodeToByteArray()
                        checkImport(encoded.size in 1..MAX_RECORD, ChatImportIssue.RECORD_SIZE)
                        bytes += encoded.size + 5L
                        checkImport(bytes <= BackupFileInspector.MAX_BYTES, ChatImportIssue.ENTRY_SIZE)
                        budget -= encoded.size + 5L
                        if (budget < 0) {
                            checkImportSpace(directory.usableSpace, encoded.size + 65536L)
                            budget = 4 * MIB
                        }
                        stream.writeByte(tag)
                        stream.writeInt(encoded.size)
                        stream.write(encoded)
                    }
                    val sink = object : ChatReceiver {
                        override fun begin(header: Conversation) {
                            checkActive()
                            check(!inChat && header.messageNodes.isEmpty() && header.assistantId == assistant)
                            check(++total.chats <= 100_000 && seen.add(header.id))
                            inChat = true
                            include = header.id.toString() !in existing
                            if (include) {
                                write(HEADER, JsonInstant.encodeToString(header))
                                pending.chats++
                            }
                        }
                        override fun node(node: MessageNode) {
                            checkActive()
                            check(inChat && node.messages.none { it.hasBase64Part() })
                            total.add(node)
                            check(total.messages <= 2_000_000)
                            if (include) {
                                write(NODE, JsonInstant.encodeToString(node))
                                pending.add(node)
                            }
                        }
                        override fun end() {
                            check(inChat)
                            if (include) stream.writeByte(END_CHAT)
                            inChat = false
                        }
                    }
                    val info = parse(sink)
                    // The two Operit readers still return lists.
                    for (chat in info.conversations) {
                        sink.begin(chat.copy(messageNodes = emptyList()))
                        chat.messageNodes.forEach(sink::node)
                        sink.end()
                    }
                    check(!inChat)
                    stream.writeByte(END_FILE)
                    info
                }
                checkActive()
                return ChatImportPlan(
                    assistant, total.snapshot(), pending.snapshot(), summary.skippedMessages,
                    summary.rikkaSchema, summary.kelivoFormat, summary.placeholderParts,
                    checkNotNull(owned), checksum.value,
                ).also { owned = null }
            } finally {
                owned?.close()
                file.delete()
            }
        }
    }
}
