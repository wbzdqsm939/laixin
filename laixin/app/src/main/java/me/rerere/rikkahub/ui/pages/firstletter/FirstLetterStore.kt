package me.rerere.rikkahub.ui.pages.firstletter

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal enum class LetterInterest(val id: String, val title: String) {
    DAILY("daily", "陪伴与日常"),
    LEARNING("learning", "学习与创作"),
    WORK("work", "工作与效率"),
    DEVELOPMENT("development", "开发与探索"),
}

/** 空列表仅表示明确点了「暂时跳过」，网页的「继续」不能提交空值或任意字符串。 */
internal fun parseLetterInterests(payload: String): List<LetterInterest>? {
    if (payload.length !in 1..128) return null
    val ids = runCatching { Json.decodeFromString<List<String>>(payload) }.getOrNull() ?: return null
    val known = LetterInterest.entries.filter { it.id in ids }
    return known.takeIf { it.isNotEmpty() && it.size == ids.size }
}

/**
 * 未登记 ≠ 新用户。旧版本已同意协议的人没有此文件，不能在升级时给他们补放动画。
 * 仅首次明确接受协议的路径登记 false（待收信），在写入协议同意之前落盘，进程退出仍可重试。
 * true（已收下或跳过）是终态；和模型、聊天备份、应用更新各自独立。调用方在 IO 线程访问。
 */
internal class FirstLetterStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("laixin_first_letter", Context.MODE_PRIVATE)
    )

    fun beginIfNew(previousAcceptance: Int): Boolean = synchronized(prefs) {
        if (previousAcceptance != 0 || prefs.getBoolean(COMPLETED, false)) return@synchronized true
        // 之前写入若失败，SharedPreferences 的内存值可能已改变；允许再次提交待收信。
        prefs.edit().putBoolean(COMPLETED, false).commit()
    }

    fun shouldShow(): Boolean = !prefs.getBoolean(COMPLETED, true)

    fun needsLetter(accepted: Boolean): Boolean = !accepted || shouldShow()

    fun finish(selection: List<LetterInterest>, accepted: Boolean): Boolean = synchronized(prefs) {
        if (!accepted) return@synchronized false
        if (!shouldShow()) return@synchronized prefs.getBoolean(COMPLETED, false)
        val ids = LetterInterest.entries.filter { it in selection }.map { it.id }
        prefs.edit()
            .putString(SELECTION, Json.encodeToString(ids))
            .putBoolean(SKIPPED, ids.isEmpty())
            .putBoolean(COMPLETED, true)
            .commit()
    }

    fun savedSelectionJson(): String = prefs.getString(SELECTION, "[]") ?: "[]"
    fun wasSkipped(): Boolean = prefs.getBoolean(SKIPPED, false)

    private companion object {
        const val COMPLETED = "completed_v1"
        const val SELECTION = "preferences_v1"
        const val SKIPPED = "skipped_v1"
    }
}
