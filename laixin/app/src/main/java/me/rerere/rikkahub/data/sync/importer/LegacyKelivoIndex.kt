package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.io.RandomAccessFile
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.utils.JsonInstant

/** Pre-SQLite backups store two arrays in arbitrary order. Index individual objects in a
 * private scratch file, keeping only IDs and offsets in memory. Tool events are not indexed as content. */
internal class LegacyKelivoIndex private constructor(
    private val records: RandomAccessFile,
    private val checkActive: () -> Unit,
) {
    private val chats = mutableListOf<Long>()
    private data class Ref(val offset: Long, val group: String)
    private val messages = hashMapOf<String, Ref>()
    private val tools = hashSetOf<String>()
    private var next = 0L
    private var budget = 0L
    val unreferenced get() = messages.size
    val conversations get() = chats.asSequence().map(::read)
    fun group(id: String) = messages[id]?.group
    fun take(id: String): JsonObject? = messages.remove(id)?.offset?.let(::read)
    fun hasTool(id: String) = id in tools

    private fun read(offset: Long): JsonObject {
        checkActive()
        records.seek(offset)
        val size = records.readInt()
        check(size in 1..MAX_BYTES)
        val bytes = ByteArray(size)
        records.readFully(bytes)
        return JsonInstant.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    private fun store(dir: File, item: JsonObject): Long {
        val bytes = item.toString().encodeToByteArray()
        checkImport(bytes.size in 1..MAX_BYTES, ChatImportIssue.RECORD_SIZE)
        val offset = next
        next += bytes.size + 4L
        budget -= bytes.size + 4L
        if (budget < 0) {
            checkImportSpace(dir.usableSpace, bytes.size.toLong() + 4)
            budget = 4 * MIB
        }
        records.writeInt(bytes.size)
        records.write(bytes)
        return offset
    }

    private val objects = ListSerializer(JsonObject.serializer()).descriptor
    private val eventMap = MapSerializer(String.serializer(), JsonArray.serializer()).descriptor

    private inner class Section(private val isChat: Boolean, private val directory: File) : DeserializationStrategy<Unit> {
        override val descriptor = objects
        override fun deserialize(decoder: Decoder) = decoder.decodeStructure(descriptor) {
            while (true) {
                checkActive()
                val index = decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                val item = decodeSerializableElement(descriptor, index, JsonObject.serializer())
                val id = (item["id"] as? JsonPrimitive)?.contentOrNull
                require(!id.isNullOrBlank())
                if (isChat) {
                    require(chats.size < 100_000)
                    chats.add(store(directory, item))
                } else {
                    require(messages.size < 2_000_000 && id !in messages)
                    val group = (item["groupId"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: id
                    messages[id] = Ref(store(directory, item), group)
                }
            }
        }
    }

    private inner class Events : DeserializationStrategy<Unit> {
        override val descriptor = eventMap
        override fun deserialize(decoder: Decoder) = decoder.decodeStructure(descriptor) {
            while (true) {
                checkActive()
                val index = decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                val key = decodeStringElement(descriptor, index)
                val valueIndex = decodeElementIndex(descriptor)
                require(valueIndex == index + 1)
                val events = decodeSerializableElement(descriptor, valueIndex, JsonArray.serializer())
                require(tools.size < 2_000_000)
                if (events.isNotEmpty()) tools.add(key)
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private inner class Root(private val directory: File) : DeserializationStrategy<Unit> {
        override val descriptor = buildClassSerialDescriptor("KelivoLegacy") {
            element("conversations", objects)
            element("messages", objects)
            element("toolEvents", eventMap, isOptional = true)
            element("version", JsonPrimitive.serializer().descriptor, isOptional = true)
        }
        override fun deserialize(decoder: Decoder) = decoder.decodeStructure(descriptor) {
            val seen = mutableSetOf<Int>()
            while (true) {
                checkActive()
                val index = decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                require(seen.add(index))
                when (index) {
                    0, 1 -> decodeSerializableElement(descriptor, index, Section(index == 0, directory))
                    2 -> decodeNullableSerializableElement(descriptor, index, Events())
                    3 -> {
                        val version = decodeSerializableElement(descriptor, index, JsonPrimitive.serializer())
                        checkImport(version.contentOrNull.let { it == null || it == "1" }, ChatImportIssue.MANIFEST)
                    }
                    else -> error("旧版备份结构异常")
                }
            }
            require(0 in seen && 1 in seen)
        }
    }

    companion object {
        private const val MAX_BYTES = 16 * 1024 * 1024

        @OptIn(ExperimentalSerializationApi::class)
        fun <T> load(file: File, checkActive: () -> Unit, consume: (LegacyKelivoIndex) -> T): T {
            val directory = checkNotNull(file.parentFile)
            val scratch = File.createTempFile("legacy-", ".temp", directory)
            try {
                RandomAccessFile(scratch, "rw").use { records ->
                    checkImport(scratch.delete(), ChatImportIssue.STAGE)
                    val index = LegacyKelivoIndex(records, checkActive)
                    file.inputStream().buffered().use { stream ->
                        stream.mark(3)
                        if (stream.read() != 0xef || stream.read() != 0xbb || stream.read() != 0xbf) stream.reset()
                        JsonInstant.decodeFromStream(index.Root(directory), stream)
                    }
                    return consume(index)
                }
            } finally {
                scratch.delete()
            }
        }
    }
}
