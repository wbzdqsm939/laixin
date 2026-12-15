/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.scheduledtask

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.Json

/**
 * 任务表的读写。
 *
 * 存在 SharedPreferences 里的一串 JSON：没有数据库迁移负担，坏掉了也只是读到空列表。
 */
class ScheduledTaskStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock get() = ScheduledTaskStore::class.java

    fun list(): List<ScheduledTask> = synchronized(lock) {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        runCatching {
            json.decodeFromString<List<ScheduledTask>>(raw)
        }.getOrElse {
            Log.w(TAG, "任务表解析失败，按空表处理", it)
            emptyList()
        }
    }

    fun enabled(): List<ScheduledTask> = list().filter { it.enabled }

    fun get(id: String): ScheduledTask? = list().firstOrNull { it.id == id }

    fun save(task: ScheduledTask) {
        synchronized(lock) {
            val current = list()
            val updated = current.filterNot { it.id == task.id } + task
            write(updated)
        }
        ScheduledTaskScheduler.schedule(appContext, task)
    }

    fun delete(id: String) {
        synchronized(lock) {
            prefs.edit().remove("history_$id").apply()
            write(list().filterNot { it.id == id })
        }
        ScheduledTaskScheduler.cancel(appContext, id)
    }

    /** 只更新运行结果，不动调度（避免自己把自己重排一遍） */
    fun history(id:String) = prefs.getString("history_$id", "").orEmpty().lines().filter { it.isNotBlank() }
    fun markRun(id: String, atMillis: Long, status: String, run:String=java.util.UUID.randomUUID().toString()) {
        synchronized(lock) {
            if(get(id)==null) return
            val stamp=java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.ROOT).format(java.util.Date(atMillis))
            val rows=listOf("$stamp · ${run.take(8)} · $status") + history(id)
            prefs.edit().putString("history_$id", rows.take(60).joinToString("\n")).apply()
            val updated = list().map {
                if (it.id == id) it.copy(lastRunAt = atMillis, lastStatus = status) else it
            }
            write(updated)
        }
    }

    private fun write(tasks: List<ScheduledTask>) {
        runCatching {
            prefs.edit()
                .putString(KEY_TASKS, json.encodeToString(tasks))
                .apply()
        }.onFailure { Log.w(TAG, "任务表写入失败", it) }
        revision.value += 1
    }

    companion object {
        private const val TAG = "ScheduledTaskStore"
        const val PREFS_NAME = "scheduled_tasks"
        private const val KEY_TASKS = "tasks"

        /** 列表页靠它感知「别处改了任务」，避免从详情页返回后还显示旧的。 */
        val revision = kotlinx.coroutines.flow.MutableStateFlow(0)
    }
}
