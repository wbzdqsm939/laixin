package me.rerere.rikkahub.data.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import java.time.ZoneId
import kotlin.uuid.Uuid
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.*
import me.rerere.rikkahub.BuildConfig
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.utils.JsonInstant

/** One persisted ticket is shared by AlarmManager and WorkManager. A receipt can only be consumed once. */
internal object LetterSchedule {
    const val ACTION = "${BuildConfig.APPLICATION_ID}.PROACTIVE_MESSAGE"
    const val TICKET = "letter_ticket"
    private const val NEXT = "next_trigger_time"
    private const val KEY = "letter_visits"
    private const val RANDOM = "letter_random"
    private const val PAUSE = "letter_pause"
    private const val OWNER = "letter_owner"
    private const val LAST = "last_triggered_time"
    private val zone get() = ZoneId.systemDefault()
    val running = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("proactive_message_prefs", Context.MODE_PRIVATE)
    private fun now() = System.currentTimeMillis()
    fun owner(settings: Settings): String {
        val requested = settings.proactiveMessageSetting.assistantId.ifBlank { settings.assistantId.toString() }
        return requested.takeIf { id -> settings.assistants.any { it.id.toString() == id } }.orEmpty()
    }
    private fun SharedPreferences.visits() = runCatching {
        JsonInstant.decodeFromString<List<Visit>>(getString(KEY, null) ?: "[]").filter { runCatching { it.at(zone) }.isSuccess }
    }.getOrDefault(emptyList())
    private fun SharedPreferences.count(at: Long) = if (getString("day", null) == LetterTiming.day(at, zone).toString()) getInt("checks", 0) else 0
    private fun history(p: SharedPreferences) = p.getString("activity", "").orEmpty().lines().filter { it.isNotBlank() }
    @Synchronized fun note(c: Context, text: String) {
        val p = prefs(c)
        val line = java.time.LocalDateTime.now().format(LetterTiming.format).drop(5) + "  " + text
        p.edit().putString("activity", (listOf(line) + history(p)).take(15).joinToString("\n")).apply()
    }
    data class Status(val next: Long, val pause: Long, val checks: Int, val unanswered: Int,
        val visits: List<Visit>, val history: List<String>, val mode: String, val nextId: String?)
    @Synchronized fun status(c: Context, owner: String): Status {
        val p = prefs(c)
        return Status(p.getLong(NEXT, 0), p.getLong(PAUSE, 0), p.count(now()), p.getInt("sent.$owner", 0),
            p.visits().filter { it.owner == owner }.sortedBy { it.time }, history(p), p.getString("mode", null).orEmpty(), p.getString("visit", null))
    }

    @Synchronized fun add(c: Context, settings: Settings, v: Visit): String {
        val s = settings.proactiveMessageSetting
        require(s.enabled && owner(settings) == v.owner && v.owner.isNotBlank()) { "请先启用主动消息并选择助手" }
        require(!v.fromModel || (s.allowFollowUp && !v.yearly && v.chat.isNotBlank())) { "未允许助手安排回访" }
        require(v.note.isNotBlank() && v.note.length <= 160 && LetterTiming.valid(v.time, now(), zone, v.fromModel)) { "回访时间或主题无效" }
        val p = prefs(c)
        val all = p.visits()
        val group = all.filter { it.owner == v.owner }
        require(group.size < 80) { "请先清理旧计划" }
        require(group.none { it.time == v.time && it.note == v.note }) { "此约定已经存在" }
        require(!v.fromModel || group.count { it.fromModel } < 5) { "待回访计划已满" }
        p.edit().putString(KEY, JsonInstant.encodeToString(all + v)).apply()
        refresh(c, settings, rearm = true)
        return "已登记 ${v.time} 的回访。安静时段、次数限制和系统调度可能推迟或跳过它。"
    }
    @Synchronized fun remove(c: Context, settings: Settings, id: String, modelChat: String? = null) {
        val p = prefs(c)
        val list = p.visits()
        val match = list.singleOrNull { it.id == id && it.owner == owner(settings) &&
            (modelChat == null || (it.fromModel && it.chat == modelChat)) } ?: error("找不到这条回访")
        p.edit().putString(KEY, JsonInstant.encodeToString(list - match)).apply()
        refresh(c, settings, rearm = true)
    }
    @Synchronized fun pause(c: Context, settings: Settings, until: Long) {
        prefs(c).edit().putLong(PAUSE, until).apply()
        refresh(c, settings, rearm = true)
    }
    @Synchronized fun replied(c: Context, settings: Settings, assistant: String) {
        val p = prefs(c)
        p.edit().remove("sent.$assistant").putLong("reply.$assistant", now()).apply()
        if (assistant == owner(settings) && settings.proactiveMessageSetting.enabled) refresh(c, settings, reset = true)
    }
    private fun alarm(c: Context, ticket: String?, create: Boolean): PendingIntent? {
        val intent = Intent(c, ProactiveMessageReceiver::class.java).setAction(ACTION)
        if (!ticket.isNullOrBlank()) intent.data = Uri.parse("laixin-visit://ticket/$ticket")
        val flag = if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(c, 10001, intent, flag or PendingIntent.FLAG_IMMUTABLE)
    }
    private fun discard(c: Context, old: String?) {
        runCatching { alarm(c, old, false)?.let { c.getSystemService(AlarmManager::class.java)?.cancel(it) } }
        runCatching { ProactiveMessageWorker.cancel(c, old) }
    }
    @Synchronized fun refresh(c: Context, settings: Settings, reset: Boolean = false, rearm: Boolean = false) {
        if (settings.init) return
        val p = prefs(c)
        val s = settings.proactiveMessageSetting
        val owner = owner(settings)
        val at = now()
        val old = p.getString(TICKET, null)
        val previous = p.getLong(NEXT, 0L)
        if (!reset && !rearm && !old.isNullOrEmpty() && s.enabled && p.getString(OWNER, null) == owner && previous != 0L) {
            // Ordinary cold starts, including those caused by the alarm, keep the original ticket.
            if (previous > at - 120_000L && p.getString("mode", null) != null) return
        }
        val oldRandom = p.getLong(RANDOM, 0L)
        val random = when {
            !s.enabled || !s.randomEnabled -> 0L
            reset || oldRandom == 0L || owner != p.getString(OWNER, null) -> at + LetterTiming.delayMinutes(s).random() * 60_000L
            else -> oldRandom
        }
        val list = p.visits().toMutableList()
        val expired = list.filter { it.owner == owner && it.at(zone) < at - 86_400_000L }
        if (expired.isNotEmpty()) {
            list.removeAll(expired.toSet())
            list.addAll(expired.mapNotNull { it.after(at, zone) })
            note(c, "跳过 ${expired.size} 条已过期一天的约定")
        }
        val next = LetterTiming.next(s, owner, at, zone, random, list, p.getLong(PAUSE, 0), p.count(at),
            p.getInt("sent.$owner", 0), p.getLong(LAST, 0L))
        val ticket = if (next == null) null else Uuid.random().toString()
        val due = next?.at?.coerceAtLeast(at + 1000L) ?: 0L
        p.edit().putString(KEY, JsonInstant.encodeToString(list)).putString(OWNER, owner).putLong(RANDOM, random)
            .putLong(NEXT, due).putString(TICKET, ticket).putString("visit", next?.visit?.id).remove("mode").apply()
        discard(c, old)
        if (ticket == null) return
        val mode = runCatching {
            val manager = checkNotNull(c.getSystemService(AlarmManager::class.java))
            val pi = checkNotNull(alarm(c, ticket, true))
            if (ProactiveMessageWorker.canScheduleExactAlarms(c) && runCatching {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pi)
                }.isSuccess) "精确闹钟" else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pi)
                "普通闹钟"
            }
        }.getOrDefault("闹钟不可用")
        val backup = runCatching { ProactiveMessageWorker.enqueue(c, ticket, due) }.isSuccess
        p.edit().putString("mode", mode + if (backup) " + 备用任务" else " · 备用任务提交失败").apply()
    }

    data class Trigger(val visit: Visit?, val reason: String, val owner: String, val serial: Long)
    @Synchronized fun claim(c: Context, settings: Settings, ticket: String?, device: Boolean): Trigger? {
        val p = prefs(c)
        val now = now()
        val s = settings.proactiveMessageSetting
        val owner = owner(settings)
        if (owner.isEmpty() || (if (device) !s.aggressiveModeEnabled else !s.enabled)) return null
        if (!device && !LetterTiming.matches(ticket.orEmpty(), p.getString(TICKET, null), p.getLong(NEXT, 0L), now)) {
            if (ticket != null && ticket == p.getString(TICKET, null)) refresh(c, settings, rearm = true)
            return null
        }
        if (p.getLong(LAST, 0) > now) p.edit().remove(LAST).apply()
        val visits = p.visits()
        val id = if (device) null else p.getString("visit", null)
        val event = visits.singleOrNull { it.id == id && it.owner == owner }
        val count = p.count(now)
        val gap = if (device) s.aggressiveMinIntervalSeconds.coerceIn(1, 86400) * 1000L else 60_000L
        val reason = when {
            !device && p.getString(OWNER, null) != owner -> "助手已切换"
            id != null && (event == null || event.at(zone) > now || (event.fromModel && !s.allowFollowUp)) -> "约定已变更"
            event != null && event.at(zone) < now - 86_400_000L -> "约定已过期"
            !device && event == null && !s.randomEnabled -> "随机联系已关闭"
            p.getLong(PAUSE, 0) > now -> "暂停中"
            LetterTiming.nextAllowed(now, s, zone) != now -> "安静时段"
            count >= s.dailyChecks.coerceIn(1, 100) -> "已达今日上限"
            s.unansweredLimit > 0 && p.getInt("sent.$owner", 0) >= s.unansweredLimit && event?.fromModel != false -> "等待你回复"
            now - p.getLong(LAST, 0).coerceAtMost(now) < gap -> "间隔过短"
            else -> null
        }
        if (reason != null) {
            if (!device) {
                note(c, "本次跳过 · $reason")
                refresh(c, settings, rearm = true)
            }
            return null
        }
        val edit = p.edit().putLong(LAST, now).putString("day", LetterTiming.day(now, zone).toString()).putInt("checks", count + 1)
        if (event != null) edit.putString(KEY, JsonInstant.encodeToString((visits - event) + listOfNotNull(event.after(now, zone))))
        // Persist consumption before contacting the provider. Never retry a possibly charged request automatically.
        if (!device) edit.remove(TICKET).remove(NEXT)
        if (!edit.commit()) {
            note(c, "本地记录写入失败，已停止本次尝试")
            refresh(c, settings, reset = true)
            return null
        }
        if (!device) {
            runCatching { alarm(c, ticket, false)?.let { c.getSystemService(AlarmManager::class.java)?.cancel(it) } }
            refresh(c, settings, reset = true)
        }
        val label = when { device -> "设备事件"; event == null -> "随机联系"; event.fromModel -> "助手回访"; event.yearly -> "纪念日"; else -> "约定" }
        return Trigger(event, label, owner, now)
    }
    fun eligible(c: Context, nowSettings: Settings, original: Settings, trigger: Trigger): Boolean {
        val s = nowSettings.proactiveMessageSetting
        val time = now()
        val p = prefs(c)
        return owner(nowSettings) == trigger.owner && s == original.proactiveMessageSetting &&
            p.getLong(PAUSE, 0L) <= time && LetterTiming.nextAllowed(time, s, zone) == time &&
            p.getLong(LAST, 0) == trigger.serial && p.getLong("reply.${trigger.owner}", 0) < trigger.serial
    }
    @Synchronized fun sent(c: Context, settings: Settings, t: Trigger) {
        val p = prefs(c)
        if (p.getLong("reply.${t.owner}", 0) >= t.serial) return
        val key = "sent.${t.owner}"
        p.edit().putInt(key, p.getInt(key, 0) + 1).apply()
        refresh(c, settings, rearm = true)
    }
}

internal fun visitTool(c: Context, store: SettingsStore, assistant: Uuid, chat: Uuid): Tool = Tool(
    name = "plan_follow_up",
    description = "在当前会话安排或取消一次有具体缘由的主动回访。仅针对用户提到的约定或待跟进的事件，不催促。不替代精确提醒。",
    systemPrompt = { _, _ -> "按实际对话决定是否要回访。同一件事只安排一次，计划有变化时先查再取消。" },
    parameters = { InputSchema.Obj(buildJsonObject {
        putJsonObject("action") { put("type", "string"); putJsonArray("enum") { add("schedule"); add("list"); add("cancel") } }
        putJsonObject("time") { put("type", "string"); put("description", "本地 yyyy-MM-dd HH:mm，5 分钟至 30 天后") }
        putJsonObject("topic") { put("type", "string"); put("description", "回访主题，不超过 160 字") }
        putJsonObject("id") { put("type", "string"); put("description", "取消时用 list 中的 id") }
    }, listOf("action")) },
    execute = { input ->
        val s = store.settingsFlow.value
        val owner = assistant.toString()
        require(s.proactiveMessageSetting.enabled && s.proactiveMessageSetting.allowFollowUp && LetterSchedule.owner(s) == owner)
        fun arg(key: String) = input.jsonObject[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val answer = when (arg("action")) {
            "list" -> LetterSchedule.status(c, owner).visits.filter { it.fromModel && it.chat == chat.toString() }
                .joinToString("\n") { "${it.id} ${it.time} ${it.note}" }.ifBlank { "暂无回访" }
            "cancel" -> { LetterSchedule.remove(c, s, arg("id"), chat.toString()); "已取消" }
            "schedule" -> LetterSchedule.add(c, s, Visit(Uuid.random().toString(), owner, arg("time").replace('T', ' '),
                arg("topic"), chat = chat.toString(), fromModel = true))
            else -> "未知操作"
        }
        listOf(UIMessagePart.Text(answer))
    }
)
