/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.data.service

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.ExternalMemory

/** Owned by a single Dashboard screen. Neither the password nor the session is serialized. */
internal class OmbreBrainService(
    config: ExternalMemory,
    private val transport: suspend (String, String?, String?) -> Reply = ::request,
) {
    class Reply(val code: Int, val body: String, val session: String? = null)
    class Failure(val reason: String, val expired: Boolean = false) : IOException(reason)
    data class Bucket(
        val id: String, val title: String, val content: String, val domain: String, val importance: Double?,
        val created: String, val tags: List<String>, val pinned: Boolean, val locked: Boolean,
        val valence: Double?, val arousal: Double?, val why: String,
        val related: List<String> = emptyList(),
    )
    data class Node(val id: String, val title: String, val freq: Int, val ids: List<String>, val anchor: Boolean)
    data class Edge(val from: String, val to: String, val weight: Float)
    data class Network(val nodes: List<Node>, val edges: List<Edge>)
    private val base = requireNotNull(ObPolicy.root(config.endpoint))
    private var session: String? = null
    fun clear() { session = null }
    suspend fun login(password: String) {
        require(password.isNotBlank())
        clear()
        val data = buildJsonObject { put("password", password) }.toString()
        val reply = transport("$base/auth/login", data, null)
        checkStatus(reply.code, true)
        session = reply.session?.takeIf { it.startsWith("ombre_session=") && it.substringAfter('=').isNotBlank() }
            ?: throw Failure("未收到管理会话，请检查 OB 版本和反向代理")
    }
    private fun checkStatus(code: Int, login: Boolean = false) {
        if (code in 200..299) return
        val denied = code == 401 || code == 403
        val message = when {
            denied && login -> "登录未通过，请检查管理密码"
            denied -> "会话已过期，请重新登录"
            code == 429 -> "请求过多，请稍后再试"
            code in 300..399 -> "服务器要求跳转，请直接填写最终 HTTPS 地址"
            code == 404 -> "找不到记忆或接口，请检查地址和 OB 版本"
            else -> "OB 请求失败（HTTP $code）"
        }
        throw Failure(message, denied)
    }
    private suspend fun get(path: String): JsonElement {
        val token = session ?: throw Failure("请先登录", true)
        val r = transport(base + path, null, token)
        checkStatus(r.code)
        return withContext(Dispatchers.Default) { Json.parseToJsonElement(r.body) }
    }
    suspend fun buckets(query: String = ""): List<Bucket> = withContext(Dispatchers.Default) {
        val path = if (query.isBlank()) "/api/buckets?sort=created_desc" else "/api/search?q=${encode(query)}"
        get(path).jsonArray.mapNotNull { (it as? JsonObject)?.let(::parse) }.distinctBy { it.id }
    }
    suspend fun detail(id: String): Bucket {
        require(id.isNotBlank() && id !in setOf(".", "..") && '/' !in id && '\\' !in id)
        val raw = get("/api/bucket/${encode(id)}").jsonObject
        return parse(raw["bucket"] as? JsonObject ?: raw)?.takeIf { it.id == id } ?: throw Failure("记忆详情不匹配")
    }
    suspend fun network(): Network = withContext(Dispatchers.Default) {
        val obj = get("/api/network").jsonObject
        val nodes = obj.getValue("nodes").jsonArray.mapNotNull { value ->
            val n = value as? JsonObject ?: return@mapNotNull null
            val id = n.str("id").ifBlank { return@mapNotNull null }
            val ids = n.strings("buckets").distinct()
            Node(id, n.str("label").ifBlank { n.str("name").ifBlank { id } },
                (n.str("freq").toIntOrNull() ?: ids.size).coerceAtLeast(1), ids, n.str("anchor") == "true")
        }.distinctBy { it.id }.sortedWith(compareByDescending<Node> { it.anchor }.thenByDescending { it.freq }.thenBy { it.id })
        val valid = nodes.map { it.id }.toSet()
        val edges = (obj["edges"] ?: obj.getValue("links")).jsonArray.mapNotNull { value ->
            val e = value as? JsonObject ?: return@mapNotNull null
            val a = e.str("source").ifBlank { e.str("from") }
            val b = e.str("target").ifBlank { e.str("to") }
            if (a == b || a !in valid || b !in valid) null
            else Edge(a, b, e.str("weight").toFloatOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 1f)
        }.sortedByDescending { it.weight }
        Network(nodes, edges)
    }
    private fun parse(raw: JsonObject): Bucket? {
        val id = raw.str("id").takeIf { it.isNotBlank() } ?: return null
        val meta = raw["metadata"] as? JsonObject ?: raw["meta"] as? JsonObject
        val o = JsonObject(meta.orEmpty() + raw)
        val locked = o.str("letter_locked") == "true"
        fun number(key: String) = o.str(key).toDoubleOrNull()?.takeIf { it.isFinite() }
        val title = o.str("name").ifBlank { o.str("label").ifBlank { id } }
        if (locked) return Bucket(id, "尚未到开启时间", "这封信仍在保密期内。", "信件", null,
            o.str("created"), emptyList(), false, true, null, null, "")
        return Bucket(id, title, o.str("content").ifBlank { o.str("content_preview").ifBlank { o.str("display_content") } },
            o.strings("domain").joinToString(" · "), number("importance"), o.str("created"), o.strings("tags"),
            o.str("pinned") == "true", false, number("valence"), number("arousal"), o.str("why_remembered"),
            o.strings("related_bucket").filter { it.length in 2..128 && it != id })
    }
    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.strings(key: String) = ((this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?: str(key).split(',')).map { it.trim() }.filter { it.isNotEmpty() }
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

private suspend fun request(url: String, payload: String?, session: String?): OmbreBrainService.Reply = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.connectTimeout = 7000
        c.readTimeout = 12000
        c.setRequestProperty("Accept", "application/json")
        if (session != null) c.setRequestProperty("Cookie", session)
        if (payload != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val bytes = payload.toByteArray()
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
        }
        val code = c.responseCode
        val token = if (payload == null) null else c.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }
            .flatMap { it.value.orEmpty() }.map { it.substringBefore(';').trim() }.firstOrNull { it.startsWith("ombre_session=") }
        val text = if (payload != null || code !in 200..299) "" else c.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > 12 * 1024 * 1024) throw OmbreBrainService.Failure("数据超过 12 MB，请缩小检索范围")
                out.write(buffer, 0, n)
            }
            out.toString("UTF-8")
        }
        OmbreBrainService.Reply(code, text, token)
    } finally { c.disconnect() }
}
