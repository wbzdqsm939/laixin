/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai
 
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.core.merge
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.rikkahub.service.RunRules
import me.rerere.rikkahub.data.ai.tools.imageStamp
import me.rerere.ai.ui.handleMessageChunk
import me.rerere.ai.ui.limitContext
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.MessageTransformer
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.onGenerationFinish
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.transformers.visualTransforms
import me.rerere.rikkahub.data.ai.tools.buildMemoryTools
import me.rerere.rikkahub.data.ai.tools.buildWriteFilesTool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.service.MemoryBankService
import me.rerere.rikkahub.data.service.ObPolicy
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemory
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.utils.applyPlaceholders
import java.util.Locale
import kotlin.time.Clock
 
private const val TAG = "GenerationHandler"
 
// 流式生成时往 UI 推送消息更新的最小间隔。
// AI 的 SSE 增量可能每秒到达几十次，如果每次都原样同步到 UI 的 StateFlow，
// 会导致 Compose 高频重组（Markdown 全量重解析、代码高亮重新分词、
// animateContentSize 的尺寸补间动画被不断打断重启），表现为打字机效果的"抖动/掉帧"。
// 这里把推送频率限制在这个间隔以内，肉眼完全感知不到延迟，但能大幅降低重组频率。
private const val STREAM_UI_THROTTLE_MS = 50L
 
@Serializable
sealed interface GenerationChunk {
    data class Messages(
        val messages: List<UIMessage>
    ) : GenerationChunk
}
 
class GenerationHandler(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val json: Json,
    private val memoryRepo: MemoryRepository,
    private val conversationRepo: ConversationRepository,
    private val aiLoggingManager: AILoggingManager,
    private val memoryBankService: MemoryBankService,
    private val mcpManager: me.rerere.rikkahub.data.ai.mcp.McpManager,
) {
    fun generateText(
        settings: Settings,
        model: Model,
        messages: List<UIMessage>,
        inputTransformers: List<InputMessageTransformer> = emptyList(),
        outputTransformers: List<OutputMessageTransformer> = emptyList(),
        assistant: Assistant,
        memories: List<AssistantMemory>? = null,
        tools: List<Tool> = emptyList(),
        maxSteps: Int = 256,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
        conversationSystemPrompt: String? = null,
        workspaceCwd: String? = null,
        pluginPromptInjections: List<String> = emptyList(),
        conversationId: String? = null,
        scheduledRun:Boolean = false,
        validTools:()->Boolean = { true },
        checkpoint: suspend (List<UIMessage>) -> Unit = {},
        contextProjection: ContextProjection? = null,
    ): Flow<GenerationChunk> = flow {
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val providerImpl = providerManager.getProviderByType(provider)
 
        var messages: List<UIMessage> = messages
        // Once per incoming text turn. Resuming an approval or tool exchange must not query again.
        val lastUser = messages.lastOrNull()?.takeIf { it.role == MessageRole.USER }
        val query = lastUser?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString("\n") { it.text }.orEmpty()
        val followUpClock = if (tools.any { it.name == "plan_follow_up" } && lastUser != null &&
            !assistant.appendCurrentTimeToUserMessage && assistant.toolRules["other"] != "off") {
            "[回访排期参考时间] ${java.time.LocalDateTime.now().format(me.rerere.rikkahub.data.service.LetterTiming.format)} ${java.time.ZoneId.systemDefault()}"
        } else ""
        val recall = if (!scheduledRun && validTools() && assistant.toolRules["other"] != "off") {
            val memoriesToSearch = ObPolicy.targets(settings.externalMemories, assistant.externalMemoryIds, assistant.mcpServers)
            ObPolicy.recall(memoriesToSearch, query) { memory, args ->
                val serverId = memory.mcpServerId ?: return@recall null
                mcpManager.callTool(assistant.id, serverId, "breath_search", args, automatic = memory)
                    .filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
            }
        } else ""
        val guard = FailureGuard()
        var finalOnly = false
        var stalled = false
        var reachedStepLimit = maxSteps > 0
        for (stepIndex in 0 until maxSteps) {
            currentCoroutineContext().ensureActive()
            val stage = "第 ${stepIndex + 1}/$maxSteps 步"
            processingStatus.value = if (stepIndex == 0) null else "$stage · 正在整理结果"
            Log.i(TAG, "streamText: start step #$stepIndex (${model.id})")
 
            val toolsInternal = buildList {
                Log.i(TAG, "generateInternal: preparing tools")
                if (assistant?.enableMemory == true) {
                    val memoryAssistantId = if (assistant.useGlobalMemory) {
                        MemoryRepository.GLOBAL_MEMORY_ID
                    } else {
                        assistant.id.toString()
                    }
                    buildMemoryTools(
                        json = json,
                        onCreation = { content ->
                            memoryRepo.addMemory(memoryAssistantId, content)
                        },
                        onUpdate = { id, content ->
                            memoryRepo.updateContent(id, content)
                        },
                        onDelete = { id ->
                            memoryRepo.deleteMemory(id)
                        }
                    ).let(this::addAll)
                }
                // 文件写入工具 - AI可直接将文件内容写入设备或打包ZIP
                add(buildWriteFilesTool(conversationId))
                addAll(tools)
            }.mapNotNull { t ->
                val group=RunRules.group(t.name)
                val key=if(scheduledRun) "task_$group" else group
                val mode=assistant.toolRules[key] ?: if(scheduledRun) "ask" else "auto"
                when(RunRules.policy(mode,scheduledRun,settings.forceConfirmToolCalls)) {
                    "off" -> null
                    "ask" -> t.copy(needsApproval=true)
                    else -> t
                }
            }
 
            // Check if we have tool calls ready to continue after user interaction.
            val pendingTools = messages.lastOrNull()?.getTools()?.filter {
                it.canResumeExecution
            } ?: emptyList()
 
            val toolsToProcess: List<UIMessagePart.Tool>
 
            // Skip generation if we have approved/denied tool calls to handle
            if (pendingTools.isEmpty()) {
                val previous = messages.lastOrNull()
                val continuation = ToolContinuation.forMessage(previous)
                val outcome = generateInternal(
                    continuation = continuation,
                    finalOnly = finalOnly,
                    assistant = assistant,
                    settings = settings,
                    messages = messages,
                    pluginPromptInjections = pluginPromptInjections,
                    onUpdateMessages = {
                        messages = it.transforms(
                            transformers = outputTransformers,
                            context = context,
                            model = model,
                            assistant = assistant,
                            settings = settings
                        )
                        emit(
                            GenerationChunk.Messages(
                                messages.visualTransforms(
                                    transformers = outputTransformers,
                                    context = context,
                                    model = model,
                                    assistant = assistant,
                                    settings = settings
                                )
                            )
                        )
                    },
                    transformers = inputTransformers,
                    model = model,
                    providerImpl = providerImpl,
                    provider = provider,
                    tools = if (finalOnly) emptyList() else toolsInternal,
                    memories = memories ?: emptyList(),
                    stream = assistant.streamOutput,
                    processingStatus = processingStatus,
                    conversationSystemPrompt = conversationSystemPrompt,
                    workspaceCwd = workspaceCwd,
                    contextProjection = contextProjection,
                    recall = if ((followUpClock.isNotBlank() || recall.isNotBlank()) && validTools()) {
                        listOf(followUpClock, recall).filter { it.isNotBlank() }.joinToString("\n")
                    } else "",
                    sourceId = lastUser?.id,
                )
                if (outcome == StepOutcome.REPLAY) {
                    reachedStepLimit = false
                    break
                }
                if (outcome == StepOutcome.NEED_FINAL) {
                    check(!finalOnly) { "模型反复请求相同工具，结果已保留，本轮已暂停" }
                    finalOnly = true
                    continue
                }
                check(messages.lastOrNull()?.role == MessageRole.ASSISTANT &&
                    (previous == null || previous.id != messages.last().id || previous.parts != messages.last().parts)) {
                    "模型没有返回新内容，任务未完成"
                }
                messages = messages.visualTransforms(
                    transformers = outputTransformers,
                    context = context,
                    model = model,
                    assistant = assistant,
                    settings = settings
                )
                messages = messages.onGenerationFinish(
                    transformers = outputTransformers,
                    context = context,
                    model = model,
                    assistant = assistant,
                    settings = settings
                )
                messages = messages.slice(0 until messages.lastIndex) + messages.last().copy(
                    finishedAt = Clock.System.now()
                        .toLocalDateTime(TimeZone.currentSystemDefault())
                )
                emit(GenerationChunk.Messages(messages))
 
                val tools = messages.last().getTools().filter { !it.isExecuted }
                if (tools.isEmpty()) {
                    // no tool calls, break
                    reachedStepLimit = false
                    break
                }
 
                // Check for tools that need approval
                var hasPendingApproval = false
                val updatedTools = tools.map { tool ->
                    val toolDef = toolsInternal.find { it.name == tool.toolName }
                    val isWorkModeRequest = (scheduledRun && toolDef?.needsApproval==true) || toolDef?.needsApproval==true || settings.forceConfirmToolCalls || tool.toolName == me.rerere.rikkahub.data.ai.tools.WorkMode.REQUEST_TOOL_NAME ||
                        (tool.toolName=="generate_image" && (toolDef?.needsApproval==true || settings.forceConfirmToolCalls))
                    when {
                        // 工作模式申请：必须用户本人点「同意」，全局「自动批准所有工具」也跳不过去。
                        // 这是权限边界，不是普通工具调用，不能被懒人模式顺手放过。
                        isWorkModeRequest && tool.approvalState is ToolApprovalState.Auto -> {
                            hasPendingApproval = true
                            tool.copy(approvalState = ToolApprovalState.Pending,metadata=JsonObject(tool.metadata.orEmpty()+buildJsonObject {
                                if(scheduledRun) put("laixinRun",JsonPrimitive(messages.lastOrNull { it.role==MessageRole.USER }?.id.toString()))
                                if(tool.toolName=="generate_image") put("laixinImage",JsonPrimitive(settings.imageStamp(assistant)))
                            }))
                        }
                        isWorkModeRequest && tool.approvalState is ToolApprovalState.Pending -> {
                            hasPendingApproval = true
                            tool
                        }

                        // Auto-approve everything (lazy mode) -> skip approval
                        settings.autoApproveAllTools -> tool

                        // Tool needs approval (or global force confirm) and state is Auto -> set to Pending
                        (settings.forceConfirmToolCalls || toolDef?.needsApproval == true) && tool.approvalState is ToolApprovalState.Auto -> {
                            hasPendingApproval = true
                            tool.copy(approvalState = ToolApprovalState.Pending)
                        }
                        // State is Pending -> keep waiting
                        tool.approvalState is ToolApprovalState.Pending -> {
                            hasPendingApproval = true
                            tool
                        }

                        else -> tool
                    }
                }
 
                // If any tools were updated to Pending, update the message and break
                if (updatedTools != tools) {
                    val lastMessage = messages.last()
                    val updatedParts = lastMessage.parts.map { part ->
                        if (part is UIMessagePart.Tool) {
                            updatedTools.find { it.toolCallId == part.toolCallId } ?: part
                        } else {
                            part
                        }
                    }
                    messages = messages.dropLast(1) + lastMessage.copy(parts = updatedParts)
                    emit(GenerationChunk.Messages(messages))
                }
 
                // If there are pending approvals, break and wait for user
                if (hasPendingApproval) {
                    reachedStepLimit = false
                    Log.i(TAG, "generateText: waiting for tool approval")
                    break
                }
 
                toolsToProcess = updatedTools
            } else {
                // Resuming after user interaction - use the resumable tools directly.
                Log.i(TAG, "generateText: resuming with ${pendingTools.size} resumable tools")
                // 同一批次还可能有不要求确认的普通工具；所有授权完成后才执行这一批。
                toolsToProcess = messages.last().getTools().filter { !it.isExecuted && !it.isPending }
            }
 
            // Handle tools (execute approved tools, handle denied tools)
            check(toolsToProcess.map { it.toolCallId }.distinct().size == toolsToProcess.size) { "工具调用标识重复，已停止执行" }
            val executedTools = arrayListOf<UIMessagePart.Tool>()
            toolsToProcess.forEach { tool ->
                currentCoroutineContext().ensureActive()
                processingStatus.value = "$stage · ${tool.toolName.take(42)}"
                when (tool.approvalState) {
                    is ToolApprovalState.Denied -> {
                        // Tool was denied by user
                        val reason = (tool.approvalState as ToolApprovalState.Denied).reason
                        executedTools += tool.copy(
                            output = listOf(
                                UIMessagePart.Text(
                                    json.encodeToString(
                                        buildJsonObject {
                                            put(
                                                "error",
                                                JsonPrimitive("Tool execution denied by user. Reason: ${reason.ifBlank { "No reason provided" }}")
                                            )
                                        }
                                    )
                                )
                            )
                        )
                    }
 
                    is ToolApprovalState.Answered -> {
                        // Tool was answered by user (e.g., ask_user tool)
                        val answer = (tool.approvalState as ToolApprovalState.Answered).answer
                        executedTools += tool.copy(
                            output = listOf(
                                UIMessagePart.Text(answer)
                            )
                        )
                    }
 
                    is ToolApprovalState.Pending -> {
                        // Should not reach here, but just in case
                    }
 
                    else -> {
                        // Auto or Approved - execute the tool
                        runCatching {
                            val toolDef = toolsInternal.find { toolDef -> toolDef.name == tool.toolName }
                                ?: error("Tool ${tool.toolName} not found")
                            val args = runCatching {
                                json.parseToJsonElement(tool.input.ifBlank { "{}" })
                            }.getOrElse {
                                error("工具参数不是完整的 JSON，请重新构造参数")
                            }
                            check(args is JsonObject) { "工具参数必须为对象" }
                            check(validTools()) { "权限或任务已变化，请重新发起" }
                            if(toolDef.needsApproval || settings.forceConfirmToolCalls) {
                                check(tool.approvalState is ToolApprovalState.Approved) { "请先确认工具请求" }
                            }
                            Log.i(TAG, "generateText: executing tool ${toolDef.name}")
                            if(toolDef.name=="generate_image" && tool.approvalState is ToolApprovalState.Approved) {
                                check((tool.metadata?.get("laixinImage") as? JsonPrimitive)?.content==settings.imageStamp(assistant)) { "生图配置已改变，需要重新发起" }
                            }
                            currentCoroutineContext().ensureActive()
                            val result = toolDef.execute(args)
                            executedTools += tool.checked(result)
                        }.onFailure { error ->
                            currentCoroutineContext().ensureActive()
                            if (error !is Exception) throw error
                            val message = when (error) {
                                is CancellationException -> "工具超时或已中断，实际结果未知"
                                is IllegalArgumentException, is IllegalStateException -> error.message?.take(300) ?: "工具参数或状态异常"
                                is java.io.IOException -> "读写或网络请求失败，请核对路径、空间和连接"
                                else -> "工具调用异常，请检查参数及授权"
                            }
                            val safe = settings.workspaceEnvironmentSettings.environmentVariables
                                .filter { it.value.isNotEmpty() }.sortedByDescending { it.value.length }
                                .fold(message) { current, item -> current.replace(item.value, "[已隐藏]") }
                            executedTools += tool.checked(listOf(UIMessagePart.Text(buildJsonObject {
                                put("success", false); put("error", safe)
                            }.toString())))
                        }
                    }
                }
                val completed = executedTools.lastOrNull()?.takeIf { it.toolCallId == tool.toolCallId }
                if (completed != null) {
                    val failed = completed.receipt() == "failed"
                    if (failed) processingStatus.value = "$stage · 工具失败，已反馈原因"
                    if (guard.observe(tool.toolName, tool.input, failed)) stalled = true
                    val tail = messages.last()
                    messages = messages.dropLast(1) + tail.copy(parts = tail.parts.map { part ->
                        if (part is UIMessagePart.Tool && !part.isExecuted && part.toolCallId == tool.toolCallId) completed else part
                    })
                    checkpoint(messages)
                    if (toolsToProcess.size > 1) emit(GenerationChunk.Messages(messages))
                }
            }

            if (executedTools.isEmpty()) {
                // No results to add (all tools were pending)
                reachedStepLimit = false
                break
            }
 
            emit(
                GenerationChunk.Messages(
                    messages.transforms(
                        transformers = outputTransformers,
                        context = context,
                        model = model,
                        assistant = assistant,
                        settings = settings
                    )
                )
            )
            if (stalled) break
            if (!scheduledRun && messages.last().finishedAfterMemoryWrite(executedTools)) {
                reachedStepLimit = false
                break
            }
        }

        if (reachedStepLimit && messages.isNotEmpty()) {
            val lastMessage = messages.last()
            val notice = UIMessagePart.Text(
                if (stalled) "同一工具使用相同参数连续失败三次，本轮已暂停。请检查错误后再继续。"
                else "本轮已达到 $maxSteps 步上限，任务已暂停。请检查现有结果后再继续。",
                metadata = buildJsonObject { put(PAUSE_KEY, true) },
            )
            messages = messages.dropLast(1) + lastMessage.copy(parts = lastMessage.parts + notice)
            emit(GenerationChunk.Messages(messages))
        }
 
    }.throttleLatest(STREAM_UI_THROTTLE_MS)
        .flowOn(Dispatchers.IO)
 
    private suspend fun generateInternal(
        continuation: ToolContinuation?,
        finalOnly: Boolean,
        assistant: Assistant,
        settings: Settings,
        messages: List<UIMessage>,
        pluginPromptInjections: List<String> = emptyList(),
        onUpdateMessages: suspend (List<UIMessage>) -> Unit,
        transformers: List<MessageTransformer>,
        model: Model,
        providerImpl: Provider<ProviderSetting>,
        provider: ProviderSetting,
        tools: List<Tool>,
        memories: List<AssistantMemory>,
        stream: Boolean,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
        conversationSystemPrompt: String? = null,
        workspaceCwd: String? = null,
        contextProjection: ContextProjection? = null,
        recall: String,
        sourceId: kotlin.uuid.Uuid?,
    ): StepOutcome {
        val projectedInput = buildList {
            val system = buildString {
                val effectiveSystemPrompt =
                    if (assistant.allowConversationSystemPrompt && !conversationSystemPrompt.isNullOrBlank()) {
                        conversationSystemPrompt
                    } else {
                        assistant.systemPrompt
                    }
                if (effectiveSystemPrompt.isNotBlank()) {
                    append(effectiveSystemPrompt)
                }
 
                // 记忆
                if (assistant.enableMemory) {
                    appendLine()
                    append(buildMemoryPrompt(memories = memories))
                }
 
                if (tools.any { t -> t.name.startsWith("mcp_") &&
                        me.rerere.rikkahub.data.ai.tools.ToolNaming.toDisplayName(t.name) in ObPolicy.write }) {
                    appendLine()
                    appendLine("Ombre Brain 只记值得留下的真实经历。由你决定是否调用 hold 或 grow，使用你的第一人称，可写下当时的感受。不要自动转存对话、臆造事实或重复抄入本地记忆。")
                }

                if (assistant.enableRecentChatsReference) {
                    appendLine()
                    append(buildRecentChatsPrompt(assistant, conversationRepo))
                }
 
                // 代码文件命名和ZIP打包功能说明
                appendLine()
                append(buildCodeBlockPrompt())
 
                // 工具prompt
                tools.forEach { tool ->
                    appendLine()
                    append(tool.systemPrompt(model, messages))
                }
 
                // 插件提示词注入
                if (pluginPromptInjections.isNotEmpty()) {
                    pluginPromptInjections.forEach { injection ->
                        appendLine()
                        appendLine()
                        append(injection)
                    }
                }
 
                // 允许跳过回复
                if (assistant.allowSkipReply) {
                    appendLine()
                    appendLine()
                    appendLine("## Skip Reply")
                    appendLine("If you determine that no reply is needed (e.g., the user's message doesn't require a response, or you have nothing meaningful to add), you may reply with exactly `[SKIP]` (without any other text). This message will be hidden from the user. Use this sparingly and only when truly appropriate.")
                }

                // 分气泡: 告知模型它自己能控制消息如何被拆成多个气泡
                if (assistant.splitBubbleByLine) {
                    appendLine()
                    appendLine()
                    appendLine("## Message Bubbles")
                    appendLine("Your reply will be automatically split into separate chat bubbles at every line break (\\n) you write, similar to how a person sends several short texts in a row instead of one long message. You are fully in control of this: write a line break whenever you want the previous thought/sentence to appear as its own bubble, and keep things on the same line when they belong together. Do not insert blank lines purely for spacing — every line break becomes a new bubble, so use them intentionally. Exception: line breaks inside fenced code blocks (```) and Markdown tables are preserved as-is and will NOT create new bubbles, since those must stay intact as a single block.")
                }
 
            }
            val finalSystem = when {
                finalOnly -> system + "\n工具结果已返回，请根据已有结果直接完成回答，不再调用工具。"
                continuation?.alreadyAnswered == true -> system + "\n同一轮续写：此前展示过的回复无需复述。请根据工具结果仅补充新信息，不要重复执行成功的操作。"
                else -> system
            }
            if (finalSystem.isNotBlank()) add(UIMessage.system(prompt = finalSystem))
            android.util.Log.i("AutoCompressCache", "systemLen=${finalSystem.length} systemHash=${finalSystem.hashCode()} drop=${contextProjection?.dropCount} sumLen=${contextProjection?.summary?.length} sumHash=${contextProjection?.summary?.hashCode()}")
            val projectedMessages = if (contextProjection != null &&
                !contextProjection.summary.isNullOrBlank() &&
                contextProjection.dropCount in 1 until messages.size
            ) {
                listOf(UIMessage.user("[已压缩的前文摘要]\n" + contextProjection.summary)) +
                    messages.drop(contextProjection.dropCount)
            } else messages
            val limited = if (projectedMessages !== messages && assistant.contextMessageSize > 0) {
                projectedMessages.take(1) + projectedMessages.drop(1).limitContext(assistant.contextMessageSize)
            } else projectedMessages.limitContext(assistant.contextMessageSize)
            // 提醒只追加到最后一条用户消息里：放在系统提示词里会让整段前缀缓存作废。
            val reminderText = contextProjection?.reminder
            if (reminderText.isNullOrBlank()) {
                addAll(limited)
            } else {
                val lastUserIndex = limited.indexOfLast { it.role == MessageRole.USER }
                if (lastUserIndex < 0) {
                    addAll(limited)
                } else {
                    limited.forEachIndexed { index, message ->
                        if (index != lastUserIndex) {
                            add(message)
                        } else {
                            val parts = message.parts.toMutableList()
                            val tail = parts.lastOrNull()
                            if (tail is UIMessagePart.Text) {
                                parts[parts.lastIndex] = tail.copy(text = tail.text + "\n\n" + reminderText)
                            } else {
                                parts.add(UIMessagePart.Text(reminderText))
                            }
                            add(message.copy(parts = parts))
                        }
                    }
                }
            }
        }.transforms(
            transformers = transformers,
            context = context,
            model = model,
            assistant = assistant,
            settings = settings,
            processingStatus = processingStatus,
            workspaceCwd = workspaceCwd,
            // 只认真实用户消息：摘要那条是临时插进去的，不能当成用户消息打时间戳
            sourceUserMessageIds = messages
                .filter { it.role == MessageRole.USER }
                .map { it.id }
                .toSet(),
        )
 
        val internalMessages = if (recall.isBlank()) projectedInput else projectedInput.map { msg ->
            if (msg.id == sourceId && msg.role == MessageRole.USER) {
                msg.copy(parts = msg.parts + UIMessagePart.Text("\n\n$recall"))
            } else msg
        }
        // The provider still receives the complete history above. Its *new* output is
        // collected in a separate buffer, keeping completed tool calls immutable.
        val originalMessages = messages
        var messages = if (continuation == null) originalMessages else
            originalMessages.dropLast(1) + originalMessages.last().copy(parts = emptyList())
        suspend fun publish(complete: Boolean): StepOutcome {
            if (continuation == null) {
                onUpdateMessages(messages)
                return StepOutcome.NEW_CONTENT
            }
            if (finalOnly && messages.last().getTools().isNotEmpty()) {
                if (complete) error("模型仍在请求工具，已停止重复执行")
                return StepOutcome.NEW_CONTENT
            }
            val result = continuation.merge(messages.last(), complete)
            result.message?.let { onUpdateMessages(originalMessages.dropLast(1) + it) }
            return result.outcome
        }
        // 诊断保留逐条比对，排除自动外置召回正文和临时回访时间。
        // 结果通过请求头带回，日志页可直接看到第一处不同的下标。
        val reqDiff = if (contextProjection != null) {
            RequestDump.record(context = context, messages = projectedInput)
        } else {
            "d=off"
        }
        val params = TextGenerationParams(
            model = model,
            temperature = assistant.temperature,
            topP = assistant.topP,
            maxTokens = assistant.maxTokens,
            tools = tools,
            reasoningLevel = assistant.reasoningLevel,
            customHeaders = buildList {
                addAll(assistant.customHeaders)
                addAll(model.customHeaders)
                // 诊断用：把压缩切点与摘要指纹放进请求头，日志页能直接看到，
                // 用来判断两次请求的前缀是否真的相同。请求头不参与缓存前缀。
                if (contextProjection != null) {
                    val sum = contextProjection.summary.orEmpty()
                    add(
                        me.rerere.ai.provider.CustomHeader(
                            name = "X-AutoCompress",
                            value = "cut=${contextProjection.dropCount},sumLen=${sum.length}," +
                                "sumHash=${sum.hashCode()},remind=${!contextProjection.reminder.isNullOrBlank()}," +
                                "sysHash=${internalMessages.firstOrNull { it.role == MessageRole.SYSTEM }?.toText()?.hashCode()}," +
                                "req=$reqDiff"
                        )
                    )
                }
            },
            customBody = buildList {
                addAll(assistant.customBodies)
                addAll(model.customBodies)
            }
        )
        if (stream) {
            aiLoggingManager.addLog(
                AILogging.Generation(
                    params = params,
                    messages = originalMessages,
                    providerSetting = provider,
                    stream = true
                )
            )
            providerImpl.streamText(
                providerSetting = provider,
                messages = internalMessages,
                params = params
            ).collect {
                messages = messages.handleMessageChunk(chunk = it, model = model)
                it.usage?.let { usage ->
                    messages = messages.mapIndexed { index, message ->
                        if (index == messages.lastIndex) {
                            message.copy(usage = message.usage.merge(usage))
                        } else {
                            message
                        }
                    }
                }
                if (continuation == null || messages.last().getTools().isEmpty()) publish(false)
            }
            if (continuation != null) return publish(true)
        } else {
            aiLoggingManager.addLog(
                AILogging.Generation(
                    params = params,
                    messages = originalMessages,
                    providerSetting = provider,
                    stream = false
                )
            )
            val chunk = providerImpl.generateText(
                providerSetting = provider,
                messages = internalMessages,
                params = params,
            )
            messages = messages.handleMessageChunk(chunk = chunk, model = model)
            chunk.usage?.let { usage ->
                messages = messages.mapIndexed { index, message ->
                    if (index == messages.lastIndex) {
                        message.copy(
                            usage = message.usage.merge(usage)
                        )
                    } else {
                        message
                    }
                }
            }
            return publish(true)
        }
        return StepOutcome.NEW_CONTENT
    }
 
    fun translateText(
        settings: Settings,
        sourceText: String,
        targetLanguage: Locale,
        onStreamUpdate: ((String) -> Unit)? = null
    ): Flow<String> = flow {
        val model = settings.providers.findModelById(settings.translateModeId)
            ?: error("Translation model not found")
        val provider = model.findProvider(settings.providers)
            ?: error("Translation provider not found")
 
        val providerHandler = providerManager.getProviderByType(provider)
 
        if (!ModelRegistry.QWEN_MT.match(model.modelId)) {
            // Use regular translation with prompt
            val prompt = settings.translatePrompt.applyPlaceholders(
                "source_text" to sourceText,
                "target_lang" to targetLanguage.toString(),
            )
 
            var messages = listOf(UIMessage.user(prompt))
            var translatedText = ""
 
            providerHandler.streamText(
                providerSetting = provider,
                messages = messages,
                params = TextGenerationParams(
                    model = model,
                    reasoningLevel = ReasoningLevel.fromBudgetTokens(settings.translateThinkingBudget),
                ),
            ).collect { chunk ->
                messages = messages.handleMessageChunk(chunk)
                translatedText = messages.lastOrNull()?.toText() ?: ""
 
                if (translatedText.isNotBlank()) {
                    onStreamUpdate?.invoke(translatedText)
                    emit(translatedText)
                }
            }
        } else {
            // Use Qwen MT model with special translation options
            val messages = listOf(UIMessage.user(sourceText))
            val chunk = providerHandler.generateText(
                providerSetting = provider,
                messages = messages,
                params = TextGenerationParams(
                    model = model,
                    temperature = 0.3f,
                    topP = 0.95f,
                    customBody = listOf(
                        CustomBody(
                            key = "translation_options",
                            value = buildJsonObject {
                                put("source_lang", JsonPrimitive("auto"))
                                put(
                                    "target_lang",
                                    JsonPrimitive(targetLanguage.getDisplayLanguage(Locale.ENGLISH))
                                )
                            }
                        )
                    )
                ),
            )
            val translatedText = chunk.choices.firstOrNull()?.message?.toText() ?: ""
 
            if (translatedText.isNotBlank()) {
                onStreamUpdate?.invoke(translatedText)
                emit(translatedText)
            }
        }
    }.flowOn(Dispatchers.IO)
}
 
/**
 * 把原始 Flow 的高频发射节流成"每 periodMillis 毫秒最多发一次最新值"。
 *
 * 实现方式：对上游调用 conflate()（只保留未被消费的最新一个值，中间值会被丢弃），
 * 然后在 collect 里每处理完一个值就 delay(periodMillis)。这样在上游快速连续发射时，
 * delay 期间产生的多个值会被 conflate 自动合并成"最新一个"，delay 结束后立刻拿到它；
 * 但由于用的是"发一个、等一段时间、再要下一个"的顺序结构，上游结束前最后一次真正的发射
 * 一定会被完整地 collect 到并 emit 出去，不会像 sample() 那样有丢失最终值的风险。
 *
 * 用于把 AI 流式输出的高频消息更新（可能每秒几十次）降频到 UI 友好的节奏，从源头
 * 消除打字机效果的抖动/掉帧，同时保证生成结束时 UI 一定能拿到完整的最终内容。
 */
private fun <T> Flow<T>.throttleLatest(periodMillis: Long): Flow<T> {
    val upstream = this
    return flow {
        upstream.conflate().collect { value ->
            emit(value)
            delay(periodMillis)
        }
    }
}
 
/**
 * 构建代码块提示 - 告知AI代码文件命名和ZIP打包功能
 */
private fun buildCodeBlockPrompt(): String = buildString {
    appendLine("## Code Block Rules (MUST FOLLOW)")
    appendLine()
    appendLine("1. **ALWAYS name code blocks with filenames**: You MUST use the actual filename as the code block language tag instead of just the language name. This is critical for proper file saving and syntax highlighting. Examples:")
    appendLine("   - ✅ Correct: ```MainActivity.kt instead of ```kotlin")
    appendLine("   - ✅ Correct: ```index.html instead of ```html")
    appendLine("   - ✅ Correct: ```styles.css instead of ```css")
    appendLine("   - ✅ Correct: ```package.json instead of ```json")
    appendLine("   - ✅ Correct: ```manifest.xml instead of ```xml")
    appendLine("   - ✅ Correct: ```main.py instead of ```python")
    appendLine("   - ✅ Correct: ```App.vue instead of ```vue")
    appendLine("   - ❌ Wrong: ```kotlin, ```python, ```javascript (these don't provide filenames)")
    appendLine("   - For code without a specific filename, use a descriptive name like ```example.ts, ```helper.py")
    appendLine()
    appendLine("2. **ZIP Download via `write_files` tool**: Users can download code files as a ZIP ONLY when you call this tool.")
    appendLine("   - **Full write** (first time / new files): `{\"zip_name\":\"project.zip\",\"files\":[{\"name\":\"MainActivity.kt\",\"content\":\"...\"}]}`")
    appendLine("   - **Incremental edit** (saves tokens! For modifying existing files): `{\"zip_name\":\"project-v2.zip\",\"base_files\":\"previous\",\"edits\":[{\"name\":\"MainActivity.kt\",\"search\":\"old code\",\"replace\":\"new code\"}]}`")
    appendLine("   - The `edits` mode applies search/replace to the files from your previous `write_files` call. Files not mentioned in `edits` keep their content unchanged.")
    appendLine("   - Always use actual filenames (e.g. `MainActivity.kt`) as code block language tags, not just language names (e.g. `kotlin`).")
}

/** 自动压缩：只改发给模型的请求内容，不改对话里的消息。 */
data class ContextProjection(
    val dropCount: Int = 0,
    val summary: String? = null,
    val reminder: String? = null,
)
