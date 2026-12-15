/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.scheduledtask

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 闹钟到点。
 *
 * 开机、应用更新后系统会清掉所有闹钟，这里顺手重排一次。
 */
class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ScheduledTaskScheduler.ACTION_FIRE -> {
                val taskId = intent.getStringExtra(ScheduledTaskScheduler.EXTRA_TASK_ID)
                if (taskId.isNullOrBlank()) return
                Log.d(TAG, "定时任务到点: $taskId")
                val serviceIntent = Intent(context, ScheduledTaskRunnerService::class.java).apply {
                    putExtra(ScheduledTaskScheduler.EXTRA_TASK_ID, taskId)
                }
                runCatching { context.startForegroundService(serviceIntent) }
                    .onFailure { Log.w(TAG, "启动执行服务失败", it) }
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                Log.d(TAG, "开机/更新，重排定时任务")
                ScheduledTaskScheduler.rescheduleAll(context)
            }
        }
    }

    companion object {
        private const val TAG = "ScheduledTaskReceiver"
    }
}
