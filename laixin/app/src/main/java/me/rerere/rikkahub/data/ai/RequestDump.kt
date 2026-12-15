/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import me.rerere.ai.ui.UIMessage
import java.io.File
import java.security.MessageDigest

/**
 * 诊断专用：把真正发出去的请求逐条序列化落盘，并与上一次请求逐条比对。
 *
 * 目的只有一件事——回答“两次请求之间到底哪一条消息变了”。
 * 只序列化会被发送的内容（role / parts / annotations），刻意排除 id、createdAt、
 * usage、modelId、translation 这些本地元数据，避免误报。
 *
 * 2026-12-08 曾按计划整份删除；2026-12-09 按用户要求恢复：
 * 项目没完工之前每个新功能都可能动到请求前缀，这份诊断要一直留着。
 */
object RequestDump {
    private const val TAG = "RequestDump"
    private const val MAX_FILES = 6
    private const val DIFF_WINDOW = 120
    private const val SHORT_HASH = 12

    @Volatile
    private var previous: List<String>? = null

    @Volatile
    private var previousAt: Long = 0L

    private var round = 0

    /**
     * 记录一次请求并与上一次比对。
     *
     * @return 可以直接塞进请求头的短摘要，例如 "d=ok" / "d=idx3" / "d=+2"
     */
    fun record(context: Context, messages: List<UIMessage>): String {
        return try {
            doRecord(context, messages)
        } catch (e: Throwable) {
            // 诊断代码绝不能影响正常生成
            Log.w(TAG, "record failed", e)
            "d=err"
        }
    }

    private fun doRecord(context: Context, messages: List<UIMessage>): String {
        val wire = messages.map { wireOf(it) }
        val hashes = wire.map { sha256(it).take(SHORT_HASH) }
        val prev = previous
        val prevHashes = prev?.map { sha256(it).take(SHORT_HASH) }

        val summary: String
        val detail: StringBuilder = StringBuilder()

        if (prev == null || prevHashes == null) {
            summary = "d=first"
            detail.appendLine("首条请求，暂无可对照。")
        } else {
            val minSize = minOf(prev.size, wire.size)
            var firstDiff = -1
            for (i in 0 until minSize) {
                if (prevHashes[i] != hashes[i]) {
                    firstDiff = i
                    break
                }
            }
            summary = when {
                firstDiff >= 0 -> "d=idx$firstDiff"
                wire.size == prev.size -> "d=ok"
                wire.size > prev.size -> "d=+${wire.size - prev.size}"
                else -> "d=-${prev.size - wire.size}"
            }

            detail.appendLine("上一轮条数=${prev.size} 本轮条数=${wire.size}")
            detail.appendLine("第一条不同=$firstDiff（-1 表示前缀完全一致）")
            if (firstDiff >= 0) {
                appendDivergence(detail, firstDiff, prev[firstDiff], wire[firstDiff])
                // 顺带把前后两条的角色打出来，方便看上下文位置
                if (firstDiff > 0) {
                    detail.appendLine("--- 上一条（index=${firstDiff - 1}）---")
                    detail.appendLine(prev[firstDiff - 1].take(200))
                }
            }
        }

        // 顺手抄一份到日志页：手机上翻 Android/data 进不去，日志页点开就能看
        try {
            me.rerere.common.android.Logging.log(
                "压缩诊断",
                buildString {
                    appendLine(summary)
                    for (i in 0 until minOf(4, wire.size)) {
                        appendLine("[$i] " + wire[i].replace("\n", "⏎").take(90))
                    }
                    appendLine()
                    append(detail)
                }
            )
        } catch (_: Throwable) {
            // 诊断代码不影响生成
        }

        writeFiles(context, wire, hashes, summary, detail.toString())

        Log.i(TAG, "summary=$summary $detail")

        previous = wire
        previousAt = System.currentTimeMillis()
        return summary
    }

    private fun appendDivergence(sb: StringBuilder, index: Int, a: String, b: String) {
        sb.appendLine("=== index=$index ===")
        val common = commonPrefixLength(a, b)
        sb.appendLine("公共前缀长度=$common / 上一轮长度=${a.length} 本轮长度=${b.length}")
        val from = (common - DIFF_WINDOW).coerceAtLeast(0)
        val aTo = (common + DIFF_WINDOW).coerceAtMost(a.length)
        val bTo = (common + DIFF_WINDOW).coerceAtMost(b.length)
        sb.appendLine("--- 上一轮 ---")
        sb.appendLine(if (from > 0) "…" else "")
        sb.appendLine(a.substring(from, aTo))
        sb.appendLine("--- 本轮 ---")
        sb.appendLine(if (from > 0) "…" else "")
        sb.appendLine(b.substring(from, bTo))
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    private fun writeFiles(
        context: Context,
        wire: List<String>,
        hashes: List<String>,
        summary: String,
        detail: String,
    ) {
        val dir = File(context.filesDir, "reqdump")
        if (!dir.exists()) dir.mkdirs()

        round++
        val stamp = System.currentTimeMillis()
        val file = File(dir, "round-${round}-$stamp.txt")
        file.bufferedWriter().use { w ->
            w.appendLine("# summary=$summary")
            w.appendLine("# at=$stamp")
            w.appendLine("# count=${wire.size}")
            w.appendLine()
            w.appendLine("## 与上一轮的差异")
            w.append(detail)
            w.appendLine()
            w.appendLine("## 完整请求内容")
            wire.forEachIndexed { i, s ->
                w.appendLine("--- [$i] ${hashes.getOrElse(i) { "" }} ---")
                w.appendLine(s)
            }
        }

        File(dir, "last-diff.txt").writeText("summary=$summary\nat=$stamp\n\n$detail")

        // 再往外部私有目录放一份，方便用文件管理器或数据线取走
        try {
            val extDir = File(context.getExternalFilesDir(null), "reqdump")
            if (!extDir.exists()) extDir.mkdirs()
            File(extDir, "last-diff.txt").writeText("summary=$summary\nat=$stamp\n\n$detail")
        } catch (_: Throwable) {
            // 没有外部存储也无所谓
        }

        // 只保留最近若干个，避免占满用户空间
        val rounds = dir.listFiles { f -> f.name.startsWith("round-") }
            ?.sortedBy { it.name } ?: return
        if (rounds.size > MAX_FILES) {
            rounds.dropLast(MAX_FILES).forEach { it.delete() }
        }
    }

    /** 只取会被发出去的内容，排除本地元数据，保证同一内容每次序列化结果一致。 */
    private fun wireOf(message: UIMessage): String = buildString {
        append("role=").append(message.role)
        append("|parts=")
        message.parts.forEachIndexed { i, part ->
            if (i > 0) append(" ;; ")
            append(part.toString())
        }
        if (message.annotations.isNotEmpty()) {
            append("|ann=")
            message.annotations.forEachIndexed { i, a ->
                if (i > 0) append(" ;; ")
                append(a.toString())
            }
        }
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }

    fun reset() {
        previous = null
        previousAt = 0L
        round = 0
    }
}
