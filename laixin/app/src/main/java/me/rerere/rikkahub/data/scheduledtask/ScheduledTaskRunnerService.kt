/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.scheduledtask

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import java.time.LocalDateTime
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 到点后真正干活的地方：把任务内容当成一条用户消息投进会话，走正常的生成链路。
 *
 * 走 [ChatService.sendMessage] 而不是自己拼一套生成循环，是因为那条路上工具、压缩、
 * transformer、通知都已经是验证过的；自己重写一遍只会多一个会出 bug 的副本。
 *
 * 工作模式的规则也在这里自动生效：定时任务唤醒时是无人值守的，
 * `request_work_mode` 会停在「等待用户确认」，不会自己开——不需要额外判断。
 */
class ScheduledTaskRunnerService : Service(), KoinComponent {
    private val chatService: ChatService by inject()
    private val conversationRepository: ConversationRepository by inject()

    private val running=java.util.concurrent.atomic.AtomicInteger()
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val taskId = intent?.getStringExtra(ScheduledTaskScheduler.EXTRA_TASK_ID)
        val notification = NotificationCompat.Builder(this, CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID)
            .setContentTitle("正在执行定时任务…")
            .setSmallIcon(R.drawable.small_icon)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        startForeground(NOTIFICATION_ID, notification)

        if (taskId.isNullOrBlank()) {
            if(running.get()==0) stopSelf(startId)
            return START_NOT_STICKY
        }

        running.incrementAndGet()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runTask(taskId)
            } catch (e: Throwable) {
                Log.w(TAG, "定时任务执行失败", e)
                ScheduledTaskStore(this@ScheduledTaskRunnerService)
                    .markRun(taskId, System.currentTimeMillis(), "失败 · ${e.javaClass.simpleName}")
            } finally {
                android.os.Handler(mainLooper).post { if(running.decrementAndGet()==0) stopSelf() }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runTask(taskId: String) {
        val store = ScheduledTaskStore(this)
        val task = store.get(taskId)
        if (task == null) {
            Log.d(TAG, "任务已不存在: $taskId")
            return
        }
        if (!task.enabled) {
            Log.d(TAG, "任务已关闭: ${task.name}")
            ScheduledTaskScheduler.cancel(this, taskId)
            return
        }

        // 双重保险：闹钟排程时已经避开不打扰时段，这里再挡一次（比如用户刚改过设置）
        val quiet = ScheduledTaskSchedule.quietRange(task)
        if (quiet != null && ScheduledTaskSchedule.inQuietHours(LocalDateTime.now().toLocalTime(), quiet)) {
            Log.d(TAG, "落在不打扰时段，跳过本次: ${task.name}")
            store.markRun(taskId, System.currentTimeMillis(), "跳过：不打扰时段")
            ScheduledTaskScheduler.schedule(this, task)
            return
        }

        val conversationId = runCatching { Uuid.parse(task.conversationId) }.getOrNull()
        if (conversationId == null) {
            store.markRun(taskId, System.currentTimeMillis(), "失败：会话 id 无效")
            return
        }
        if (conversationRepository.getConversationById(conversationId) == null) {
            Log.d(TAG, "会话已被删除，任务停用: ${task.name}")
            store.markRun(taskId, System.currentTimeMillis(), "跳过：会话已删除")
            store.save(task.copy(enabled = false))
            return
        }

        // 先排下一次，万一这次生成卡住或被杀，明天的闹钟也已经在了
        ScheduledTaskScheduler.schedule(this, task)

        val run=me.rerere.rikkahub.service.TaskRun(task,store)
        run.report("排队中")
        val result=withTimeoutOrNull(MAX_RUN_MILLIS) {
            chatService.runScheduled(conversationId, listOf(UIMessagePart.Text(buildMessageText(task))), run)
        } ?: "超时 · 已停止等待，请核对服务商记录"
        store.markRun(taskId, System.currentTimeMillis(), result,run.id.toString())
        Log.d(TAG, "任务 ${task.name} $result")
    }

    /**
     * 投进去的那条消息。
     *
     * 用「【定时任务·名字】」做前缀而不是系统提示词：它必须是一条普通用户消息，
     * 否则会动到请求前缀，把缓存全打掉（这就是 2.3.5 修的那个坑）。
     */
    private fun buildMessageText(task: ScheduledTask): String = buildString {
        append("【定时任务·").append(task.name).append("】\n")
        append(task.prompt.trim())
    }

    companion object {
        private const val TAG = "ScheduledTaskRunner"
        private const val NOTIFICATION_ID = 20002
        private const val MAX_RUN_MILLIS = 10 * 60 * 1000L
    }
}
