package me.rerere.rikkahub.data.sync.importer

import java.net.URLDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Only rebase file references whose bytes are present in the selected archive. */
internal class BackupFileLinks(
    private val filesDir: String,
    private val packageName: String,
    private val entries: Set<String>,
) {
    private val privatePath = Regex(
        """(file://|file:)?/data/(?:user/\d+|data)/me\.rerere\.orangechat(?:\.debug)?/files/((?:upload|skills)/.+)"""
    )
    private val provider = Regex(
        """content://me\.rerere\.orangechat(?:\.debug)?\.fileprovider/upload/((?:upload|skills)/.+)"""
    )
    private val pathFields = setOf(
        "url", "uri", "path", "customFontPath", "inputBackgroundPath", "userAvatarFramePath",
        "aiAvatarFramePath", "drawerBackgroundPath", "userBubbleImagePath", "assistantBubbleImagePath",
    )
    var missing = 0
        private set

    fun rewrite(value: String): String {
        val file = privatePath.matchEntire(value)
        val content = provider.matchEntire(value)
        val suffix = file?.groupValues?.get(2) ?: content?.groupValues?.get(1) ?: return value
        val scheme = file?.groupValues?.get(1).orEmpty()
        val relative = if (scheme.isNotEmpty() || content != null) {
            runCatching { URLDecoder.decode(suffix.replace("+", "%2B"), "UTF-8") }.getOrNull()
        } else suffix
        if (relative == null || relative !in entries || relative.split('/').any { it == "." || it == ".." }) {
            missing++
            return value
        }
        return if (content != null) "content://$packageName.fileprovider/upload/$suffix"
        else "$scheme$filesDir/$suffix"
    }

    fun json(raw: String, pathArray: Boolean = false): String {
        if (!raw.contains("me.rerere.orangechat")) return raw
        var changed = false
        fun visit(node: JsonElement, isPath: Boolean, depth: Int): JsonElement {
            require(depth <= 128)
            return when (node) {
                is JsonObject -> JsonObject(node.mapValues { (key, item) -> visit(item, key in pathFields, depth + 1) })
                is JsonArray -> JsonArray(node.map { visit(it, isPath, depth + 1) })
                is JsonPrimitive -> {
                    if (!isPath || !node.isString) return node
                    val next = rewrite(node.content)
                    if (next == node.content) return node
                    changed = true
                    JsonPrimitive(next)
                }
            }
        }
        val edited = visit(Json.parseToJsonElement(raw), pathArray, 0)
        return if (changed) edited.toString() else raw
    }
}
