package me.rerere.rikkahub.service

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.*
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.ai.receipt
import me.rerere.rikkahub.data.ai.PAUSE_KEY
import me.rerere.rikkahub.data.scheduledtask.*
import androidx.core.net.toFile
import androidx.core.net.toUri

internal class TaskRun(val task:ScheduledTask, val store:ScheduledTaskStore) {
    val id = Uuid.random()
    val done = CompletableDeferred<String>()
    @Volatile var job:Job? = null
    @Volatile var status=""
    fun report(value:String) {
        if(status==value || done.isCompleted) return
        status=value
        store.markRun(task.id,System.currentTimeMillis(),value,id.toString())
    }
    fun valid():Boolean = !done.isCompleted && store.get(task.id)?.let { it.enabled && it.updatedAt==task.updatedAt }==true
    fun inspect(c:Conversation) {
        val list=c.currentMessages
        val start=list.indexOfLast { it.role==MessageRole.USER }
        val replies=list.drop(start+1).filter { it.role==MessageRole.ASSISTANT }
        val calls=replies.flatMap { it.getTools() }
        fun file(t:UIMessagePart.Tool) = t.output.filterIsInstance<UIMessagePart.Document>().any { d ->
            runCatching { d.url.toUri().toFile().length()>0 }.getOrDefault(false)
        }
        if (replies.any { reply -> reply.parts.any { it.metadata?.containsKey(PAUSE_KEY) == true } }) {
            done.complete("暂停 · 工具调用未完成")
            return
        }
        val result=RunRules.outcome(list.getOrNull(start)?.id==id,
            calls.any { it.approvalState is ToolApprovalState.Denied },
            calls.any { t -> t.receipt() == "failed" || t.isExecuted && ((RunRules.group(t.toolName) in listOf("docs","image") && t.toolName!="request_work_mode" && !file(t)) || t.output.filterIsInstance<UIMessagePart.Text>().any { it.text.contains("\"error\":") || it.text.contains("\"success\":false") }) },
            calls.any { it.isPending }, calls.any { file(it) }, replies.lastOrNull()?.toText()?.trim()?.let { it.isNotBlank() && it!="[SKIP]" }==true)
        if(result=="等待授权") report(result) else done.complete(result)
    }
    companion object { val active=ConcurrentHashMap<Uuid,TaskRun>() }
}
