/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.service

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.ai.ContextProjection
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.rikkahub.data.service.MemoryBankService
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.canResumeToolExecution
import me.rerere.ai.ui.finishPendingTools
import me.rerere.ai.ui.finishReasoning
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.common.android.Logging
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.ai.GenerationChunk
import me.rerere.rikkahub.data.ai.GenerationHandler
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.tools.LocalTools
import me.rerere.rikkahub.data.ai.tools.SystemTools
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.ai.tools.createRequestWorkModeTool
import me.rerere.rikkahub.data.scheduledtask.createScheduledTaskTool
import me.rerere.rikkahub.data.ai.tools.createSearchTools
import me.rerere.rikkahub.data.ai.tools.createSkillTools
import me.rerere.rikkahub.data.ai.tools.imageProblem
import me.rerere.rikkahub.data.ai.tools.imageStamp
import me.rerere.rikkahub.data.ai.tools.createWorkModeDocumentTools
import me.rerere.rikkahub.data.ai.tools.createWorkspaceTools
import me.rerere.rikkahub.data.files.SkillManager
import me.rerere.rikkahub.plugin.loader.PluginLoader
import me.rerere.rikkahub.plugin.provider.PluginToolProvider
import me.rerere.rikkahub.data.ai.transformers.Base64ImageToLocalFileTransformer
import me.rerere.rikkahub.data.ai.transformers.DocumentAsPromptTransformer
import me.rerere.rikkahub.data.ai.transformers.OcrTransformer
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.PromptInjectionTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.AppendCurrentTimeTransformer
import me.rerere.rikkahub.data.ai.transformers.HolidayReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.ThinkTagTransformer
import me.rerere.rikkahub.data.ai.transformers.TimeReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.VoiceMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.WorkspaceReminderTransformer
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.getCurrentChatModel
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import me.rerere.rikkahub.utils.applyPlaceholders
import me.rerere.rikkahub.utils.sendNotification
import me.rerere.rikkahub.utils.cancelNotification
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

private const val TAG = "ChatService"

data class ChatError(
    val id: Uuid = Uuid.random(),
    val title: String? = null,
    val error: Throwable,
    val conversationId: Uuid? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val solution: ChatErrorSolution? = null,
)

enum class ChatErrorSolution {
    CheckTitleModelSettings,
}

private val inputTransformers by lazy {
    listOf(
        TimeReminderTransformer,
        PromptInjectionTransformer,
        PlaceholderTransformer,
        DocumentAsPromptTransformer,
        OcrTransformer,
        VoiceMessageTransformer,
    )
}

private val outputTransformers by lazy {
    listOf(
        ThinkTagTransformer,
        Base64ImageToLocalFileTransformer,
        RegexOutputTransformer,
    )
}

class ChatService(
    private val context: Application,
    private val appScope: AppScope,
    private val settingsStore: SettingsStore,
    private val conversationRepo: ConversationRepository,
    private val memoryRepository: MemoryRepository,
    private val generationHandler: GenerationHandler,
    private val templateTransformer: TemplateTransformer,
    private val providerManager: ProviderManager,
    private val localTools: LocalTools,
    val mcpManager: McpManager,
    private val filesManager: FilesManager,
    private val skillManager: SkillManager,
    private val pluginToolProvider: PluginToolProvider,
    private val pluginLoader: PluginLoader,
    private val workspaceRepository: WorkspaceRepository,
    private val memoryBankService: MemoryBankService,
    private val folderRepository: FolderRepository,
) {
    // workspace 系统提示注入 (依赖 workspaceRepository, 故在类内构造)
    private val workspaceReminderTransformer = WorkspaceReminderTransformer(workspaceRepository)

    // 统一会话管理
    private val sessions = ConcurrentHashMap<Uuid, ConversationSession>()
    private val _sessionsVersion = MutableStateFlow(0L)

    // 错误状态
    private val _errors = MutableStateFlow<List<ChatError>>(emptyList())
    val errors: StateFlow<List<ChatError>> = _errors.asStateFlow()

    fun addError(
        error: Throwable,
        conversationId: Uuid? = null,
        title: String? = null,
        solution: ChatErrorSolution? = null,
    ) {
        if (error is CancellationException) return
        _errors.update {
            it + ChatError(title = title, error = error, conversationId = conversationId, solution = solution)
        }
    }

    fun dismissError(id: Uuid) {
        _errors.update { list -> list.filter { it.id != id } }
    }

    fun clearAllErrors() {
        _errors.value = emptyList()
    }

    // 生成完成流
    private val _generationDoneFlow = MutableSharedFlow<Uuid>()
    val generationDoneFlow: SharedFlow<Uuid> = _generationDoneFlow.asSharedFlow()

    // 前台状态管理
    private val _isForeground = MutableStateFlow(false)
    val isForeground: StateFlow<Boolean> = _isForeground.asStateFlow()

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> _isForeground.value = true
            Lifecycle.Event.ON_STOP -> _isForeground.value = false
            else -> {}
        }
    }

    // 标记 lifecycleObserver 是否已真正 addObserver 成功。
    // 用于规避 init 的 post 任务还没执行就被 cleanup() 的竞态:
    // 若 addObserver 是异步派发到主线程, cleanup 可能在它之前执行 removeObserver,
    // 此时 observer 实际没挂上(后续 ON_START/ON_STOP 回调丢失, 前后台状态失效)。
    private val observerAdded = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    // 真正执行 addObserver 的 Runnable, 保存引用供 cleanup 精确取消 pending 的 post,
    // 避免用 removeCallbacksAndMessages(null) 误删同 handler 上其它任务。
    private val addObserverRunnable = Runnable {
        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
            observerAdded.set(true)
            Log.i(TAG, "Lifecycle observer added")
        } catch (e: Exception) {
            // 例如 ProcessLifecycleOwner 尚未就绪等异常边界, 记日志不崩
            Log.e(TAG, "Failed to add lifecycle observer", e)
        }
    }

    init {
        // 添加生命周期观察者。ProcessLifecycleOwner.get().lifecycle.addObserver
        // 强制要求主线程调用。正常情况下 ChatService 由 RikkaHubApp.onCreate 的
        // 预热调用在主线程构造, 这里直接执行即可。这里加线程判断 + 派发, 是给
        // "万一未来又出现一个在后台线程首次访问 ChatService 的新入口"兜底:
        // 不让它直接崩, 而是把 addObserver 派发到主线程异步执行。
        if (Looper.myLooper() == Looper.getMainLooper()) {
            addObserverRunnable.run()
        } else {
            Log.w(TAG, "ChatService constructed off main thread; dispatching addObserver to main thread")
            mainHandler.post(addObserverRunnable)
        }
    }

    fun cleanup() = runCatching {
        // 同样在主线程操作 observer, 与 addObserver 的执行线程保持一致,
        // 规避"post 中的 add 还没执行, 这里先 remove"导致 observer 实际没挂上的竞态。
        val removeObserverRunnable = Runnable {
            try {
                if (observerAdded.get()) {
                    ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycleObserver)
                    observerAdded.set(false)
                    Log.i(TAG, "Lifecycle observer removed")
                } else {
                    // observer 还没成功 add, 说明 init 的 post 任务可能尚未执行;
                    // 精确取消 pending 的 add, 避免它在 cleanup 之后才跑导致 observer 残留挂载。
                    // 注: Handler.removeCallbacks 返回 void, 无法据返回值判断是否真有任务被取消,
                    // 这里只是尽力取消, 取消不到也无害(任务里会因 observerAdded 仍为 false 而照常 add)。
                    mainHandler.removeCallbacks(addObserverRunnable)
                    Log.i(TAG, "Cancelled pending lifecycle observer add (cleanup before add)")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to remove lifecycle observer", e)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeObserverRunnable.run()
        } else {
            mainHandler.post(removeObserverRunnable)
            Unit
        }
        sessions.values.forEach { it.cleanup() }
        sessions.clear()
    }

    // ---- Session 管理 ----

    internal fun getOrCreateSession(conversationId: Uuid): ConversationSession {
        return sessions.computeIfAbsent(conversationId) { id ->
            val settings = settingsStore.settingsFlow.value
            ConversationSession(
                id = id,
                initial = Conversation.ofId(
                    id = id,
                    assistantId = settings.getCurrentAssistant().id
                ),
                scope = appScope,
                onIdle = { removeSession(it) }
            ).also {
                _sessionsVersion.value++
                Log.i(TAG, "createSession: $id (total: ${sessions.size + 1})")
            }
        }
    }

    private fun removeSession(conversationId: Uuid) {
        val session = sessions[conversationId] ?: return
        if (session.isInUse) {
            Log.d(TAG, "removeSession: skipped $conversationId (still in use)")
            return
        }
        if (sessions.remove(conversationId, session)) {
            session.cleanup()
            _sessionsVersion.value++
            Log.i(TAG, "removeSession: $conversationId (remaining: ${sessions.size})")
        }
    }

    // ---- 引用管理 ----

    fun addConversationReference(conversationId: Uuid) {
        getOrCreateSession(conversationId).acquire()
    }

    fun removeConversationReference(conversationId: Uuid) {
        sessions[conversationId]?.release()
    }

    private fun launchWithConversationReference(
        conversationId: Uuid,
        block: suspend () -> Unit
    ): Job = appScope.launch {
        addConversationReference(conversationId)
        try {
            block()
        } finally {
            removeConversationReference(conversationId)
        }
    }

    // ---- 对话状态访问 ----

    fun getConversationFlow(conversationId: Uuid): StateFlow<Conversation> {
        return getOrCreateSession(conversationId).state
    }

    fun hasLiveJob(conversationId: Uuid) = sessions[conversationId]?.getJob() != null

    fun getGenerationJobStateFlow(conversationId: Uuid): Flow<Job?> {
        val session = sessions[conversationId] ?: return flowOf(null)
        return session.generationJob
    }

    fun getProcessingStatusFlow(conversationId: Uuid): StateFlow<String?> {
        val session = sessions[conversationId] ?: return MutableStateFlow(null)
        return session.processingStatus
    }

    fun getConversationJobs(): Flow<Map<Uuid, Job?>> {
        return _sessionsVersion.flatMapLatest {
            val currentSessions = sessions.values.toList()
            if (currentSessions.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(currentSessions.map { s ->
                    s.generationJob.map { job -> s.id to job }
                }) { pairs ->
                    pairs.filter { it.second != null }.toMap()
                }
            }
        }
    }

    // ---- 初始化对话 ----

    suspend fun initializeConversation(conversationId: Uuid) {
        val activeSession = getOrCreateSession(conversationId)
        // 重新打开长任务时，避免旧的数据库快照覆盖仍在生成的消息。
        val conversation = activeSession.saveMutex.withLock {
            if (activeSession.getJob() != null && activeSession.state.value.window != null) activeSession.state.value
            else conversationRepo.tail(conversationId)?.also { activeSession.state.value = it }
        }
        if (conversation != null) {
            // 只有当前选中助手与该对话的助手不一致时才写 DataStore，
            // 避免每次打开/切换对话都无条件写入 SELECT_ASSISTANT 触发 settingsFlow 全量重组
            val currentSettings = settingsStore.settingsFlow.value
            if (currentSettings.assistantId != conversation.assistantId) {
                settingsStore.updateAssistant(conversation.assistantId)
            }
        } else {
            // 新建对话, 并添加预设消息
            val currentSettings = settingsStore.settingsFlowRaw.first()
            val assistant = currentSettings.getCurrentAssistant()
            val newConversation = Conversation.ofId(
                id = conversationId,
                assistantId = assistant.id,
                newConversation = true
            ).updateCurrentMessages(assistant.presetMessages)
            updateConversation(conversationId, newConversation)
        }
    }

    // ---- 发送消息 ----

    internal suspend fun runScheduled(conversationId:Uuid, content:List<UIMessagePart>, run:TaskRun):String {
        val session=getOrCreateSession(conversationId)
        session.acquire()
        TaskRun.active[run.id]=run
        try {
            while(run.valid()) {
                if(session.getJob()==null && session.state.value.currentMessages.lastOrNull()?.getTools()?.none { it.isPending }!=false &&
                    dispatchMessage(conversationId,content,true,run)) break
                kotlinx.coroutines.delay(400)
            }
            while(!run.done.isCompleted) {
                if(!run.valid()) return "取消 · 任务已修改或关闭"
                if(run.status=="等待授权" && session.state.value.currentMessages.lastOrNull { it.role==MessageRole.USER }?.id!=run.id) return "取消 · 已有新消息"
                kotlinx.coroutines.delay(400)
            }
            return run.done.await()
        } finally {
            TaskRun.active.remove(run.id)
            session.release()
            if(run.done.complete("取消")) {
                run.job?.cancel()
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    session.saveMutex.withLock {
                        val c=session.state.value
                        val m=c.currentMessages.lastOrNull()
                        if(m!=null && c.currentMessages.lastOrNull { it.role==MessageRole.USER }?.id==run.id && m.getTools().any { it.isPending }) {
                            val changed=m.copy(parts=m.parts.map { part -> if(part is UIMessagePart.Tool && !part.isExecuted)
                                part.copy(approvalState=ToolApprovalState.Denied("任务已过期"),output=listOf(UIMessagePart.Text("任务已过期"))) else part })
                            if(conversationRepo.existsConversationById(conversationId)) saveConversation(conversationId,c.updateCurrentMessages(c.currentMessages.dropLast(1)+changed))
                        }
                    }
                }
            }
        }
    }

    internal suspend fun prepareIncoming(conversationId: Uuid, assistantId: Uuid) {
        val session = getOrCreateSession(conversationId)
        session.saveMutex.withLock {
            check(session.getJob() == null)
            val saved = conversationRepo.tail(conversationId)
            check(saved == null || saved.assistantId == assistantId)
            session.state.value = saved ?: Conversation.ofId(conversationId, assistantId, newConversation = true)
        }
    }

    fun sendMessage(conversationId: Uuid, content: List<UIMessagePart>, answer: Boolean = true) {
        if (!content.isEmptyInputMessage()) dispatchMessage(conversationId,content,answer,null)
    }
    private fun dispatchMessage(conversationId:Uuid, content:List<UIMessagePart>, answer:Boolean, run:TaskRun?):Boolean {
        val session = getOrCreateSession(conversationId)
        val job = appScope.launch(start=kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val settings = settingsStore.settingsFlow.first()

                if(run!=null) run.report("执行中")
                // 读取最新状态 -> 追加用户消息 -> 落库，整体加锁。
                // 防止跟同一时刻可能在跑的标题生成/建议生成/语音通话挂断反馈互相覆盖对方刚写入的消息。
                val (assistant, processedContent) = session.saveMutex.withLock {
                    val latestConversation = if (run == null) {
                        val current = session.state.value
                        when {
                            current.newConversation && current.window == null -> current
                            current.atEnd && current.window != null && current.messageNodes.size <= 96 &&
                                current.messageNodes === current.window.base -> current
                            else -> checkNotNull(conversationRepo.tail(conversationId)) { "请等会话载入后重试" }
                        }
                    } else {
                        val saved=conversationRepo.tail(conversationId) ?: error("会话已删除")
                        check(run.valid() && saved.assistantId.toString()==run.task.assistantId && settings.getAssistantById(saved.assistantId)!=null)
                        check(saved.currentMessages.lastOrNull()?.getTools()?.none { it.isPending }!=false)
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        saved
                    }
                    val assistant = settings.getAssistantById(latestConversation.assistantId)
                        ?: settings.getCurrentAssistant()
                    val processedContent = preprocessUserInputParts(content, assistant)

                    val newConversation = latestConversation.copy(
                        updateAt = Instant.now(),
                        messageNodes = latestConversation.messageNodes + UIMessage(
                            id = run?.id ?: Uuid.random(),
                            role = MessageRole.USER,
                            parts = processedContent,
                        ).toMessageNode(),
                    )
                    saveConversation(conversationId, newConversation)
                    assistant to processedContent
                }

                if (run == null && (settings.proactiveMessageSetting.enabled || settings.proactiveMessageSetting.aggressiveModeEnabled)) {
                    runCatching {
                        me.rerere.rikkahub.data.service.LetterSchedule.replied(context, settingsStore.settingsFlow.value, assistant.id.toString())
                    }
                }
                // 触发 message_sent 事件钩子
                // 关键: 这里用 appScope.launch 提交独立协程, 而不是直接 await callEvent。
                // 原因: callEvent 内部对订阅插件的 handler 在单线程 pluginDispatcher 上串行执行,
                // supabase_memory 等插件会同步 fetch 网络请求 (最长 15s 超时)。若直接 await,
                // 用户点发送后会卡在这里直到所有插件 handler 跑完才继续走 sendMessage 后续逻辑。
                // 改为 fire-and-forget 提交到 AppScope (SupervisorJob) 上, 不挂在当前 sendMessage
                // 的 job 下 —— 这样用户连续发消息触发 session.getJob()?.cancel() 取消上一条消息 job 时,
                // 不会把这次插件同步也连累取消掉 (Supabase 记录保持完整)。
                runCatching {
                    val eventData = JsonObject(
                        mapOf(
                            "assistant_id" to JsonPrimitive(assistant.id.toString()),
                            "conversation_id" to JsonPrimitive(conversationId.toString()),
                            "message" to JsonPrimitive(processedContent.mapNotNull { part ->
                                if (part is UIMessagePart.Text) part.text else null
                            }.joinToString("\n")),
                            "role" to JsonPrimitive("user"),
                            "timestamp" to JsonPrimitive(System.currentTimeMillis())
                        )
                    )
                    appScope.launch {
                        try {
                            pluginLoader.callEvent("message_sent", eventData)
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to trigger message_sent event", e)
                        }
                    }
                }.onFailure { e ->
                    Log.w(TAG, "Failed to trigger message_sent event", e)
                }

                // Ombre Brain 不自动上传聊天；记忆写入由助手自行调用已授权的 OB MCP 工具。

                // 开始补全
                if (answer) {
                    handleMessageComplete(conversationId, taskRun=run)
                }

                _generationDoneFlow.emit(conversationId)
            } catch (e: Exception) {
                e.printStackTrace()
                run?.done?.complete(if(e is kotlinx.coroutines.CancellationException) "已取消" else "失败 · 检查助手、会话和模型")
                Log.e(TAG, "sendMessage failed, conversationId=$conversationId", e)
                addError(e, conversationId, title = context.getString(R.string.error_title_send_message))
            }
        }
        if (run == null) {
            if (!session.tryClaimGeneration(job)) {
                job.cancel()
                addError(IllegalStateException("请等本轮回复完成后再发送"), conversationId, title = "消息未发送")
                return false
            }
        } else {
            if(!session.tryClaimGeneration(job)) { job.cancel(); return false }
            run.job=job
            job.invokeOnCompletion { if(it!=null) run.done.complete("已取消") }
        }
        job.start()
        return true
    }

    // ---- 添加主动消息 ----

    fun addProactiveMessage(conversationId: Uuid, aiMessage: UIMessage) {
        launchWithConversationReference(conversationId) {
            try {
                appendProactiveAiMessageUnderLock(conversationId, aiMessage)
            } catch (e: Exception) {
                Log.e(TAG, "addProactiveMessage failed, conversationId=$conversationId", e)
            }
        }
    }

    /**
     * 在 saveMutex 保护下，把 AI 主动生成的消息追加到对话并落库。
     * 与 sendMessage/regenerate 等共享同一把锁，避免 read-modify-write 竞态导致消息被覆盖。
     */
    private suspend fun appendProactiveAiMessageUnderLock(
        conversationId: Uuid,
        aiMessage: UIMessage,
    ) {
        val session = getOrCreateSession(conversationId)

        // 等待当前正在进行的生成任务（如果有）先完全结束，再追加这条主动消息。
        // 原因：主生成流程会按 index 位置往它自己的消息节点写入流式增量内容
        // (Conversation.updateCurrentMessages 是按位置对齐的，不认节点归属)。
        // 如果不等待，这里基于当下状态追加的新节点会占据下一个 index 位置，
        // 导致主生成流程后续到达的 chunk 被错误地合并进这条主动消息节点里，
        // 表现为消息分支 <2/2> 错乱、内容被覆盖。
        session.getJob()?.let { job ->
            if (job.isActive) {
                Log.i(TAG, "appendProactiveAiMessageUnderLock: waiting for ongoing generation to finish, conversationId=$conversationId")
                job.join()
            }
        }

        session.saveMutex.withLock {
            // 优先从数据库读取完整对话，避免 session 被 idle 清除后用空对话覆盖数据库已有数据
            if (session.getJob() != null) return@withLock
            val currentConversation = conversationRepo.tail(conversationId)
                ?: session.state.value.takeIf { it.newConversation } ?: return@withLock
            val updated = currentConversation.copy(
                messageNodes = currentConversation.messageNodes + aiMessage.toMessageNode(),
                updateAt = java.time.Instant.now()
            )
            saveConversation(conversationId, updated)
        }
    }

    // ---- 语音通话被拒接通知 ----

    /**
     * AI 主动发起的语音通话被用户拒接时, 另起一轮轻量文本生成,
     * 把"电话被挂断"作为新的一条独立 assistant 消息追加进对话.
     * 不走工具调用循环 / 插件事件钩子 / 外置记忆库 / 标题建议生成,
     * 参考 generateTitle / generateSuggestion 的轻量调用方式.
     */
    fun notifyVoiceCallDeclined(conversationId: Uuid) {
        appScope.launch(Dispatchers.IO) {
            try {
                val session = getOrCreateSession(conversationId)

                // 等待当前正在进行的主生成任务（如果有）先完全结束，再读取历史、生成反馈。
                // 1) 保证读到的对话历史是完整、最新的，不会读到 AI 还没说完那半句话的旧状态；
                // 2) 保证后面 addProactiveMessage 追加反馈时不会跟还在跑的流式生成发生位置错位。
                session.getJob()?.let { job ->
                    if (job.isActive) {
                        Log.i(TAG, "notifyVoiceCallDeclined: waiting for ongoing generation to finish, conversationId=$conversationId")
                        job.join()
                    }
                }

                val settings = settingsStore.settingsFlow.first()
                // 优先从数据库取完整对话, 避免 session 被 idle 清除后用空对话覆盖
                val currentConversation = conversationRepo.tail(conversationId)
                    ?: getConversationFlow(conversationId).value
                val assistant = settings.getAssistantById(currentConversation.assistantId)
                    ?: settings.getCurrentAssistant()
                val model = settings.findModelById(assistant.chatModelId ?: settings.chatModelId)
                if (model == null) {
                    Log.e(TAG, "notifyVoiceCallDeclined: no model found, conversationId=$conversationId")
                    return@launch
                }
                val provider = model.findProvider(settings.providers)
                if (provider == null) {
                    Log.e(TAG, "notifyVoiceCallDeclined: no provider found, conversationId=$conversationId, modelId=${model.id}")
                    return@launch
                }
                val providerHandler = providerManager.getProviderByType(provider)

                val historyMessages = currentConversation.currentMessages.let {
                    if (assistant.contextMessageSize > 0) it.takeLast(assistant.contextMessageSize) else it
                }

                // 记录生成开始前的消息节点数量，作为"生成期间是否有新消息插入"的判断基准
                val nodeCountBeforeGeneration = currentConversation.totalNodes

                val eventDescription = "[系统事件] 你刚刚主动发起的语音通话邀请被用户直接挂断了（拒接，未接听）。请用你自己的语气自然地回应这件事，简短即可，不要提及\"系统事件\"\"工具\"等技术词汇，不要用引号或标注包裹，就当作正常聊天说一句话。"

                val messages = buildList {
                    if (assistant.systemPrompt.isNotEmpty()) {
                        add(UIMessage(role = MessageRole.SYSTEM, parts = listOf(UIMessagePart.Text(assistant.systemPrompt))))
                    }
                    addAll(historyMessages)
                    add(UIMessage.user(eventDescription))
                }

                val result = providerHandler.generateText(
                    providerSetting = provider,
                    messages = messages,
                    params = TextGenerationParams(
                        model = model,
                        temperature = assistant.temperature ?: 0.8f,
                        topP = assistant.topP,
                        maxTokens = assistant.maxTokens,
                        reasoningLevel = ReasoningLevel.OFF,
                        customHeaders = buildList {
                            addAll(assistant.customHeaders)
                            addAll(model.customHeaders)
                        },
                        customBody = buildList {
                            addAll(assistant.customBodies)
                            addAll(model.customBodies)
                        },
                    ),
                )

                val replyText = result.choices[0].message?.toText()?.trim().orEmpty()
                if (replyText.isBlank()) {
                    Log.w(TAG, "notifyVoiceCallDeclined: empty reply, conversationId=$conversationId")
                    return@launch
                }

                // 生成耗时期间，用户可能已经发了新消息 —— 这种情况下这句"被挂断了"的抱怨已经不合语境，直接放弃写入
                val latestConversation = conversationRepo.tail(conversationId)
                    ?: getConversationFlow(conversationId).value
                val newNodesSinceStart = if (latestConversation.totalNodes > nodeCountBeforeGeneration) {
                    latestConversation.messageNodes.takeLast(latestConversation.totalNodes - nodeCountBeforeGeneration)
                } else {
                    emptyList()
                }
                val userSentNewMessage = newNodesSinceStart.any { node ->
                    node.messages.any { it.role == MessageRole.USER }
                }
                if (userSentNewMessage) {
                    Log.i(TAG, "notifyVoiceCallDeclined: user already sent a new message during generation, skip. conversationId=$conversationId")
                    return@launch
                }

                val aiMessage = UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(UIMessagePart.Text(replyText))
                )
                addProactiveMessage(conversationId, aiMessage)

                if (!isForeground.value) {
                    val senderName = if (assistant.useAssistantAvatar) {
                        assistant.name.ifEmpty { context.getString(R.string.assistant_page_default_assistant) }
                    } else {
                        model.displayName
                    }
                    sendGenerationDoneNotification(conversationId, senderName)
                }
            } catch (e: Exception) {
                Log.e(TAG, "notifyVoiceCallDeclined failed, conversationId=$conversationId", e)
            }
        }
    }

    private fun preprocessUserInputParts(parts: List<UIMessagePart>, assistant: Assistant): List<UIMessagePart> {
        return parts.map { part ->
            when (part) {
                is UIMessagePart.Text -> {
                    part.copy(
                        text = part.text.replaceRegexes(
                            assistant = assistant,
                            scope = AssistantAffectScope.USER,
                            visual = false
                        )
                    )
                }

                else -> part
            }
        }
    }

    // ---- 重新生成消息 ----

    fun regenerateAtMessage(
        conversationId: Uuid,
        message: UIMessage,
        regenerateAssistantMsg: Boolean = true
    ) {
        val session = getOrCreateSession(conversationId)
        val job = appScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var restore = false
            try {
                if (!regenerateAssistantMsg && message.role != MessageRole.USER) return@launch
                val range = session.saveMutex.withLock {
                    val page = forMessage(conversationId, message.id, 94)
                    val index = page.messageNodes.indexOfFirst { it.currentMessage.id == message.id }
                    check(index >= 0) { "消息已切换分支，请重新选择" }
                    val end = if (message.role == MessageRole.USER) index + 1 else index
                    check(end > 0 && page.messageNodes[end - 1].role == MessageRole.USER) {
                        "未找到相邻的用户输入，原文已保留。可从用户消息创建分叉。"
                    }
                    val next = page.messageNodes.getOrNull(end)
                    check(next?.role == MessageRole.ASSISTANT || (next == null && page.atEnd)) {
                        "下一条不是助手回复，请先从这里分叉，原消息已保留"
                    }
                    restore = !page.atEnd || end < page.messageNodes.lastIndex
                    updateConversation(conversationId, page)
                    0 until end
                }
                handleMessageComplete(conversationId, messageRange = range)
                if (!restore) _generationDoneFlow.emit(conversationId)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                addError(e, conversationId, title = context.getString(R.string.error_title_regenerate_message))
            } finally {
                if (restore || session.state.value.window != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        session.saveMutex.withLock {
                            runCatching { conversationRepo.tail(conversationId)?.let { session.state.value = it } }
                                .onFailure { addError(it, conversationId, title = "重新载入失败") }
                        }
                    }
                }
            }
        }
        if (session.tryClaimGeneration(job)) job.start() else {
            job.cancel()
            addError(IllegalStateException("请先结束当前生成"), conversationId, title = "无法重新生成")
        }
    }

    // ---- 处理工具调用审批 ----

    fun handleToolApproval(
        conversationId: Uuid,
        toolCallId: String,
        approved: Boolean,
        reason: String = "",
        answer: String? = null,
    ) {
        val session = getOrCreateSession(conversationId)
        val activeMessage=session.state.value.currentMessages.lastOrNull() ?: return
        val pending=activeMessage.getTools().firstOrNull { it.toolCallId==toolCallId && it.isPending } ?: return
        val ticket=(pending.metadata?.get("laixinRun") as? JsonPrimitive)?.content
        val sourceRun=ticket?.let { value -> TaskRun.active.values.find { it.id.toString()==value } }
        val expired=ticket!=null && sourceRun?.valid()!=true
        session.getJob()?.cancel()

        val job = appScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val newApprovalState = when {
                    expired -> ToolApprovalState.Denied("定时任务已过期")
                    answer != null -> ToolApprovalState.Answered(answer)
                    approved -> ToolApprovalState.Approved
                    else -> ToolApprovalState.Denied(reason)
                }

                val updatedNodes = session.saveMutex.withLock {
                    val conversation = session.state.value
                    val updatedNodes = conversation.messageNodes.map { node ->
                        node.copy(
                            messages = node.messages.map { msg ->
                                msg.copy(
                                    parts = msg.parts.map { part ->
                                        when {
                                            msg.id==activeMessage.id && part is UIMessagePart.Tool && part.isPending && part.toolCallId == toolCallId -> {
                                                part.copy(approvalState = newApprovalState)
                                            }

                                            else -> part
                                        }
                                    }
                                )
                            }
                        )
                    }
                    val updatedConversation = conversation.copy(messageNodes = updatedNodes)
                    saveConversation(conversationId, updatedConversation)
                    updatedNodes
                }

                // Check if there are still pending tools
                val hasPendingTools = updatedNodes.takeLast(1).any { node ->
                    node.currentMessage.parts.any { part ->
                        part is UIMessagePart.Tool && part.isPending
                    }
                }

                // Only continue generation when all pending tools are handled
                if (!expired && !hasPendingTools && updatedNodes.lastOrNull()?.currentMessage?.id==activeMessage.id) {
                    handleMessageComplete(conversationId,taskRun=sourceRun)
                }

                _generationDoneFlow.emit(conversationId)
            } catch (e: Exception) {
                sourceRun?.done?.complete("失败 · 授权已失效或会话改变")
                Log.e(TAG, "handleToolApproval failed, conversationId=$conversationId, toolCallId=$toolCallId", e)
                addError(e, conversationId, title = context.getString(R.string.error_title_tool_approval))
            }
        }

        session.setJob(job)
        job.start()
    }

    // ---- 处理消息补全 ----

    private suspend fun handleMessageComplete(
        conversationId: Uuid,
        taskRun:TaskRun? = null,
        messageRange: ClosedRange<Int>? = null
    ) {
        val settings = settingsStore.settingsFlow.first()
        val initialConversation = getConversationFlow(conversationId).value
        val assistant = settings.getAssistantById(initialConversation.assistantId)
            ?: settings.getCurrentAssistant()
        val source = initialConversation.currentMessages.take(messageRange?.let { it.endInclusive + 1 }
            ?: initialConversation.messageNodes.size).lastOrNull { it.role == MessageRole.USER }?.id
        val owner = taskRun ?: source?.let { TaskRun.active[it] }
        if(owner!=null) {
            check(owner.valid() && owner.id==source && assistant.id.toString()==owner.task.assistantId)
            owner.job=kotlinx.coroutines.currentCoroutineContext()[Job]
            owner.report("执行中")
        }
        val model = settings.findModelById(assistant.chatModelId ?: settings.chatModelId) ?: run {
            owner?.done?.complete("失败 · 未选择聊天模型")
            return
        }

        val senderName = if (assistant.useAssistantAvatar) {
            assistant.name.ifEmpty { context.getString(R.string.assistant_page_default_assistant) }
        } else {
            model.displayName
        }

        // session 需要在 runCatching 外声明，以便 .onSuccess 中也能访问 saveMutex
        val session = getOrCreateSession(conversationId)

        val generationJob = kotlinx.coroutines.currentCoroutineContext()[Job]
        var lastCheckpoint: List<UIMessage>? = null
        var lastSave = 0L
        var lastDraft = System.nanoTime()
        runCatching {

            // reset suggestions
            updateConversation(conversationId, initialConversation.copy(chatSuggestions = emptyList()))

            // memory tool
            if (!model.abilities.contains(ModelAbility.TOOL)) {
                if (settings.enableWebSearch || mcpManager.getAllAvailableTools(assistant.id, background = owner != null).isNotEmpty()) {
                    addError(
                        IllegalStateException(context.getString(R.string.tools_warning)),
                        conversationId,
                        title = context.getString(R.string.error_title_tool_unavailable)
                    )
                }
            }

            // check invalid messages
            val conversation = getConversationFlow(conversationId).value

            // start generating
            val originalForGeneration = conversation.currentMessages.let {
                if (messageRange != null) {
                    it.subList(messageRange.start, messageRange.endInclusive + 1)
                } else {
                    it
                }
            }
            val autoCompressProjection = history.project(conversation, originalForGeneration, assistant,
                settings, model, owner != null, messageRange != null)
            generationHandler.generateText(
                settings = settings,
                model = model,
                processingStatus = session.processingStatus,
                messages = originalForGeneration,
                contextProjection = autoCompressProjection,
                scheduledRun = owner!=null,
                checkpoint = { snapshot ->
                    if (owner == null && messageRange == null) {
                        lastCheckpoint = snapshot
                        // 已落地的工具每隔一段时间保存一次。未返回的同批工具只标记为未知，绝不自动重放。
                        if (System.currentTimeMillis() - lastSave >= 5000L) {
                            session.saveMutex.withLock {
                                val current = session.state.value
                                if (session.getJob() === generationJob && current.currentMessages.lastOrNull { it.role == MessageRole.USER }?.id == source &&
                                    conversationRepo.existsConversationById(conversationId)) {
                                    val tail = snapshot.last().finishPendingTools(::interruptTool)
                                    val safe = current.applyReply(originalForGeneration, snapshot.dropLast(1) + tail, false)
                                    val persisted = conversationRepo.windows.commit(safe)
                                    // Keep the live, unmodified tool state in memory; persist only interrupted tools.
                                    session.state.value = persisted.applyReply(originalForGeneration, snapshot, false)
                                    lastSave = System.currentTimeMillis()
                                }
                            }
                        }
                    }
                },
                validTools = {
                    val live = settingsStore.settingsFlow.value
                    val current = live.getAssistantById(assistant.id)
                    (owner?.valid() != false) && current != null && current.toolRules == assistant.toolRules &&
                        current.useGlobalMemory == assistant.useGlobalMemory && current.enableMemory == assistant.enableMemory &&
                        live.autoApproveAllTools == settings.autoApproveAllTools &&
                        current.workspaceId == assistant.workspaceId && live.forceConfirmToolCalls == settings.forceConfirmToolCalls &&
                        current.workModeEnabled == assistant.workModeEnabled && current.mcpServers == assistant.mcpServers &&
                        current.externalMemoryIds == assistant.externalMemoryIds &&
                        live.externalMemories.filter { it.id in current.externalMemoryIds } ==
                            settings.externalMemories.filter { it.id in assistant.externalMemoryIds } &&
                        live.mcpServers.filter { it.id in current.mcpServers } ==
                            settings.mcpServers.filter { it.id in assistant.mcpServers }
                },
                assistant = assistant,
                conversationSystemPrompt = conversation.customSystemPrompt,
                workspaceCwd = conversation.workspaceCwd,
                inputTransformers = buildList {
                    // 压缩开启时不再单独插 <time_reminder>：每条消息末尾已经带 <current_time>，
                    // 这条提醒多余且会随消息位置变化，让请求前缀对不上，缓存全灭。
                    if (autoCompressProjection?.summary == null) {
                        addAll(inputTransformers)
                    } else {
                        addAll(inputTransformers.filterNot { it === TimeReminderTransformer })
                    }
                    add(templateTransformer)
                    add(workspaceReminderTransformer)
                    add(AppendCurrentTimeTransformer)
                    add(HolidayReminderTransformer)
                },
                outputTransformers = outputTransformers,
                tools = buildList {
                    if (settings.enableWebSearch && me.rerere.ai.provider.BuiltInTools.Search !in model.tools) {
                        addAll(createSearchTools(settings))
                    }
addAll(localTools.getTools(assistant.localTools, me.rerere.rikkahub.data.ai.tools.ToolInvocationContext(
    callerAssistantId = assistant.id.toString(),
    callerConversationId = conversationId.toString(),
)))
                    // System tools (location, notifications, calendar, alarm, camera)
                    val systemToolsOptions = settings.systemToolsSetting.getEnabledOptions().toMutableSet()
                    // Ombre Brain 记忆由绑定的 MCP 工具与自动只读召回处理，不再启用旧 Supabase 查询工具。
                    if (systemToolsOptions.isNotEmpty()) {
                        val systemTools = SystemTools(context, settings)
                        addAll(systemTools.getTools(systemToolsOptions, conversation.currentMessages, filesManager))
                    }
                    addAll(createWorkspaceToolsIfReady(assistant.workspaceId?.toString(), conversation.workspaceCwd))
                    if (assistant.enabledSkills.isNotEmpty()) {
                        addAll(
                            createSkillTools(
                                enabledSkills = assistant.enabledSkills,
                                allSkills = skillManager.listSkills(),
                                skillManager = skillManager,
                            )
                        )
                    }
                    mcpManager.getAllAvailableTools(assistant.id, background = owner != null).forEach { (serverId, tool) ->
                        add(
                            Tool(
                                name = ToolNaming.buildMcpToolName(serverId, tool.name),
                                description = tool.description ?: "",
                                parameters = { tool.inputSchema },
                                needsApproval = tool.needsApproval,
                                execute = {
                                    mcpManager.callTool(assistant.id, serverId, tool.name, it.jsonObject, background = owner != null)
                                },
                            )
                        )
                    }
                    if (owner == null && model.abilities.contains(ModelAbility.TOOL) &&
                        settings.proactiveMessageSetting.enabled && settings.proactiveMessageSetting.allowFollowUp &&
                        me.rerere.rikkahub.data.service.LetterSchedule.owner(settings) == assistant.id.toString()) {
                        add(me.rerere.rikkahub.data.service.visitTool(context, settingsStore, assistant.id, conversationId))
                    }
                    // Plugin tools
                    addAll(pluginToolProvider.getTools())
                    // 定时任务：AI 可以自己建，但只能填内容/时间/窗口，执行助手与会话继承当前对话
                    add(
                        createScheduledTaskTool(
                            store = me.rerere.rikkahub.data.scheduledtask.ScheduledTaskStore(context),
                            conversationRepository = conversationRepo,
                            assistantId = assistant.id.toString(),
                            conversationId = conversationId.toString(),
                        )
                    )
                    // 工作模式：关闭时只给「申请开启」，开启后才注入文档工具。
                    // 这样「关闭时模型只知道一句话」是结构上保证的，不靠提示词。
                    if (assistant.chatImageMode in setOf("ask","auto") && settings.imageProblem() == null) {
                        val scheduled = owner!=null
                        val mode = if(scheduled && assistant.toolRules["task_image"]!="auto") "ask" else assistant.chatImageMode
                        add(me.rerere.rikkahub.data.ai.tools.chatImageTool(providerManager,filesManager,mode,
                            context,assistant,originalForGeneration,
                            settings={ settingsStore.settingsFlow.value }, allowed={ current ->
                                current.getAssistantById(assistant.id)?.let { current.imageStamp(it)==settings.imageStamp(assistant) }==true &&
                                    current.imageGenerationModelId == settings.imageGenerationModelId &&
                                    current.providers == settings.providers
                            }))
                    }
                    if (assistant.workModeEnabled) {
                        addAll(createWorkModeDocumentTools(filesManager))
                    } else {
                        add(
                            createRequestWorkModeTool {
                                // 只读：真正开启由聊天页的授权弹窗负责
                                settingsStore.settingsFlow.value.assistants
                                    .firstOrNull { it.id == assistant.id }
                                    ?.workModeEnabled == true
                            }
                        )
                    }
                },
                pluginPromptInjections = pluginToolProvider.getPluginPromptInjections(),
                conversationId = conversationId.toString(),
            ).onCompletion { cause ->
                if (session.getJob() !== generationJob) return@onCompletion
                session.processingStatus.value = null
                // 取消 Live Update 通知
                cancelLiveUpdateNotification(conversationId)

                // 可能被取消了，或者意外结束，兜底更新
                val active = session.state.value
                val changedAt = messageRange?.let { it.endInclusive + 1 } ?: active.messageNodes.lastIndex
                val updatedConversation = active.copy(
                    messageNodes = active.messageNodes.mapIndexed { index, node ->
                        if (index != changedAt) node else node.copy(messages = node.messages.mapIndexed { i, m ->
                            if (i == node.selectIndex) m.finishReasoning() else m
                        })
                    }, updateAt = Instant.now()
                )
                updateConversation(conversationId, updatedConversation)

                // Show notification if app is not in foreground
                if (cause == null && updatedConversation.currentMessages.lastOrNull()?.getTools()?.none { it.isPending } != false &&
                    !isForeground.value && settings.displaySetting.enableNotificationOnMessageGeneration) {
                    sendGenerationDoneNotification(conversationId, senderName)
                }
            }.collect { chunk ->
                when (chunk) {
                    is GenerationChunk.Messages -> {
                        if(owner!=null && (!owner.valid() || getConversationFlow(conversationId).value.currentMessages.lastOrNull { it.role==MessageRole.USER }?.id!=owner.id)) throw kotlinx.coroutines.CancellationException("任务已结束")
                        if (session.getJob() !== generationJob) throw kotlinx.coroutines.CancellationException("会话已变化")
                        val restoredMessages = chunk.messages
                        session.saveMutex.withLock {
                            if (session.getJob() !== generationJob) throw CancellationException("生成已取消")
                            val live = session.state.value
                            val updated = live.applyReply(originalForGeneration, restoredMessages, messageRange != null)
                            val tail = restoredMessages.lastOrNull()
                            // Persist a plain-text draft for process death, not a partial tool request or base64 image.
                            if (owner == null && messageRange == null && tail?.role == MessageRole.ASSISTANT &&
                                System.nanoTime() - lastDraft >= 8_000_000_000L && tail.getTools().isEmpty() &&
                                tail.parts.isNotEmpty() && tail.parts.all { it is UIMessagePart.Text || it is UIMessagePart.Reasoning }) {
                                val stable = updated.applyReply(originalForGeneration,
                                    restoredMessages.dropLast(1) + tail.finishReasoning(), false)
                                val saved = conversationRepo.windows.commit(stable)
                                session.state.value = saved.applyReply(originalForGeneration, restoredMessages, false)
                                lastDraft = System.nanoTime()
                            } else session.state.value = updated
                        }

                        // 如果应用不在前台，发送 Live Update 通知
                        if (!isForeground.value && settings.displaySetting.enableNotificationOnMessageGeneration && settings.displaySetting.enableLiveUpdateNotification) {
                            sendLiveUpdateNotification(conversationId, restoredMessages, senderName)
                        }
                    }
                }
            }
        }.onFailure {
            // 取消 Live Update 通知
            cancelLiveUpdateNotification(conversationId)

            if (owner == null && messageRange == null) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    runCatching {
                        session.saveMutex.withLock {
                            val current = session.state.value
                            if (session.getJob() !== generationJob || current.currentMessages.lastOrNull { it.role == MessageRole.USER }?.id != source ||
                                !conversationRepo.existsConversationById(conversationId)) return@withLock
                            val saved = lastCheckpoint
                            val last = current.currentMessages.lastOrNull()
                            val latest = if (saved != null && (last?.role != MessageRole.ASSISTANT ||
                                    saved.last().getTools().count { it.isExecuted } > last.getTools().count { it.isExecuted })) {
                                current.applyReply(initialConversation.currentMessages, saved, false)
                            } else current
                            val tail = latest.currentMessages.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT } ?: return@withLock
                            val finished = tail.finishPendingTools(::interruptTool).finishReasoning()
                            saveConversation(conversationId, latest.updateCurrentMessages(latest.currentMessages.dropLast(1) + finished))
                        }
                    }.onFailure { saveError -> addError(saveError, conversationId, title = "中断记录保存失败") }
                }
            }
            it.printStackTrace()
            owner?.done?.complete(if(it is kotlinx.coroutines.CancellationException) "已取消" else "失败 · 模型请求异常，检查服务和网络")
            addError(it, conversationId, title = context.getString(R.string.error_title_generation))
            Logging.log(TAG, "handleMessageComplete: $it")
            Logging.log(TAG, it.stackTraceToString())
        }.onSuccess {
            val finalConversation = session.saveMutex.withLock {
                val latest = getConversationFlow(conversationId).value
                if(owner!=null && (!owner.valid() || latest.currentMessages.lastOrNull { it.role==MessageRole.USER }?.id!=owner.id)) throw kotlinx.coroutines.CancellationException("任务已结束")
                check(session.getJob() === generationJob) { "生成已失效" }
                saveConversation(conversationId, latest)
                session.state.value
            }

            owner?.inspect(finalConversation)
            if(owner!=null) return@onSuccess
            if (messageRange != null) return@onSuccess
            if (assistant.autoCompressEnabled && finalConversation.currentMessages.lastOrNull()?.getTools()?.none { !it.isExecuted } != false) {
                appScope.launch(Dispatchers.IO) { history.roll(finalConversation.id, assistant.id) }
            }
            if (assistant.enableMemory && messageRange == null) {
                val reply = finalConversation.currentMessages.lastOrNull()
                if (reply != null && reply.role == MessageRole.ASSISTANT && reply.toText().isNotBlank() &&
                    reply.getTools().all { it.isExecuted }) {
                    appScope.launch(Dispatchers.IO) {
                        try {
                            if (!memoryRepository.noteTurn(assistant, conversationId.toString(), reply)) return@launch
                            kotlinx.coroutines.delay(60_000)
                            if (session.getJob()?.isActive == true) return@launch
                            val current = conversationRepo.tail(conversationId) ?: return@launch
                            if (current.currentMessages.lastOrNull()?.id == reply.id) {
                                memoryRepository.dream(assistant, current, providerManager)
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { Log.w(TAG, "记忆整理未完成，原聊天不受影响") }
                    }
                }
            }
            // 自动唤起网易云音乐：扫描刚完成的 assistant 文本中的 orpheus:// scheme
            try {
                val lastAssistantMessage = finalConversation.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
                val messageText = lastAssistantMessage?.toText() ?: ""
                launchNeteaseCloudMusic(messageText)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to launch NetEase Cloud Music", e)
            }

            // 普通聊天只清理历史兼容标记。主动拉起由主动消息页单独授权。
            try {
                val lastAssistantMessage = finalConversation.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
                val rawText = lastAssistantMessage?.parts?.filterIsInstance<UIMessagePart.Text>()
                    ?.joinToString("\n") { it.text } ?: ""
                if (rawText.contains("[JUMP]", ignoreCase = true)) {
                    // 从展示给用户的消息文本中移除 [JUMP] 标记
                    val cleanedText = rawText.replace("\\[JUMP]".toRegex(RegexOption.IGNORE_CASE), "").trim()
                    if (lastAssistantMessage != null && cleanedText != rawText) {
                        val cleanedMessage = lastAssistantMessage.copy(
                            parts = lastAssistantMessage.parts.map { part ->
                                if (part is UIMessagePart.Text) {
                                    UIMessagePart.Text(part.text.replace("\\[JUMP]".toRegex(RegexOption.IGNORE_CASE), "").trim())
                                } else {
                                    part
                                }
                            }
                        )
                        // 更新对话状态并持久化
                        val cleanedConversation = finalConversation.copy(
                            messageNodes = finalConversation.messageNodes.map { node ->
                                node.copy(
                                    messages = node.messages.map { msg ->
                                        if (msg.id == cleanedMessage.id) cleanedMessage else msg
                                    }
                                )
                            }
                        )
                        session.saveMutex.withLock {
                            if (session.getJob() === generationJob) saveConversation(conversationId, cleanedConversation)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to handle [JUMP] in normal chat", e)
            }

            // 触发 message_received 事件钩子
            // 同 message_sent: 用 appScope.launch 提交独立协程, 不阻塞 handleMessageComplete
            // 后续的标题生成/建议生成等流程, 也不随上一条消息的 job 取消而中断。
            runCatching {
                val lastAssistantMessage = finalConversation.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
                val eventData = JsonObject(
                    mapOf(
                        "assistant_id" to JsonPrimitive(assistant.id.toString()),
                        "conversation_id" to JsonPrimitive(conversationId.toString()),
                        "message" to JsonPrimitive(lastAssistantMessage?.toText() ?: ""),
                        "role" to JsonPrimitive("assistant"),
                        "timestamp" to JsonPrimitive(System.currentTimeMillis())
                    )
                )
                appScope.launch {
                    try {
                        pluginLoader.callEvent("message_received", eventData)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to trigger message_received event", e)
                    }
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to trigger message_received event", e)
            }

            launchWithConversationReference(conversationId) {
                generateTitle(conversationId, finalConversation)
            }
            launchWithConversationReference(conversationId) {
                generateSuggestion(conversationId, finalConversation)
            }

            // Ombre Brain 不自动保存 AI 回复；写入由助手自行判断并调用已绑定的 OB MCP 工具。
        }
    }

    private suspend fun createWorkspaceToolsIfReady(workspaceId: String?, cwd: String? = null): List<Tool> {
        if (workspaceId.isNullOrBlank()) return emptyList()
        val workspace = workspaceRepository.getById(workspaceId) ?: return emptyList()
        if (workspace.shellStatus != WorkspaceShellStatus.READY.name) {
            Log.d(
                TAG,
                "createWorkspaceToolsIfReady: skip workspace tools, workspace=$workspaceId, status=${workspace.shellStatus}"
            )
            return emptyList()
        }
        return createWorkspaceTools(workspaceId, workspaceRepository, cwd)
    }

    // ---- 检查无效消息 ----


    private fun interruptTool(tool: UIMessagePart.Tool) = tool.copy(
        output = listOf(UIMessagePart.Text("""{"status":"cancelled","error":"任务中断，执行结果未知，请先检查实际状态，不要自动重放。"}""")),
        approvalState = ToolApprovalState.Denied("任务中断，结果未知"),
    )

    private fun cancelToolByUser(tool: UIMessagePart.Tool): UIMessagePart.Tool {
        return tool.copy(
            output = listOf(
                UIMessagePart.Text(
                    """{"status":"cancelled","error":"Generation cancelled by user before tool execution completed."}"""
                )
            ),
            approvalState = ToolApprovalState.Denied("Generation cancelled by user")
        )
    }

    // ---- 生成标题 ----

    suspend fun generateTitle(
        conversationId: Uuid,
        conversation: Conversation,
        force: Boolean = false
    ) {
        val shouldGenerate = when {
            force -> true
            conversation.title.isBlank() -> true
            else -> false
        }
        if (!shouldGenerate) return

        runCatching {
            val settings = settingsStore.settingsFlow.first()
            val model = settings.findModelById(settings.titleModelId) ?: return
            val provider = model.findProvider(settings.providers) ?: return

            val providerHandler = providerManager.getProviderByType(provider)
            val result = providerHandler.generateText(
                providerSetting = provider,
                messages = listOf(
                    UIMessage.user(
                        prompt = settings.titlePrompt.applyPlaceholders(
                            "locale" to Locale.getDefault().displayName,
                            "content" to conversation.currentMessages
                                .takeLast(4).joinToString("\n\n") { it.summaryAsText() })
                    ),
                ),
                params = TextGenerationParams(
                    model = model,
                    reasoningLevel = ReasoningLevel.OFF,
                ),
            )

            val session = getOrCreateSession(conversationId)
            session.saveMutex.withLock {
                // 生成完，conversation可能不是最新了，因此需要重新获取
                if (session.getJob() != null && session.state.value.window?.version != conversation.window?.version) return@withLock
                conversationRepo.tail(conversation.id)?.takeIf {
                    it.assistantId == conversation.assistantId && (force || it.title.isBlank())
                }?.let {
                    saveConversation(
                        conversationId,
                        it.copy(title = result.choices[0].message?.toText()?.trim() ?: "")
                    )
                }
            }
        }.onFailure {
            it.printStackTrace()
            Log.e(TAG, "generateTitle failed, conversationId=$conversationId", it)
            addError(
                error = it,
                conversationId = conversationId,
                title = context.getString(R.string.error_title_generate_title),
                solution = ChatErrorSolution.CheckTitleModelSettings,
            )
        }
    }

    // ---- 生成建议 ----

    suspend fun generateSuggestion(conversationId: Uuid, conversation: Conversation) {
        runCatching {
            val settings = settingsStore.settingsFlow.first()
            val model = settings.findModelById(settings.suggestionModelId) ?: return
            val provider = model.findProvider(settings.providers) ?: return

            val session = getOrCreateSession(conversationId)
            session.saveMutex.withLock {
                updateConversation(
                    conversationId,
                    session.state.value.copy(chatSuggestions = emptyList())
                )
            }

            val providerHandler = providerManager.getProviderByType(provider)
            val result = providerHandler.generateText(
                providerSetting = provider,
                messages = listOf(
                    UIMessage.user(
                        settings.suggestionPrompt.applyPlaceholders(
                            "locale" to Locale.getDefault().displayName,
                            "content" to conversation.currentMessages
                                .takeLast(8).joinToString("\n\n") { it.summaryAsText() }),
                    )
                ),
                params = TextGenerationParams(
                    model = model,
                    reasoningLevel = ReasoningLevel.OFF,
                ),
            )
            val suggestions =
                result.choices[0].message?.toText()?.split("\n")?.map { it.trim() }
                    ?.filter { it.isNotBlank() } ?: emptyList()

            session.saveMutex.withLock {
                val latestConversation = conversationRepo.tail(conversationId) ?: return@withLock
                if (session.getJob() != null && session.state.value.window?.version != conversation.window?.version) return@withLock
                if (latestConversation.currentMessages.lastOrNull()?.id != conversation.currentMessages.lastOrNull()?.id) return@withLock
                saveConversation(
                    conversationId,
                    latestConversation.copy(
                        chatSuggestions = suggestions.take(10)
                    )
                )
            }
        }.onFailure {
            it.printStackTrace()
            Log.e(TAG, "generateSuggestion failed, conversationId=$conversationId", it)
        }
    }

    // ---- 自动压缩（只影响模型看到的上下文，不改动保存的对话） ----

    private val history by lazy {
        HistoryEngine(context, conversationRepo, memoryRepository, settingsStore, providerManager)
    }
    suspend fun compressConversation(
        conversationId: Uuid,
        conversation: Conversation,
        additionalPrompt: String,
        targetTokens: Int,
        keepRecentMessages: Int = 32
    ): Result<Unit> = runCatching {
        check(conversation.id == conversationId)
        history.manual(conversationId, conversation.assistantId, settingsStore.settingsFlow.first(), additionalPrompt, targetTokens, keepRecentMessages)
    }

    // ---- 通知 ----

    private fun sendGenerationDoneNotification(conversationId: Uuid, senderName: String) {
        // 先取消 Live Update 通知
        cancelLiveUpdateNotification(conversationId)

        val conversation = getConversationFlow(conversationId).value
        context.sendNotification(
            channelId = CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
            notificationId = 1
        ) {
            title = senderName
            content = conversation.currentMessages.lastOrNull()?.toText()?.take(50)?.trim() ?: ""
            autoCancel = true
            useDefaults = true
            category = NotificationCompat.CATEGORY_MESSAGE
            contentIntent = getPendingIntent(context, conversationId)
        }
    }

    private fun getLiveUpdateNotificationId(conversationId: Uuid): Int {
        return conversationId.hashCode() + 10000
    }

    private fun sendLiveUpdateNotification(
        conversationId: Uuid,
        messages: List<UIMessage>,
        senderName: String
    ) {
        val lastMessage = messages.lastOrNull() ?: return
        val parts = lastMessage.parts

        // 确定当前状态
        val (chipText, statusText, contentText) = determineNotificationContent(parts)

        context.sendNotification(
            channelId = CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID,
            notificationId = getLiveUpdateNotificationId(conversationId)
        ) {
            title = senderName
            content = contentText
            subText = statusText
            ongoing = true
            onlyAlertOnce = true
            category = NotificationCompat.CATEGORY_PROGRESS
            useBigTextStyle = true
            contentIntent = getPendingIntent(context, conversationId)
            requestPromotedOngoing = true
            shortCriticalText = chipText
        }
    }

    private fun determineNotificationContent(parts: List<UIMessagePart>): Triple<String, String, String> {
        // 检查最近的 part 来确定状态
        val lastReasoning = parts.filterIsInstance<UIMessagePart.Reasoning>().lastOrNull()
        val lastTool = parts.filterIsInstance<UIMessagePart.Tool>().lastOrNull()
        val lastText = parts.filterIsInstance<UIMessagePart.Text>().lastOrNull()

        return when {
            // 正在执行工具
            lastTool != null && !lastTool.isExecuted -> {
                val toolName = ToolNaming.toDisplayName(lastTool.toolName)
                Triple(
                    context.getString(R.string.notification_live_update_chip_tool),
                    context.getString(R.string.notification_live_update_tool, toolName),
                    lastTool.input.take(100)
                )
            }
            // 正在思考（Reasoning 未结束）
            lastReasoning != null && lastReasoning.finishedAt == null -> {
                Triple(
                    context.getString(R.string.notification_live_update_chip_thinking),
                    context.getString(R.string.notification_live_update_thinking),
                    lastReasoning.reasoning.takeLast(200)
                )
            }
            // 正在写回复
            lastText != null -> {
                Triple(
                    context.getString(R.string.notification_live_update_chip_writing),
                    context.getString(R.string.notification_live_update_writing),
                    lastText.text.takeLast(200)
                )
            }
            // 默认状态
            else -> {
                Triple(
                    context.getString(R.string.notification_live_update_chip_writing),
                    context.getString(R.string.notification_live_update_title),
                    ""
                )
            }
        }
    }

    private fun cancelLiveUpdateNotification(conversationId: Uuid) {
        context.cancelNotification(getLiveUpdateNotificationId(conversationId))
    }

    private fun getPendingIntent(context: Context, conversationId: Uuid): PendingIntent {
        val intent = Intent(context, RouteActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("conversationId", conversationId.toString())
        }
        return PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    // ---- 对话状态更新 ----

    internal fun updateConversation(conversationId: Uuid, conversation: Conversation) {
        if (conversation.id != conversationId) return
        val session = getOrCreateSession(conversationId)
        // Swapping or evicting a page is not file deletion. Files are reclaimed only on explicit operations.
        session.state.value = conversation
    }

    fun updateConversationState(conversationId: Uuid, update: (Conversation) -> Conversation) {
        val current = getConversationFlow(conversationId).value
        updateConversation(conversationId, update(current))
    }

    /**
     * 移动会话到文件夹（folderId 为 null 表示移出到未归类）。
     *
     * 若该会话当前有活跃 session（正在查看或后台生成），先同步内存态再落库：
     * 否则仅改数据库 folder_id，而内存里那份 Conversation 仍是旧 folderId，
     * 后续任意 saveConversation(id, state.value) 会用整对象把 folder_id 覆盖回旧值，导致移动丢失。
     * 先改内存可确保这段窗口内的整对象保存也带上新 folderId。
     */
    suspend fun moveConversationToFolder(conversationId: Uuid, folderId: Uuid?) {
        if (sessions.containsKey(conversationId)) {
            updateConversationState(conversationId) { it.copy(folderId = folderId) }
        }
        conversationRepo.updateConversationFolderId(conversationId, folderId)
    }

    /**
     * 文件夹内是否存在正在生成回复的会话。
     * 仅活跃 session 可能在生成；内存态 folderId 为权威（移动会先同步内存态）。
     */
    fun hasGeneratingConversationInFolder(folderId: Uuid): Boolean {
        return sessions.values.any { it.isGenerating && it.state.value.folderId == folderId }
    }

    /**
     * 删除文件夹（folder_id 归属会被清空，会话本身保留）。
     *
     * 先把内存中归属该文件夹的活跃 session folderId 置空，再删库：
     * 否则 clearFolder 只改了数据库，而活跃 session 内存态仍指向该文件夹，
     * 后续整对象保存会写回一个已被删除的 folder_id，导致会话在列表中悬空。
     */
    suspend fun deleteFolder(folderId: Uuid) {
        sessions.values
            .filter { it.state.value.folderId == folderId }
            .forEach { updateConversationState(it.id) { c -> c.copy(folderId = null) } }
        folderRepository.deleteFolder(folderId)
    }

    // Callers serialize mutations with the session lock. Publish only after the transaction commits.
    suspend fun saveConversation(conversationId: Uuid, conversation: Conversation) {
        require(conversation.id == conversationId)
        if (conversation.window == null && conversation.messageNodes.isEmpty() && conversation.title.isBlank()) return
        val saved = if (conversation.window == null) {
            check(!conversationRepo.existsConversationById(conversationId)) { "会话已存在，拒绝覆盖" }
            conversationRepo.insertConversation(conversation.copy(newConversation = false))
            checkNotNull(conversationRepo.tail(conversationId))
        } else conversationRepo.windows.commit(conversation)
        updateConversation(conversationId, saved)
    }

    internal suspend fun changeHeader(id: Uuid, change: (Conversation) -> Conversation) {
        val session = getOrCreateSession(id)
        session.saveMutex.withLock {
            check(session.getJob() == null) { "请先结束当前回复" }
            val page = conversationRepo.tail(id) ?: session.state.value.also { check(it.newConversation) }
            val next = change(page)
            require(page.messageNodes === next.messageNodes)
            if (page.assistantId != next.assistantId) {
                // Legacy clients did not save the owner of a recall grant. Bind it before a move.
                val prefs = LongChat.prefs(context, id.toString())
                if (!prefs.contains("grantedTo")) kotlinx.coroutines.withContext(Dispatchers.IO) {
                    check(prefs.edit().putString("grantedTo", page.assistantId.toString()).commit())
                }
            }
            if (page.window == null && page.messageNodes.isEmpty() && next.title.isEmpty()) {
                session.state.value = next
            } else saveConversation(id, next)
        }
    }

    private suspend fun forMessage(id: Uuid, message: Uuid, before: Int = 48): Conversation {
        val current = getOrCreateSession(id).state.value
        val known = current.getMessageNodeByMessageId(message)
        if (current.window == null && current.newConversation && known != null) return current
        return conversationRepo.windows.page(id, target = known?.id?.toString() ?: message.toString(),
            byMessage = known == null, before = before) ?: throw NotFoundException("找不到消息")
    }

    private suspend fun mutate(
        id: Uuid, target: Uuid, nodeKey: Boolean = false,
        change: (Conversation) -> Conversation?,
    ) {
        val session = getOrCreateSession(id)
        session.saveMutex.withLock {
            check(session.getJob() == null) { "请先结束生成，再修改历史" }
            val page = if (nodeKey) conversationRepo.windows.page(id, target = target.toString())
                ?: throw NotFoundException("找不到节点") else forMessage(id, target)
            val next = change(page) ?: return@withLock
            if (page.window == null) {
                updateConversation(id, next)
                return@withLock
            }
            val removed = if (next.messageNodes.size < page.messageNodes.size)
                checkNotNull(page.getMessageNodeByMessageId(target)).id else null
            val saved = conversationRepo.windows.commit(next, removed)
            updateConversation(id, if (saved.atEnd && removed == null) saved else checkNotNull(conversationRepo.tail(id)))
        }
    }

    internal suspend fun replaceNode(id: Uuid, old: me.rerere.rikkahub.data.model.MessageNode,
        node: me.rerere.rikkahub.data.model.MessageNode) {
        require(node.id == old.id)
        mutate(id, old.id, nodeKey = true) { page ->
            page.copy(messageNodes = page.messageNodes.map { n ->
                if (n.id != old.id) n else {
                    check(n.messages == old.messages && n.selectIndex == old.selectIndex) { "分支已变化，请重试" }
                    node.copy(isFavorite = n.isFavorite)
                }
            })
        }
    }

    // ---- 翻译消息 ----

    fun translateMessage(
        conversationId: Uuid,
        message: UIMessage,
        targetLanguage: Locale
    ) {
        appScope.launch(Dispatchers.IO) {
            try {
                val settings = settingsStore.settingsFlow.first()

                val messageText = message.parts.filterIsInstance<UIMessagePart.Text>()
                    .joinToString("\n\n") { it.text }
                    .trim()

                if (messageText.isBlank()) return@launch

                // Set loading state for translation
                var result = ""

                generationHandler.translateText(
                    settings = settings,
                    sourceText = messageText,
                    targetLanguage = targetLanguage
                ) { translatedText ->
                    // Update translation field in real-time
                    result = translatedText
                }.collect { /* Final translation already handled in onStreamUpdate */ }

                // Save the conversation after translation is complete
                if (result.isNotBlank()) saveTranslation(conversationId, message.id, result)
            } catch (e: Exception) {
                // Clear translation field on error
                addError(e, conversationId, title = context.getString(R.string.error_title_translate_message))
            }
        }
    }

    private suspend fun saveTranslation(conversationId: Uuid, messageId: Uuid, translationText: String?) {
        mutate(conversationId, messageId) { currentConversation ->
            val updatedNodes = currentConversation.messageNodes.map { node ->
            if (node.messages.any { it.id == messageId }) {
                val updatedMessages = node.messages.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(translation = translationText)
                    } else {
                        msg
                    }
                }
                node.copy(messages = updatedMessages)
            } else {
                node
            }
        }

            currentConversation.copy(messageNodes = updatedNodes)
        }
    }

    // ---- 消息操作 ----

    suspend fun editMessage(
        conversationId: Uuid,
        messageId: Uuid,
        parts: List<UIMessagePart>
    ) {
        if (parts.isEmptyInputMessage()) return

        val settings = settingsStore.settingsFlow.first()
        mutate(conversationId, messageId) { currentConversation ->
        val assistant = settings.getAssistantById(currentConversation.assistantId)
            ?: settings.getCurrentAssistant()
        val processedParts = preprocessUserInputParts(parts, assistant)
        var edited = false

        val updatedNodes = currentConversation.messageNodes.map { node ->
            if (!node.messages.any { it.id == messageId }) {
                return@map node
            }
            edited = true

            node.copy(
                messages = node.messages + UIMessage(
                    role = node.role,
                    parts = processedParts,
                ),
                selectIndex = node.messages.size
            )
        }

            if (!edited) null else currentConversation.copy(messageNodes = updatedNodes)
        }
    }

    suspend fun forkConversationAtMessage(
        conversationId: Uuid,
        messageId: Uuid
    ): Conversation {
        return conversationRepo.windows.fork(conversationId, messageId) { node ->
            node.copy(id = Uuid.random(), isFavorite = false, messages = node.messages.map { message ->
                message.copy(parts = message.parts.map { it.copyWithForkedFileUrl() })
            })
        }
    }

    suspend fun selectMessageNode(
        conversationId: Uuid,
        nodeId: Uuid,
        selectIndex: Int
    ) {
        mutate(conversationId, nodeId, nodeKey = true) { currentConversation ->
        val targetNode = currentConversation.messageNodes.firstOrNull { it.id == nodeId }
            ?: throw NotFoundException("Message node not found")

        if (selectIndex !in targetNode.messages.indices) {
            throw BadRequestException("Invalid selectIndex")
        }

        if (targetNode.selectIndex == selectIndex) {
            return@mutate null
        }

        val updatedNodes = currentConversation.messageNodes.map { node ->
            if (node.id == nodeId) {
                node.copy(selectIndex = selectIndex)
            } else {
                node
            }
        }

            currentConversation.copy(messageNodes = updatedNodes)
        }
    }

    suspend fun deleteMessage(
        conversationId: Uuid,
        messageId: Uuid,
        failIfMissing: Boolean = true,
    ) {
        mutate(conversationId, messageId) { current ->
            buildConversationAfterMessageDelete(current, messageId).also {
                if (it == null && failIfMissing) throw NotFoundException("Message not found")
            }
        }
    }

    suspend fun deleteMessage(
        conversationId: Uuid,
        message: UIMessage,
    ) {
        deleteMessage(conversationId, message.id, failIfMissing = false)
    }

    private fun buildConversationAfterMessageDelete(
        conversation: Conversation,
        messageId: Uuid,
    ): Conversation? {
        val targetNodeIndex = conversation.messageNodes.indexOfFirst { node ->
            node.messages.any { it.id == messageId }
        }
        if (targetNodeIndex == -1) {
            return null
        }

        val updatedNodes = conversation.messageNodes.mapIndexedNotNull { index, node ->
            if (index != targetNodeIndex) {
                return@mapIndexedNotNull node
            }

            val nextMessages = node.messages.filterNot { it.id == messageId }
            if (nextMessages.isEmpty()) {
                return@mapIndexedNotNull null
            }

            val nextSelectIndex = nextMessages.indexOfFirst { it.id == node.currentMessage.id }
                .takeIf { it >= 0 } ?: node.selectIndex.coerceAtMost(nextMessages.lastIndex)
            node.copy(
                messages = nextMessages,
                selectIndex = nextSelectIndex,
            )
        }

        return conversation.copy(messageNodes = updatedNodes)
    }

    private fun UIMessagePart.copyWithForkedFileUrl(): UIMessagePart {
        fun copyLocalFileIfNeeded(url: String): String {
            if (!url.startsWith("file:")) return url
            val copied = filesManager.createChatFilesByContents(listOf(url.toUri())).firstOrNull()
            return checkNotNull(copied) { "附件复制失败，原会话未修改" }.toString()
        }

        return when (this) {
            is UIMessagePart.Image -> copy(url = copyLocalFileIfNeeded(url))
            is UIMessagePart.Document -> copy(url = copyLocalFileIfNeeded(url))
            is UIMessagePart.Video -> copy(url = copyLocalFileIfNeeded(url))
            is UIMessagePart.Audio -> copy(url = copyLocalFileIfNeeded(url))
            is UIMessagePart.VoiceMessage -> copy(url = copyLocalFileIfNeeded(url))
            is UIMessagePart.Tool -> copy(output = output.map { it.copyWithForkedFileUrl() })
            else -> this
        }
    }

    fun clearTranslationField(conversationId: Uuid, messageId: Uuid) {
        appScope.launch {
            runCatching { saveTranslation(conversationId, messageId, null) }
                .onFailure { addError(it, conversationId, title = "移除翻译失败") }
        }
    }

    // 停止当前会话生成任务（不清理会话缓存）
    suspend fun stopGeneration(conversationId: Uuid) {
        val session = sessions[conversationId] ?: return
        val job = session.getJob() ?: return
        session.processingStatus.value = "正在停止…"
        job.cancel()
        job.join()
        session.saveMutex.withLock {
            if (session.getJob() != null) return@withLock
            session.processingStatus.value = null
            val current = session.state.value
            val last = current.currentMessages.lastOrNull() ?: return@withLock
            val updated = last.finishPendingTools(::cancelToolByUser)
            if (updated != last && conversationRepo.existsConversationById(conversationId)) {
                saveConversation(conversationId, current.updateCurrentMessages(current.currentMessages.dropLast(1) + updated))
            }
        }
    }

    /**
     * 扫描 AI 回复文本中的网易云音乐链接并自动唤起播放指定歌曲。
     *
     * 网易云音乐 scheme 解析规则（外部调用实测）：
     * - `orpheus://song/{id}`        仅跳转歌曲页，不自动播放（停留在原队列）
     * - `orpheus://song/{id}/?autoplay=1`  跳转并自动播放该歌曲（推荐）
     * - `https://music.163.com/song?id={id}` 在部分 ROM（如华为）会被浏览器劫持，不可靠
     *
     * 因此统一使用带 autoplay=1 的 orpheus scheme，并强制用网易云包名打开。
     */
    private fun launchNeteaseCloudMusic(text: String) {
        if (text.isBlank()) return
        val songId = extractNeteaseSongId(text) ?: return
        val uri = "orpheus://song/$songId/?autoplay=1"
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri.toUri()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                setPackage("com.netease.cloudmusic")
            }
            context.startActivity(intent)
            Logging.log(TAG, "Launched NetEase Cloud Music, songId=$songId, uri=$uri")
        }.onFailure { e ->
            // 兜底 1：去掉包名限制（极少数定制 ROM 带 package 会被拦截）
            runCatching {
                val fallback = Intent(Intent.ACTION_VIEW, uri.toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                Logging.log(TAG, "Launched NetEase Cloud Music (no package), songId=$songId")
            }.onFailure {
                // 兜底 2：orpheuswidget:// scheme（部分版本只认这个）
                runCatching {
                    val widgetUri = "orpheuswidget://song/$songId"
                    val widgetIntent = Intent(Intent.ACTION_VIEW, widgetUri.toUri())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(widgetIntent)
                    Logging.log(TAG, "Launched NetEase Cloud Music (widget scheme), songId=$songId")
                }.onFailure {
                    Log.w(TAG, "NetEase Cloud Music not available, songId=$songId", e)
                }
            }
        }
    }

    /**
     * 从文本中提取网易云歌曲 ID。支持两种 AI 可能输出的格式：
     * - orpheus://song/{id}
     * - music.163.com/song?id={id} 或 music.163.com/?songid={id}
     */
    private fun extractNeteaseSongId(text: String): String? {
        // orpheus://song/{id}
        Regex("orpheus://song/(\\d+)").find(text)?.let {
            return it.groupValues[1]
        }
        // music.163.com/song?id={id}
        Regex("music\\.163\\.com/song\\?.*?(?:^|[^0-9])(\\d{4,})").find(text)?.let {
            return it.groupValues[1]
        }
        Regex("music\\.163\\.com/song\\?id=(\\d+)").find(text)?.let {
            return it.groupValues[1]
        }
        return null
    }
}