/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.scheduledtask

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import me.rerere.rikkahub.BuildConfig
import java.time.LocalDateTime

/**
 * 用 AlarmManager 给每条任务排一个精确闹钟。
 *
 * 没用 WorkManager：它的最小周期是 15 分钟且不保证准点，而「早上八点的简报」必须八点。
 * 每条任务一个 requestCode（由 id 哈希得到），互不覆盖。
 */
object ScheduledTaskScheduler {
    private const val TAG = "ScheduledTaskAlarm"
    const val ACTION_FIRE = "${BuildConfig.APPLICATION_ID}.SCHEDULED_TASK_FIRE"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_TASK_NAME = "task_name"

    fun schedule(context: Context, task: ScheduledTask) {
        if (!task.enabled) {
            cancel(context, task.id)
            return
        }
        val next = ScheduledTaskSchedule.nextRun(task, LocalDateTime.now())
        if (next == null) {
            Log.d(TAG, "任务 ${task.name} 没有下一次执行时间，跳过")
            cancel(context, task.id)
            return
        }
        val triggerAt = next.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        setAlarm(context, task.id, task.name, triggerAt)
        Log.d(TAG, "已排程 ${task.name} -> $next")
    }

    fun rescheduleAll(context: Context) {
        runCatching {
            ScheduledTaskStore(context).enabled().forEach { schedule(context, it) }
        }.onFailure { Log.w(TAG, "重排全部任务失败", it) }
    }

    fun cancel(context: Context, taskId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildPendingIntent(context, taskId, "", PendingIntent.FLAG_NO_CREATE)
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    private fun setAlarm(context: Context, taskId: String, taskName: String, triggerAt: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildPendingIntent(
            context = context,
            taskId = taskId,
            taskName = taskName,
            flags = PendingIntent.FLAG_UPDATE_CURRENT,
        ) ?: return

        // 不申请精确闹钟权限也能用：退化成不精确的，可能会晚几分钟，
        // 比直接不响要好，界面上会提示用户去系统设置里放行。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            Log.w(TAG, "没有精确闹钟权限，改用不精确闹钟")
            return
        }
        runCatching {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }.onFailure {
            Log.w(TAG, "精确闹钟设置失败，退化为不精确", it)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    private fun buildPendingIntent(
        context: Context,
        taskId: String,
        taskName: String,
        flags: Int,
    ): PendingIntent? {
        val intent = Intent(context, ScheduledTaskReceiver::class.java).apply {
            action = ACTION_FIRE
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_NAME, taskName)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(taskId),
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun requestCode(taskId: String): Int = taskId.hashCode() and 0x7FFFFFFF
}
