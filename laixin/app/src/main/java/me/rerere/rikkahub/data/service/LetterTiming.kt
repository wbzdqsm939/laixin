package me.rerere.rikkahub.data.service

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting

@Serializable
internal data class Visit(
    val id: String,
    val owner: String,
    val time: String,
    val note: String,
    val yearly: Boolean = false,
    val chat: String = "",
    val fromModel: Boolean = false,
) {
    fun at(zone: ZoneId): Long = LetterTiming.parse(time).atZone(zone).toInstant().toEpochMilli()
    fun after(now: Long, zone: ZoneId): Visit? {
        if (!yearly) return null
        val initial = LetterTiming.parse(time)
        var year = maxOf(initial.year + 1, Instant.ofEpochMilli(now).atZone(zone).year)
        // A leap-day anniversary stays on Feb 29.
        repeat(9) {
            val next = initial.withYear(year++)
            if (next.dayOfMonth == initial.dayOfMonth && next.atZone(zone).toInstant().toEpochMilli() > now) {
                return copy(time = next.format(LetterTiming.format))
            }
        }
        return null
    }
}

internal object LetterTiming {
    val format: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", java.util.Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)
    fun parse(input: String): LocalDateTime = LocalDateTime.parse(input.trim().replace('T', ' '), format)
    fun valid(time: String, now: Long, zone: ZoneId, ai: Boolean): Boolean = runCatching {
        val local = parse(time)
        val at = local.atZone(zone)
        at.toLocalDateTime() == local && local.year in 2000..2199 &&
            at.toInstant().toEpochMilli() - now in (if (ai) 5L * 60000 else 1L)..(if (ai) 30L * 86400000 else Long.MAX_VALUE)
    }.getOrDefault(false)

    fun nextAllowed(ms: Long, s: ProactiveMessageSetting, zone: ZoneId): Long {
        val start = s.quietStart.coerceIn(0, 23)
        val end = s.quietEnd.coerceIn(0, 23)
        val z = Instant.ofEpochMilli(ms).atZone(zone)
        val quiet = if (start > end) z.hour >= start || z.hour < end else z.hour in start until end
        if (!quiet) return ms
        val day = z.toLocalDate().plusDays(if (start > end && z.hour >= start) 1 else 0)
        return day.atTime(end, 0).atZone(zone).toInstant().toEpochMilli()
    }

    fun day(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun delayMinutes(s: ProactiveMessageSetting): IntRange {
        val low = s.minIntervalMinutes.coerceIn(1, 43200)
        return low..s.maxIntervalMinutes.coerceIn(low, 43200)
    }
    data class Slot(val at: Long, val visit: Visit? = null)
    fun next(
        s: ProactiveMessageSetting, owner: String, now: Long, zone: ZoneId, randomAt: Long,
        visits: List<Visit>, pauseUntil: Long, attempts: Int, unanswered: Int, lastCheck: Long,
    ): Slot? {
        if (!s.enabled || owner.isEmpty()) return null
        val visit = visits.filter { it.owner == owner && (!it.fromModel || s.allowFollowUp) }
            .minByOrNull { it.at(zone) }
        val waiting = s.unansweredLimit > 0 && unanswered >= s.unansweredLimit
        // No background calls while waiting for a reply. Only user-created calendar reminders may pass.
        val chosen = if (waiting) visits.filter { it.owner == owner && !it.fromModel }.minByOrNull { it.at(zone) } else visit
        val random = if (!waiting && s.randomEnabled && randomAt > 0) randomAt else Long.MAX_VALUE
        val event = chosen?.at(zone) ?: Long.MAX_VALUE
        if (event == Long.MAX_VALUE && random == Long.MAX_VALUE) return null
        val scheduled = if (event <= random) chosen else null
        val available = if (attempts >= s.dailyChecks.coerceIn(1, 100)) {
            day(now, zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        } else now
        val earliest = maxOf(available, pauseUntil, lastCheck.coerceAtMost(now) + 60_000L)
        val due = maxOf(earliest, minOf(random, event))
        val at = nextAllowed(due, s, zone)
        // When quiet hours or the daily cap release several tasks together, serve an appointment first.
        return Slot(at, if (event <= at) chosen else scheduled)
    }

    fun matches(ticket: String, active: String?, due: Long, now: Long) =
        ticket.isNotBlank() && active == ticket && due > 0L && now >= due

    fun text(raw: String): String? {
        val clean = raw.replace("[JUMP]", "", true).trim()
        return clean.takeUnless { it.isEmpty() || it.contains("[PASS]", true) || it.contains("[SKIP]", true) }
    }
}
