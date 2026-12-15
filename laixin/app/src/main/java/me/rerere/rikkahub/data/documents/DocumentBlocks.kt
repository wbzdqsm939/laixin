/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.documents

/**
 * 文档的中间表示。
 *
 * 四个写入器（docx / pptx / xlsx / pdf）都从这一层出发，模型只需要给一份 Markdown，
 * 不用为每种格式准备不同参数——这是把「模型要懂 OOXML」变成「模型会写 Markdown」的关键。
 */
sealed interface DocBlock {
    /** level 1..4，1 最大 */
    data class Heading(val level: Int, val text: String) : DocBlock

    data class Paragraph(val text: String) : DocBlock

    /** 无序列表，depth 0 起 */
    data class Bullet(val text: String, val depth: Int = 0) : DocBlock

    /** 有序列表，number 由解析器给出，不是原文里的字面数字 */
    data class Numbered(val number: Int, val text: String, val depth: Int = 0) : DocBlock

    /** 表格：rows[0] 当表头 */
    data class Table(val rows: List<List<String>>) : DocBlock

    data class Quote(val text: String) : DocBlock

    /** 代码块，保留换行 */
    data class Code(val text: String) : DocBlock

    /** 分隔线 */
    data object Divider : DocBlock
}

/** 带样式的行内片段。目前只区分加粗，够用且不会让四个写入器各写一套富文本引擎。 */
data class InlineRun(val text: String, val bold: Boolean = false)

object MarkdownLite {
    /**
     * 把一段 Markdown 拆成块。刻意做得很小：
     * 标题、列表、表格、引用、代码块、分隔线、段落，其余一切都当普通文本。
     *
     * 不追求完整 CommonMark——只要模型写的东西能落成正常文档就行。
     */
    fun parse(markdown: String): List<DocBlock> {
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<DocBlock>()

        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trimEnd()

            // 代码块 ``` ... ```
            if (line.trimStart().startsWith("```")) {
                val indent = line.takeWhile { it == ' ' }.length
                val body = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    body += lines[i].drop(indent.coerceAtMost(lines[i].length))
                    i++
                }
                if (i < lines.size) i++ // 吃掉收尾的 ```
                blocks += DocBlock.Code(body.joinToString("\n"))
                continue
            }

            // 表格：当前行含 |，下一行是 |---|---|
            if (looksLikeTableRow(line) && i + 1 < lines.size && isTableDivider(lines[i + 1])) {
                val rows = mutableListOf<List<String>>()
                rows += splitTableRow(line)
                i += 2
                while (i < lines.size && looksLikeTableRow(lines[i])) {
                    rows += splitTableRow(lines[i])
                    i++
                }
                blocks += DocBlock.Table(rows)
                continue
            }

            val trimmed = line.trim()

            when {
                trimmed.isEmpty() -> i++

                // 分隔线
                trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    blocks += DocBlock.Divider
                    i++
                }

                // 标题
                Regex("^(#{1,6})\\s+(.*)$").find(trimmed) != null -> {
                    val m = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)!!
                    blocks += DocBlock.Heading(
                        level = m.groupValues[1].length.coerceAtMost(4),
                        text = m.groupValues[2].trim(),
                    )
                    i++
                }

                // 引用
                trimmed.startsWith(">") -> {
                    val body = mutableListOf<String>()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        body += lines[i].trim().removePrefix(">").trim()
                        i++
                    }
                    blocks += DocBlock.Quote(body.filter { it.isNotEmpty() }.joinToString("\n"))
                }

                // 无序列表
                Regex("^(\\s*)[-*+]\\s+(.*)$").find(line) != null -> {
                    val m = Regex("^(\\s*)[-*+]\\s+(.*)$").find(line)!!
                    blocks += DocBlock.Bullet(
                        text = m.groupValues[2].trim(),
                        depth = m.groupValues[1].length / 2,
                    )
                    i++
                }

                // 有序列表
                Regex("^(\\s*)\\d+[.)]\\s+(.*)$").find(line) != null -> {
                    val m = Regex("^(\\s*)\\d+[.)]\\s+(.*)$").find(line)!!
                    blocks += DocBlock.Numbered(
                        number = Regex("^\\s*(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 1,
                        text = m.groupValues[2].trim(),
                        depth = m.groupValues[1].length / 2,
                    )
                    i++
                }

                else -> {
                    blocks += DocBlock.Paragraph(trimmed)
                    i++
                }
            }
        }
        return blocks
    }

    private fun looksLikeTableRow(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("|") && t.count { it == '|' } >= 2
    }

    private fun isTableDivider(line: String): Boolean {
        val t = line.trim().trim('|')
        if (t.isEmpty()) return false
        return t.split('|').all { cell ->
            val c = cell.trim()
            c.isNotEmpty() && c.all { it == '-' || it == ':' }
        }
    }

    private fun splitTableRow(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|")) t = t.dropLast(1)
        return t.split('|').map { it.trim() }
    }

    /**
     * 把一行里的 `**加粗**` 拆成 runs。只认双层星号，其它 Markdown 记号一律剥掉，
     * 免得 `*斜体*`、`_下划线_` 这类符号原样出现在 Word 里。
     */
    fun inline(text: String): List<InlineRun> {
        val cleaned = text
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("(?<!\\*)\\*(?!\\*)"), "")
            .replace(Regex("__(.*?)__"), "$1")
            .replace(Regex("(?<!_)_(?!_)"), "")

        if (!cleaned.contains("**")) return listOf(InlineRun(cleaned))

        val runs = mutableListOf<InlineRun>()
        var index = 0
        while (index < cleaned.length) {
            val open = cleaned.indexOf("**", index)
            if (open < 0) {
                if (index < cleaned.length) runs += InlineRun(cleaned.substring(index))
                break
            }
            val close = cleaned.indexOf("**", open + 2)
            if (close < 0) {
                if (index < cleaned.length) runs += InlineRun(cleaned.substring(index))
                break
            }
            if (open > index) runs += InlineRun(cleaned.substring(index, open))
            val boldText = cleaned.substring(open + 2, close)
            if (boldText.isNotEmpty()) runs += InlineRun(boldText, bold = true)
            index = close + 2
        }
        return if (runs.isEmpty()) listOf(InlineRun("")) else runs
    }

    /** 纯文本版（去掉所有行内记号），给不支持富文本的地方用。 */
    fun plain(text: String): String = inline(text).joinToString("") { it.text }

    fun isBold(runs: List<InlineRun>): Boolean = runs.size == 1 && runs[0].bold
}
