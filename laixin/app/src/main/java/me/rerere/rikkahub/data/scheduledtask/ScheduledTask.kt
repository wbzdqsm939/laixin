/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.scheduledtask

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable

/**
 * 一条定时任务。
 *
 * 刻意不建 Room 表：新增表要写迁移，迁移写错会在升级时弄坏用户数据。
 * 这里用 SharedPreferences 存一份 JSON，最坏情况是任务列表丢了，重填即可。
 */
@Serializable
data class ScheduledTask(
    val id: String,
    val name: String,
    /** 到点后作为用户消息发给 AI 的内容 */
    val prompt: String,
    val hour: Int,
    val minute: Int,
    val repeat: Repeat = Repeat.DAILY,
    /** 1=周一 … 7=周日，仅 WEEKLY 使用 */
    val daysOfWeek: Set<Int> = emptySet(),
    /** 仅 ONCE 使用，yyyy-MM-dd */
    val date: String? = null,
    /** 活动日期范围，可空；包含结束当天 */
    val startDate: String? = null,
    val endDate: String? = null,
    /** 不打扰时段，HH:mm；跨零点（如 23:00–07:00）也支持 */
    val quietStart: String? = null,
    val quietEnd: String? = null,
    val enabled: Boolean = true,
    /** 执行助手与模型继承这个会话 */
    val assistantId: String,
    val conversationId: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastRunAt: Long? = null,
    val lastStatus: String? = null,
) {
    @Serializable
    enum class Repeat { ONCE, DAILY, WEEKLY }
}

object ScheduledTaskSchedule {
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** 最多往后找这么多天，找不到就不排（比如哪天都不匹配） */
    private const val SEARCH_DAYS = 400

    fun parseTime(text: String?): LocalTime? = runCatching {
        if (text.isNullOrBlank()) null else LocalTime.parse(text.trim(), TIME_FORMAT)
    }.getOrNull()

    fun parseDate(text: String?): LocalDate? = runCatching {
        if (text.isNullOrBlank()) null else LocalDate.parse(text.trim(), DATE_FORMAT)
    }.getOrNull()

    fun formatTime(time: LocalTime): String = time.format(TIME_FORMAT)

    fun formatDate(date: LocalDate): String = date.format(DATE_FORMAT)

    /**
     * 下一次该跑的时刻；不启用或永远不匹配时返回 null。
     *
     * 规则：落在不打扰时段的那一次直接跳过、不补跑——补跑会在开机后突然冒出几条陈年消息。
     */
    fun nextRun(task: ScheduledTask, now: LocalDateTime): LocalDateTime? {
        if (!task.enabled) return null
        if (task.hour !in 0..23 || task.minute !in 0..59) return null

        var day = now.toLocalDate()
        var candidate = day.atTime(task.hour, task.minute)
        if (!candidate.isAfter(now)) {
            day = day.plusDays(1)
            candidate = day.atTime(task.hour, task.minute)
        }

        val quiet = quietRange(task)
        repeat(SEARCH_DAYS) {
            if (matchesDay(task, day) && (quiet == null || !inQuietHours(candidate.toLocalTime(), quiet))) {
                return candidate
            }
            day = day.plusDays(1)
            candidate = day.atTime(task.hour, task.minute)
        }
        return null
    }

    fun matchesDay(task: ScheduledTask, day: LocalDate): Boolean {
        val start = parseDate(task.startDate)
        val end = parseDate(task.endDate)
        if (start != null && day.isBefore(start)) return false
        if (end != null && day.isAfter(end)) return false

        return when (task.repeat) {
            ScheduledTask.Repeat.ONCE -> task.date != null && parseDate(task.date) == day
            ScheduledTask.Repeat.DAILY -> true
            ScheduledTask.Repeat.WEEKLY -> {
                if (task.daysOfWeek.isEmpty()) true
                else day.dayOfWeek.value in task.daysOfWeek
            }
        }
    }

    /** 返回 (start, end)，没设置返回 null。end 可能早于 start，表示跨零点。 */
    fun quietRange(task: ScheduledTask): Pair<LocalTime, LocalTime>? {
        val start = parseTime(task.quietStart) ?: return null
        val end = parseTime(task.quietEnd) ?: return null
        return start to end
    }

    fun inQuietHours(time: LocalTime, range: Pair<LocalTime, LocalTime>): Boolean {
        val (start, end) = range
        if (start == end) return false
        return if (start < end) {
            !time.isBefore(start) && time.isBefore(end)
        } else {
            // 跨零点：23:00–07:00
            !time.isBefore(start) || time.isBefore(end)
        }
    }

    /** 给界面用的一句话描述，例如「每天 08:00」「周一、周三 21:30」 */
    fun describe(task: ScheduledTask): String {
        val time = String.format("%02d:%02d", task.hour, task.minute)
        return when (task.repeat) {
            ScheduledTask.Repeat.ONCE -> "${task.date ?: "某天"} $time"
            ScheduledTask.Repeat.DAILY -> "每天 $time"
            ScheduledTask.Repeat.WEEKLY -> {
                if (task.daysOfWeek.isEmpty()) {
                    "每天 $time"
                } else {
                    val names = task.daysOfWeek.sorted().mapNotNull { weekdayName(it) }
                    "${names.joinToString("、")} $time"
                }
            }
        }
    }

    fun weekdayName(value: Int): String? = when (value) {
        1 -> "周一"
        2 -> "周二"
        3 -> "周三"
        4 -> "周四"
        5 -> "周五"
        6 -> "周六"
        7 -> "周日"
        else -> null
    }

    fun dayOfWeekValue(day: DayOfWeek): Int = day.value
}
