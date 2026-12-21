package me.rerere.rikkahub.data.artifact

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.rikkahub.data.ai.*

/** JVM 回归：只触碰临时目录，不使用网络、Android 环境或真实对话。 */
fun main() = runBlocking {
    val root = Files.createTempDirectory("work256-").toFile()
    var passed = 0
    fun expect(condition: Boolean, label: String) {
        check(condition) { label }
        println("${++passed} 通过 · $label")
    }
    try {
        val html = "<title>夜空</title>\n<button onclick='this.textContent=1'>点我</button>"
        val (plain, pages) = extractWebWorks("甲\n```index.html\n$html\n```\n乙\n~~~svg\n<svg/>\n~~~\n丙")
        expect(pages == listOf(html, "<svg/>") && plain.contains("丙") && !plain.contains("button"), "代码与正文分离、多作品顺序")
        expect(extractWebWorks("```demo.HTM\r\n作品\r\n```").second.single() == "作品", "扩展名、大小写与换行")
        expect(extractWebWorks("```html\n<script>").second.isEmpty(), "未闭合代码不运行")
        expect(extractWebWorks("````md\n```html\n网页\n```\n````").second.isEmpty(), "不运行示例内嵌代码")
        expect(webTitle(html) == "夜空" && previewDocument(html).endsWith(html) && previewDocument(html).contains("connect-src 'none'"), "标题与预览专用限制")
        val base = root.resolve("works")
        var repo = WorkArtifactRepository(base)
        val origin = WorkOrigin("聊天一", "消息组", "消息", "助手", "圣诞")
        val first = repo.create("  夜   空  ", html, origin)
        val id = first.id
        expect(first.title == "夜 空" && repo.read(id, 1) == html, "首次保存与无损回读")
        expect(repo.append(id, 1, html, origin, "重复").current.number == 1, "相同内容不重复建版")
        val attempts = listOf("蓝", "粉").map { color -> async { runCatching { repo.append(id, 1, html + color, origin, color) } } }.awaitAll()
        expect(attempts.count { it.isSuccess } == 1, "并发保存仅一份通过版本校验")
        val second = repo.read(id, 2)
        expect(repo.restore(id, 2, 1).current.number == 3 && repo.read(id, 3) == html && repo.read(id, 2) == second, "恢复保留历史")
        repo.star(id); repo.rename(id, "新名称")
        base.resolve("bad.json").writeText("{")
        repo = WorkArtifactRepository(base); repo.open()
        val saved = repo.artifacts.value.single()
        expect(saved.favorite && saved.matches("圣诞", true) && saved.matches("新名称", false) && saved.current.origin == origin, "重启、来源、搜索、收藏与改名")
        expect(repo.unreadable.value == 1 && base.resolve("bad.json").readText() == "{", "损坏清单不覆盖")
        val latest = base.resolve("$id.v3.html")
        latest.writeText("x".repeat(latest.length().toInt()))
        expect(runCatching { repo.read(id, 3) }.isFailure && repo.read(id, 1) == html, "同大小损坏版本校验与旧版可读性")
        expect(runCatching { repo.create("太大", "界".repeat(710000), origin) }.isFailure, "按字节限制网页大小")
        expect(runCatching { repo.delete(id, 1) }.isFailure, "拒绝过期删除")
        repo.delete(id, 3)
        expect(repo.artifacts.value.isEmpty() && !latest.exists(), "删除清理版本文件")
        val draft = WorkDraft("目标", id, 1, html, "换成蓝色", "报错", byteArrayOf(1, 2), "助手", "模型")
        val ticket = WorkDrafts.put(draft)
        expect(WorkDrafts.activate(ticket, "错误") == null && WorkDrafts.activate(ticket, "目标") === draft && WorkDrafts.activate(ticket, "目标") == null, "草稿只在正确会话消费一次")
        expect(draft.prompt().contains("截图") && draft.prompt().contains("报错") && draft.prompt().endsWith("换成蓝色"), "草稿带上诊断与修改要求")
        val dir = root.resolve("project").apply { mkdirs() }
        val history = ProjectHistory(dir, root.resolve("backups"))
        val path = "/workspace/src/index.html"
        val new = checkNotNull(history.write(path, html, false, null))
        expect(history.readVerified(path, new.after) == html && new.before == null, "新建与回读凭据")
        expect(runCatching { history.write(path, "重复", false, null) }.isFailure, "禁止意外覆盖")
        expect(runCatching { history.write(path, "过期", true, "旧") }.isFailure, "编辑时校验原文")
        val edit = checkNotNull(history.write(path, second, true, html))
        expect(history.list().first() == edit && history.write(path, second, true, null) == null, "历史顺序与无变化写入")
        expect(runCatching { history.undo(new.id) }.isFailure, "不越过同文件的新记录")
        val file = dir.resolve("src/index.html")
        file.writeText("人工改动")
        expect(runCatching { history.undo(edit.id) }.isFailure && file.readText() == "人工改动", "保护后续人工改动")
        file.writeText(second); history.undo(edit.id)
        expect(file.readText() == html, "撤销修改")
        history.undo(new.id)
        expect(!file.exists() && history.list().isEmpty(), "撤销新建")
        expect(runCatching { history.write("/workspace/../outside", "x", true, null) }.isFailure, "拒绝越界路径")
        Files.createSymbolicLink(dir.resolve("link").toPath(), root.toPath())
        expect(runCatching { history.write("/workspace/link/x", "x", true, null) }.isFailure, "拒绝符号链接")
        repeat(52) { history.write(path, "$it", true, null) }
        expect(history.list().size == 50, "历史数量上限")
        history.clear()
        expect(file.readText() == "51" && history.list().isEmpty(), "清空备份不删项目")
        fun tool(name: String) = UIMessagePart.Tool("1", name, "{}")
        fun text(value: String) = listOf(UIMessagePart.Text(value))
        val shell = tool("workspace_shell")
        expect(shell.checked(text("""{"exitCode":1}""")).receipt() == "failed" && shell.checked(text("""{"exitCode":0,"timedOut":true}""")).receipt() == "failed", "非零退出与超时")
        expect(shell.checked(text("""{"exitCode":0}""")).receipt() == "command", "命令正常退出不等于生成文件")
        expect(shell.checked(emptyList()).receipt() == "failed", "空结果不计成功")
        val doc = UIMessagePart.Document(file.toURI().toString(), "a.pdf")
        expect(tool("create_pdf").checked(listOf(doc)).receipt() == "attachment", "实际附件可读取")
        file.delete()
        expect(tool("create_pdf").checked(listOf(doc)).receipt() == "failed", "丢失的附件不计成功")
        val zip = """{"success":true,"files_content":{"index.html":"页面"},"total_files":1}"""
        expect(tool("write_files").checked(text(zip)).receipt() == "archive" && tool("write_files").checked(text(zip.replace("index.html", "../x"))).receipt() == "failed", "归档内容与条目路径")
        expect(tool("write_files").checked(text(zip.replace(":1}", ":2}"))).receipt() == "failed", "归档数量异常")
        expect(shell.copy(approvalState = ToolApprovalState.Pending).receipt() == "pending" && shell.copy(approvalState = ToolApprovalState.Denied()).receipt() == "denied", "待确认和已拒绝独立显示")
        val guard = FailureGuard()
        expect(!guard.observe("x", "a", true) && !guard.observe("x", "a", true) && guard.observe("x", "a", true) && !guard.observe("x", "b", true), "相同工具相同参数三次失败才暂停")
        expect(!guard.observe("x", "b", false) && !guard.observe("x", "b", true), "成功后失败计数归零")
        println("总计 $passed 项通过")
    } finally { root.deleteRecursively() }
}
