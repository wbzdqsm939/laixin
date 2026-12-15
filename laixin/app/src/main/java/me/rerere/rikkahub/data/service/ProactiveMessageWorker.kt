/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.data.service

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.work.*
import java.util.concurrent.TimeUnit

class ProactiveMessageWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private fun name(id: String?) = if (id.isNullOrEmpty()) "proactive_message_work" else "letter.$id"
        internal fun enqueue(c: Context, ticket: String, due: Long) {
            val request = OneTimeWorkRequestBuilder<ProactiveMessageWorker>()
                .setInitialDelay((due - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(LetterSchedule.TICKET to ticket))
                .build()
            WorkManager.getInstance(c).enqueueUniqueWork(name(ticket), ExistingWorkPolicy.KEEP, request)
        }
        internal fun cancel(c: Context, id: String?) {
            WorkManager.getInstance(c).cancelUniqueWork(name(id))
        }
        fun canScheduleExactAlarms(c: Context) = Build.VERSION.SDK_INT < 31 || runCatching {
            (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        }.getOrDefault(false)
        fun isIgnoringBatteryOptimizations(c: Context) = runCatching {
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)
        }.getOrDefault(false)
    }

    override suspend fun doWork(): Result {
        val ticket = inputData.getString(LetterSchedule.TICKET) ?: return Result.success()
        // Run directly under WorkManager. Background foreground-service starts may be restricted.
        LetterDelivery(applicationContext).run(ticket, null)
        return Result.success()
    }
}
