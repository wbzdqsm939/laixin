/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.scheduledtask

import kotlin.uuid.Uuid
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.ConversationRepository

/**
 * 让 AI 自己建任务。
 *
 * 只允许填「内容 / 时间 / 重复 / 活动时段」——执行助手、会话、通知方式全部继承当前对话，
 * 它不能借这个工具把消息投到别的会话，也不能自己打开工作模式。
 *
 * 仍然要用户点一次「同意」：这是一条会在未来某天主动弹出来的东西，
 * 一键确认比事后取消便宜。
 */
fun createScheduledTaskTool(
    store: ScheduledTaskStore,
    conversationRepository: ConversationRepository,
    assistantId: String,
    conversationId: String,
): Tool = Tool(
    name = "create_scheduled_task",
    description = "Create a recurring task that wakes you up at a fixed time to do something " +
        "and posts the result into the current conversation. Use when the user says things like " +
        "\"每天八点给我讲新闻\" or \"每周一提醒我复盘\". Only content, time and window can be set; " +
        "assistant and model are inherited from this conversation.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                putJsonObject("name") {
                    put("type", "string")
                    put("description", "Short task name, in the user's language.")
                }
                putJsonObject("prompt") {
                    put("type", "string")
                    put("description", "What to do when it fires. Written as an instruction to yourself.")
                }
                putJsonObject("hour") {
                    put("type", "integer")
                    put("description", "0-23, device local time.")
                }
                putJsonObject("minute") {
                    put("type", "integer")
                    put("description", "0-59.")
                }
                putJsonObject("repeat") {
                    put("type", "string")
                    put("description", "daily | weekly | once")
                }
                putJsonObject("days_of_week") {
                    put("type", "array")
                    put("description", "For weekly: 1=Mon … 7=Sun. Empty means every day.")
                    put("items", buildJsonObject { put("type", "integer") })
                }
                putJsonObject("quiet_start") {
                    put("type", "string")
                    put("description", "Optional HH:mm. Fires inside this window are skipped, not deferred.")
                }
                putJsonObject("quiet_end") {
                    put("type", "string")
                    put("description", "Optional HH:mm. Supports crossing midnight, e.g. 23:00-07:00.")
                }
            },
            required = listOf("prompt", "hour", "minute"),
        )
    },
    needsApproval = true,
    execute = { args ->
        val params = args.jsonObject
        val prompt = params["prompt"]?.jsonPrimitive?.content.orEmpty().trim()
        val hour = params["hour"]?.jsonPrimitive?.content?.toIntOrNull() ?: -1
        val minute = params["minute"]?.jsonPrimitive?.content?.toIntOrNull() ?: -1

        if (prompt.isBlank()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("prompt 不能为空")))
        }
        if (hour !in 0..23 || minute !in 0..59) {
            return@Tool listOf(UIMessagePart.Text(errorJson("时间不合法：hour 0-23，minute 0-59")))
        }

        val repeat = when (params["repeat"]?.jsonPrimitive?.content?.lowercase()) {
            "once" -> ScheduledTask.Repeat.ONCE
            "weekly" -> ScheduledTask.Repeat.WEEKLY
            else -> ScheduledTask.Repeat.DAILY
        }
        val days = params["days_of_week"]?.let { element ->
            runCatching {
                element.jsonArray.mapNotNull { it.jsonPrimitive.content.toIntOrNull() }
                    .filter { it in 1..7 }
                    .toSet()
            }.getOrNull()
        }.orEmpty()

        val quietStart = params["quiet_start"]?.jsonPrimitive?.content
        val quietEnd = params["quiet_end"]?.jsonPrimitive?.content
        if (ScheduledTaskSchedule.parseTime(quietStart) == null && !quietStart.isNullOrBlank()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("quiet_start 需要 HH:mm 格式")))
        }
        if (ScheduledTaskSchedule.parseTime(quietEnd) == null && !quietEnd.isNullOrBlank()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("quiet_end 需要 HH:mm 格式")))
        }

        val name = params["name"]?.jsonPrimitive?.content?.trim()
            ?.ifBlank { null }
            ?: prompt.take(12)

        val now = System.currentTimeMillis()
        val task = ScheduledTask(
            id = Uuid.random().toString(),
            name = name,
            prompt = prompt,
            hour = hour,
            minute = minute,
            repeat = repeat,
            daysOfWeek = days,
            date = if (repeat == ScheduledTask.Repeat.ONCE) {
                ScheduledTaskSchedule.formatDate(java.time.LocalDate.now().plusDays(1))
            } else null,
            quietStart = quietStart?.ifBlank { null },
            quietEnd = quietEnd?.ifBlank { null },
            enabled = true,
            assistantId = assistantId,
            conversationId = conversationId,
            createdAt = now,
            updatedAt = now,
        )
        store.save(task)

        val next = ScheduledTaskSchedule.nextRun(task, java.time.LocalDateTime.now())
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("success", true)
                    put("task_id", task.id)
                    put("name", task.name)
                    put("schedule", ScheduledTaskSchedule.describe(task))
                    put(
                        "next_run",
                        next?.toString() ?: "没有下一次（时间落在不打扰时段，或日期范围已过）"
                    )
                    put(
                        "note",
                        "任务已保存。到点会在这个会话里自动执行，结果以消息形式出现。" +
                            "用户在设置的「定时任务」里可以修改或关闭。"
                    )
                }.toString()
            )
        )
    },
)

private fun errorJson(message: String): String = buildJsonObject {
    put("success", false)
    put("error", message)
}.toString()
