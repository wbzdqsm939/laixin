/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.WorkspaceEnvironmentSettings
import me.rerere.rikkahub.data.model.WorkspaceEnvironmentVariable
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.WorkspaceCommandResult
import me.rerere.workspace.WorkspaceShellStatus
import java.net.HttpURLConnection
import java.net.URL

private val ENVIRONMENT_PROBE_SCRIPT = listOf(
    "for dep in python node git ssh network archive; do",
    "  case \"\$dep\" in",
    "    python) probe='python3 --version >/dev/null 2>&1 && python3 -m pip --version >/dev/null 2>&1 && python3 -m venv --help >/dev/null 2>&1' ;;",
    "    node) probe='node --version >/dev/null 2>&1 && npm --version >/dev/null 2>&1' ;;",
    "    git) probe='git --version >/dev/null 2>&1' ;;",
    "    ssh) probe='ssh -V >/dev/null 2>&1 && command -v scp >/dev/null 2>&1 && command -v ssh-keygen >/dev/null 2>&1' ;;",
    "    network) probe='curl --version >/dev/null 2>&1 && wget --version >/dev/null 2>&1' ;;",
    "    archive) probe='zip -v >/dev/null 2>&1 && unzip -v >/dev/null 2>&1' ;;",
    "  esac",
    "  if sh -c \"\$probe\"; then printf '__laixin_dep_%s=1\\n' \"\$dep\"; else printf '__laixin_dep_%s=0\\n' \"\$dep\"; fi",
    "done",
).joinToString("\n")

data class EnvironmentDependencyStatus(
    val id: String,
    val title: String,
    val detail: String,
)

data class WorkspaceEnvironmentState(
    val workspaceId: String? = null,
    val workspaceName: String? = null,
    val shellStatus: WorkspaceShellStatus = WorkspaceShellStatus.DISABLED,
    val checking: Boolean = false,
    val installingId: String? = null,
    val detectingMirrors: Boolean = false,
    val progress: String = "",
    val error: String? = null,
    val dependencyStatuses: Map<String, Boolean?> = emptyMap(),
)

class WorkspaceEnvironmentVM(
    private val workspaceRepository: WorkspaceRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {
    private val _state = MutableStateFlow(WorkspaceEnvironmentState())
    val state = _state.asStateFlow()

    private var activeJob: Job? = null
    private var operationId = 0L

    val dependencies = listOf(
        EnvironmentDependencyStatus("python", "Python", "Python 3 · pip · venv"),
        EnvironmentDependencyStatus("node", "Node.js", "Node.js · npm"),
        EnvironmentDependencyStatus("git", "Git", "Version control tools"),
        EnvironmentDependencyStatus("ssh", "SSH", "ssh · scp · ssh-keygen"),
        EnvironmentDependencyStatus("network", "Network utilities", "curl · wget"),
        EnvironmentDependencyStatus("archive", "Archive tools", "zip · unzip"),
    )

    fun refreshWorkspace(id: String?) {
        if (_state.value.workspaceId != id) {
            selectWorkspace(id)
            return
        }
        refreshWorkspaceStatus(id)
    }

    private fun refreshWorkspaceStatus(id: String?) {
        viewModelScope.launch {
            val resolved = id?.let { workspaceRepository.getById(it) }
            if (_state.value.workspaceId != resolved?.id) return@launch
            val status = runCatching {
                WorkspaceShellStatus.valueOf(resolved?.shellStatus ?: WorkspaceShellStatus.DISABLED.name)
            }.getOrDefault(WorkspaceShellStatus.DISABLED)
            val wasReady = _state.value.shellStatus == WorkspaceShellStatus.READY
            _state.value = _state.value.copy(
                workspaceName = resolved?.name,
                shellStatus = status,
                dependencyStatuses = if (status == WorkspaceShellStatus.READY && wasReady) _state.value.dependencyStatuses else emptyMap(),
            )
            if (status == WorkspaceShellStatus.READY && (!wasReady || _state.value.dependencyStatuses.isEmpty())) refreshDependencies()
        }
    }

    fun selectWorkspace(id: String?) {
        if (_state.value.workspaceId == id) return
        operationId++
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            val resolved = id?.let { workspaceRepository.getById(it) }
            val status = runCatching {
                WorkspaceShellStatus.valueOf(resolved?.shellStatus ?: WorkspaceShellStatus.DISABLED.name)
            }.getOrDefault(WorkspaceShellStatus.DISABLED)
            _state.value = WorkspaceEnvironmentState(
                workspaceId = resolved?.id,
                workspaceName = resolved?.name,
                shellStatus = status,
            )
            settingsStore.update { settings ->
                settings.copy(
                    workspaceEnvironmentSettings = settings.workspaceEnvironmentSettings.copy(selectedWorkspaceId = resolved?.id),
                )
            }
            if (resolved != null && status == WorkspaceShellStatus.READY) refreshDependencies()
        }
    }

    fun refreshDependencies() {
        val workspaceId = _state.value.workspaceId ?: return
        if (_state.value.shellStatus != WorkspaceShellStatus.READY) return
        runOperation(workspaceId, checking = true) {
            val result = runCommand(workspaceId, ENVIRONMENT_PROBE_SCRIPT, timeoutMillis = 90_000L)
            val statuses = parseDependencyOutput(result.stdout)
            _state.value = _state.value.copy(
                checking = false,
                dependencyStatuses = statuses,
                error = if (statuses.size == dependencies.size && result.exitCode == 0) null
                else result.stderr.ifBlank { "Dependency check was incomplete (exit ${result.exitCode})." },
            )
        }
    }

    fun installDependency(id: String) {
        if (_state.value.installingId != null || _state.value.shellStatus != WorkspaceShellStatus.READY) return
        val workspaceId = _state.value.workspaceId ?: return
        if (id !in dependencies.map { it.id }) return
        runOperation(workspaceId, installingId = id) {
            _state.value = _state.value.copy(progress = "Preparing package manager…", error = null)
            val packageManager = detectPackageManager(workspaceId)
                ?: throw IllegalStateException("This Linux image does not provide apt or apk.")
            val categories = buildList {
                add(if (packageManager == "apk") "apk" else "apt")
                if (id == "python") add("pip")
                if (id == "node") add("npm")
            }
            val selected = detectFastMirrors(workspaceId, categories)
                ?: throw IllegalStateException("No package mirrors responded. Check the connection or choose different sources.")
            val apt = aptBase(selected.aptMirrorId)
            val apk = apkBase(selected.apkMirrorId)
            val pip = pipBase(selected.pipMirrorId)
            val npm = npmBase(selected.npmMirrorId)
            val aptPackages = when (id) {
                "python" -> "python3 python3-pip python3-venv"
                "node" -> "nodejs npm"
                "git" -> "git"
                "ssh" -> "openssh-client"
                "network" -> "curl wget"
                "archive" -> "zip unzip"
                else -> error("Unsupported dependency")
            }
            val apkPackages = when (id) {
                "python" -> "python3 py3-pip py3-virtualenv"
                "node" -> "nodejs npm"
                "git" -> "git"
                "ssh" -> "openssh-client"
                "network" -> "curl wget"
                "archive" -> "zip unzip"
                else -> error("Unsupported dependency")
            }
            val command = buildString {
                appendLine("set -e")
                if (packageManager == "apt") {
                    appendLine("export DEBIAN_FRONTEND=noninteractive")
                    if (selected.aptMirrorId != "official") {
                        appendLine("for f in /etc/apt/sources.list /etc/apt/sources.list.d/ubuntu.sources; do [ ! -f \"${'$'}f\" ] || sed -i 's|http://ports.ubuntu.com/ubuntu-ports|$apt|g; s|https://ports.ubuntu.com/ubuntu-ports|$apt|g' \"${'$'}f\"; done")
                    }
                    appendLine("dpkg --configure -a")
                    appendLine("apt-get -o DPkg::Lock::Timeout=60 -o Acquire::Retries=2 -o APT::Update::Error-Mode=any update")
                    appendLine("apt-get -o DPkg::Lock::Timeout=60 -f install -y")
                    appendLine("apt-get -o DPkg::Lock::Timeout=60 -o Acquire::Retries=2 install -y --no-install-recommends ca-certificates $aptPackages")
                } else {
                    if (selected.apkMirrorId != "official") {
                        appendLine("sed -i 's|https://dl-cdn.alpinelinux.org/alpine|$apk|g; s|http://dl-cdn.alpinelinux.org/alpine|$apk|g' /etc/apk/repositories")
                    }
                    appendLine("apk update")
                    appendLine("apk add --no-cache ca-certificates $apkPackages")
                    if (id == "python" && selected.pipMirrorId != "official") {
                        appendLine("mkdir -p /etc/pip && printf '[global]\\nindex-url = $pip\\n' > /etc/pip.conf")
                    }
                }
            }
            val npmConfig = if (id == "node" && selected.npmMirrorId != "official") "npm config set registry $npm" else null
            _state.value = _state.value.copy(progress = "Installing $id…")
            val result = runCommand(workspaceId, command, timeoutMillis = 30 * 60_000L)
            require(result.exitCode == 0 && !result.timedOut) {
                "Package installation failed (exit ${result.exitCode}).\n${result.stderr.takeLast(3000)}"
            }
            _state.value = _state.value.copy(progress = "Verifying installation…")
            val verification = runCommand(workspaceId, probeFor(id), timeoutMillis = 90_000L)
            require(verification.exitCode == 0 && !verification.timedOut) {
                "Installed packages did not pass verification.\n${verification.stderr.takeLast(2000)}"
            }
            npmConfig?.let { runCommand(workspaceId, it, timeoutMillis = 30_000L) }
            if (id == "python" && selected.pipMirrorId != "official") {
                val pipConfig = if (packageManager == "apt") "/etc/pip/pip.conf" else "/etc/pip.conf"
                val pipCommand = "mkdir -p ${pipConfig.substringBeforeLast('/')} && printf '[global]\\nindex-url = $pip\\n' > $pipConfig"
                val pipResult = runCommand(workspaceId, pipCommand, timeoutMillis = 10_000L)
                require(pipResult.exitCode == 0) { "Failed to configure pip mirror: ${pipResult.stderr.takeLast(1000)}" }
            }
            val statuses = parseDependencyOutput(runCommand(workspaceId, ENVIRONMENT_PROBE_SCRIPT, 90_000L).stdout)
            _state.value = _state.value.copy(dependencyStatuses = statuses)
        }
    }

    private fun runOperation(
        workspaceId: String,
        checking: Boolean = false,
        installingId: String? = null,
        block: suspend () -> Unit,
    ) {
        operationId++
        val currentOperation = operationId
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _state.value = _state.value.copy(
                checking = checking,
                installingId = installingId,
                detectingMirrors = false,
                progress = "",
                error = null,
            )
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (operationId == currentOperation) _state.value = _state.value.copy(error = error.message ?: "Operation failed.")
            } finally {
                if (operationId == currentOperation) {
                    _state.value = _state.value.copy(checking = false, installingId = null, detectingMirrors = false, progress = "")
                }
            }
        }
    }

    fun cancel() {
        operationId++
        activeJob?.cancel()
        activeJob = null
        _state.value = _state.value.copy(
            installingId = null,
            checking = false,
            detectingMirrors = false,
            progress = "",
            error = "Operation cancelled.",
        )
    }

    fun setMirror(category: String, id: String) {
        viewModelScope.launch {
            settingsStore.update { settings ->
                val current = settings.workspaceEnvironmentSettings
                val next = when (category) {
                    "apt" -> current.copy(aptMirrorId = id)
                    "apk" -> current.copy(apkMirrorId = id)
                    "pip" -> current.copy(pipMirrorId = id)
                    "npm" -> current.copy(npmMirrorId = id)
                    else -> current
                }
                settings.copy(workspaceEnvironmentSettings = next)
            }
        }
    }

    fun saveVariable(variable: WorkspaceEnvironmentVariable, oldName: String? = null) {
        val clean = variable.copy(name = variable.name.trim(), note = variable.note.trim())
        require(clean.name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) { "Variable name must match [A-Za-z_][A-Za-z0-9_]*" }
        require(clean.value.none { it.code == 0 || it == '\n' || it == '\r' }) { "Variable value cannot contain newlines or NUL" }
        viewModelScope.launch {
            settingsStore.update { settings ->
                val values = settings.workspaceEnvironmentSettings.environmentVariables
                    .filterNot { it.name == oldName || it.name == clean.name } + clean
                settings.copy(
                    workspaceEnvironmentSettings = settings.workspaceEnvironmentSettings.copy(
                        environmentVariables = values.sortedBy { it.name },
                    ),
                )
            }
        }
    }

    fun environmentForTerminal(): Map<String, String> =
        settingsStore.settingsFlow.value.workspaceEnvironmentSettings.environmentVariables.associate { it.name to it.value }

    fun deleteVariable(name: String) {
        viewModelScope.launch {
            settingsStore.update { settings ->
                settings.copy(
                    workspaceEnvironmentSettings = settings.workspaceEnvironmentSettings.copy(
                        environmentVariables = settings.workspaceEnvironmentSettings.environmentVariables.filterNot { it.name == name },
                    ),
                )
            }
        }
    }

    fun setRedactEnvironmentValues(value: Boolean) {
        viewModelScope.launch {
            settingsStore.update { settings ->
                settings.copy(workspaceEnvironmentSettings = settings.workspaceEnvironmentSettings.copy(redactEnvironmentValues = value))
            }
        }
    }

    private suspend fun detectPackageManager(workspaceId: String): String? {
        val result = runCatching {
            runCommand(workspaceId, "if command -v apt-get >/dev/null 2>&1; then printf apt; elif command -v apk >/dev/null 2>&1; then printf apk; fi", 10_000L)
        }.getOrNull() ?: return null
        return result.stdout.trim().takeIf { it == "apt" || it == "apk" }
    }

    private suspend fun detectFastMirrors(workspaceId: String, categories: List<String>): WorkspaceEnvironmentSettings? {
        _state.value = _state.value.copy(detectingMirrors = true, progress = "Testing package mirrors…")
        val previous = settingsStore.settingsFlow.value.workspaceEnvironmentSettings
        val selectedByCategory = linkedMapOf<String, String>()
        val timings = linkedMapOf<String, Long>()
        for (category in categories.distinct()) {
            val candidates = mirrorCandidates(category)
            var fastest: Pair<Pair<String, String>, Long>? = null
            for (candidate in candidates) {
                currentCoroutineContext().ensureActive()
                val elapsed = withContext(Dispatchers.IO) { probeMirror(candidate.second) } ?: continue
                if (fastest == null || elapsed < fastest.second) fastest = candidate to elapsed
            }
            val fastestMirror = fastest ?: run {
                _state.value = _state.value.copy(detectingMirrors = false)
                return null
            }
            selectedByCategory[category] = fastestMirror.first.first
            timings[category] = fastestMirror.second
            _state.value = _state.value.copy(
                progress = timings.entries.joinToString(" · ") { "${it.key}: ${selectedByCategory[it.key]} ${it.value} ms" },
            )
        }
        val next = previous.copy(
            aptMirrorId = selectedByCategory["apt"] ?: previous.aptMirrorId,
            apkMirrorId = selectedByCategory["apk"] ?: previous.apkMirrorId,
            pipMirrorId = selectedByCategory["pip"] ?: previous.pipMirrorId,
            npmMirrorId = selectedByCategory["npm"] ?: previous.npmMirrorId,
        )
        settingsStore.update { it.copy(workspaceEnvironmentSettings = next) }
        _state.value = _state.value.copy(detectingMirrors = false)
        return next
    }

    private fun probeMirror(url: String): Long? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 4_000
        connection.readTimeout = 4_000
        connection.instanceFollowRedirects = true
        val startedAt = System.nanoTime()
        try {
            val status = connection.responseCode
            require(status in 200..399) { "Mirror returned HTTP $status" }
            connection.inputStream.use { stream ->
                val buffer = ByteArray(1024)
                stream.read(buffer)
            }
            (System.nanoTime() - startedAt) / 1_000_000L
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private suspend fun mirrorCandidates(category: String): List<Pair<String, String>> = when (category) {
        "apt" -> listOf(
            "official" to "http://ports.ubuntu.com/ubuntu-ports/dists/noble/Release",
            "tuna" to "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/dists/noble/Release",
            "ustc" to "https://mirrors.ustc.edu.cn/ubuntu-ports/dists/noble/Release",
            "aliyun" to "https://mirrors.aliyun.com/ubuntu-ports/dists/noble/Release",
            "huawei" to "https://repo.huaweicloud.com/ubuntu-ports/dists/noble/Release",
            "tencent" to "https://mirrors.cloud.tencent.com/ubuntu-ports/dists/noble/Release",
        )
        "apk" -> {
            val id = _state.value.workspaceId ?: return emptyList()
            val version = runCatching {
                runCommand(id, "grep '^VERSION_ID=' /etc/os-release | head -n1 | cut -d= -f2 | tr -d '\"'", 10_000L)
                    .stdout.trim().substringBefore('.')
            }.getOrNull()?.takeIf { it.matches(Regex("[0-9]+")) } ?: "3.20"
            val alpineRelease = "v$version"
            listOf(
                "official" to "https://dl-cdn.alpinelinux.org/alpine/$alpineRelease/main/aarch64/APKINDEX.tar.gz",
                "tuna" to "https://mirrors.tuna.tsinghua.edu.cn/alpine/$alpineRelease/main/aarch64/APKINDEX.tar.gz",
                "ustc" to "https://mirrors.ustc.edu.cn/alpine/$alpineRelease/main/aarch64/APKINDEX.tar.gz",
                "aliyun" to "https://mirrors.aliyun.com/alpine/$alpineRelease/main/aarch64/APKINDEX.tar.gz",
                "huawei" to "https://repo.huaweicloud.com/alpine/$alpineRelease/main/aarch64/APKINDEX.tar.gz",
                "tencent" to "https://mirrors.cloud.tencent.com/alpine/$alpineRelease/main/aarch64/APKINDEX.tar.gz",
            )
        }
        "pip" -> listOf(
            "official" to "https://pypi.org/simple/pip/",
            "tuna" to "https://pypi.tuna.tsinghua.edu.cn/simple/pip/",
            "ustc" to "https://pypi.mirrors.ustc.edu.cn/simple/pip/",
            "aliyun" to "https://mirrors.aliyun.com/pypi/simple/pip/",
            "tencent" to "https://mirrors.cloud.tencent.com/pypi/simple/pip/",
        )
        "npm" -> listOf(
            "official" to "https://registry.npmjs.org/-/ping",
            "npmmirror" to "https://registry.npmmirror.com/-/ping",
        )
        else -> emptyList()
    }

    private suspend fun runCommand(id: String, command: String, timeoutMillis: Long): WorkspaceCommandResult =
        withContext(Dispatchers.IO) {
            workspaceRepository.executeCommand(id, command, timeoutMillis = timeoutMillis)
        }

    private fun parseDependencyOutput(output: String): Map<String, Boolean?> = output.lineSequence()
        .mapNotNull { line ->
            val marker = line.trim().takeIf { it.startsWith("__laixin_dep_") } ?: return@mapNotNull null
            val id = marker.removePrefix("__laixin_dep_").substringBefore('=')
            id to marker.substringAfter('=', "").trim().startsWith('1')
        }.toMap()

    private fun probeFor(id: String): String = when (id) {
        "python" -> "python3 --version >/dev/null && python3 -m pip --version >/dev/null && python3 -m venv --help >/dev/null"
        "node" -> "node --version >/dev/null && npm --version >/dev/null"
        "git" -> "git --version >/dev/null"
        "ssh" -> "ssh -V >/dev/null 2>&1 && command -v scp >/dev/null && command -v ssh-keygen >/dev/null"
        "network" -> "curl --version >/dev/null && wget --version >/dev/null"
        "archive" -> "zip -v >/dev/null 2>&1 && unzip -v >/dev/null"
        else -> "false"
    }

    private fun apkBase(id: String): String = when (id) {
        "tuna" -> "https://mirrors.tuna.tsinghua.edu.cn/alpine"
        "ustc" -> "https://mirrors.ustc.edu.cn/alpine"
        "aliyun" -> "https://mirrors.aliyun.com/alpine"
        "huawei" -> "https://repo.huaweicloud.com/alpine"
        "tencent" -> "https://mirrors.cloud.tencent.com/alpine"
        else -> "https://dl-cdn.alpinelinux.org/alpine"
    }

    private fun aptBase(id: String): String = when (id) {
        "tuna" -> "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports"
        "ustc" -> "https://mirrors.ustc.edu.cn/ubuntu-ports"
        "aliyun" -> "https://mirrors.aliyun.com/ubuntu-ports"
        "huawei" -> "https://repo.huaweicloud.com/ubuntu-ports"
        "tencent" -> "https://mirrors.cloud.tencent.com/ubuntu-ports"
        else -> "http://ports.ubuntu.com/ubuntu-ports"
    }

    private fun pipBase(id: String): String = when (id) {
        "tuna" -> "https://pypi.tuna.tsinghua.edu.cn/simple"
        "ustc" -> "https://pypi.mirrors.ustc.edu.cn/simple"
        "aliyun" -> "https://mirrors.aliyun.com/pypi/simple"
        "tencent" -> "https://mirrors.cloud.tencent.com/pypi/simple"
        else -> "https://pypi.org/simple"
    }

    private fun npmBase(id: String): String = if (id == "npmmirror") "https://registry.npmmirror.com" else "https://registry.npmjs.org"
}
