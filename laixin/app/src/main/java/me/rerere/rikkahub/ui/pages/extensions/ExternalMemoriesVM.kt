/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.ExternalMemory
import me.rerere.rikkahub.data.service.ObPolicy
import me.rerere.rikkahub.data.service.OmbreBrainService
import kotlin.uuid.Uuid

internal data class ObScreen(
    val target: ExternalMemory? = null,
    val connected: Boolean = false,
    val busy: Boolean = false,
    val notice: String = "",
    val all: List<OmbreBrainService.Bucket> = emptyList(),
    val network: OmbreBrainService.Network? = null,
    val results: List<OmbreBrainService.Bucket>? = null,
    val detail: OmbreBrainService.Bucket? = null,
)

class ExternalMemoriesVM(private val store: SettingsStore) : ViewModel() {
    val settings = store.settingsFlow
    internal val state = MutableStateFlow(ObScreen())
    private var job: Job? = null
    private var session: OmbreBrainService? = null
    private var version = 0L

    internal fun close() {
        version++
        job?.cancel()
        session?.clear()
        session = null
        state.value = ObScreen()
    }
    override fun onCleared() { close() }
    internal fun save(memory: ExternalMemory) = viewModelScope.launch {
        if (state.value.target?.id == memory.id) close()
        store.update { old ->
            val replaced = old.externalMemories.singleOrNull { it.id == memory.id }
            val newDestination = replaced != null && (replaced.endpoint != memory.endpoint || replaced.mcpServerId != memory.mcpServerId)
            old.copy(externalMemories = old.externalMemories.filterNot { it.id == memory.id } + memory,
                assistants = if (!newDestination) old.assistants else old.assistants.map {
                    it.copy(externalMemoryIds = it.externalMemoryIds - memory.id)
                })
        }
    }
    internal fun delete(memory: ExternalMemory) = viewModelScope.launch {
        close()
        store.update { old -> old.copy(
            externalMemories = old.externalMemories.filterNot { it.id == memory.id },
            assistants = old.assistants.map { it.copy(externalMemoryIds = it.externalMemoryIds - memory.id) },
        ) }
    }
    internal fun bind(assistantId: Uuid, memory: ExternalMemory, bind: Boolean) = viewModelScope.launch {
        store.update { old ->
            if (memory !in old.externalMemories) return@update old
            old.copy(assistants = old.assistants.map { a ->
                if (a.id != assistantId) a else a.copy(externalMemoryIds = if (bind) {
                    val same = old.externalMemories.filter { it.mcpServerId != null && it.mcpServerId == memory.mcpServerId }
                    a.externalMemoryIds.minus(same.map { it.id }.toSet()) + memory.id
                } else a.externalMemoryIds - memory.id)
            })
        }
    }
    internal fun login(m: ExternalMemory, password: String) {
        if (m !in settings.value.externalMemories || ObPolicy.root(m.endpoint) == null || password.isBlank()) return
        close()
        session = OmbreBrainService(m)
        state.value = ObScreen(target = m)
        request(m) { api, before ->
            api.login(password)
            load(api, before)
        }
    }
    private suspend fun load(api: OmbreBrainService, before: ObScreen): ObScreen {
        val buckets = api.buckets()
        val graph = try { api.network() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (e is OmbreBrainService.Failure && e.expired) throw e else null }
        return before.copy(connected = true, all = buckets, network = graph, results = null,
            notice = if (graph == null) "记忆桶已加载，关系图暂时不可用。可点击刷新重试。" else "")
    }
    internal fun refresh(m: ExternalMemory) = request(m, ::load)
    internal fun search(m: ExternalMemory, query: String) = request(m) { api, before ->
        before.copy(results = if (query.isBlank()) null else api.buckets(query.trim()))
    }
    internal fun open(m: ExternalMemory, id: String) = request(m) { api, before ->
        before.copy(detail = api.detail(id))
    }
    internal fun resetSelection() {
        if (!state.value.busy) state.value = state.value.copy(detail = null, results = null)
    }
    internal fun dismissDetail() { state.value = state.value.copy(detail = null) }

    private fun request(m: ExternalMemory, action: suspend (OmbreBrainService, ObScreen) -> ObScreen) {
        val api = session ?: return
        if (state.value.target != m || state.value.busy || m !in settings.value.externalMemories) return
        val epoch = ++version
        val old = state.value.copy(notice = "")
        state.value = old.copy(busy = true)
        job = viewModelScope.launch {
            val result = try { action(api, old) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val reason = when (e) {
                    is OmbreBrainService.Failure -> e.reason
                    is java.net.SocketTimeoutException -> "请求超时，请检查网络后重试"
                    is javax.net.ssl.SSLException -> "无法验证 HTTPS 连接，请检查证书"
                    is java.io.IOException -> "无法连接，请检查服务地址和网络"
                    else -> "无法读取返回数据，请检查 OB 版本"
                }
                if (!old.connected || (e as? OmbreBrainService.Failure)?.expired == true) {
                    api.clear()
                    ObScreen(target = m, notice = reason)
                } else old.copy(notice = reason)
            }
            ensureActive()
            if (epoch == version && m in settings.value.externalMemories) state.value = result.copy(busy = false)
        }
    }
}
