/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.documents

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 最小可用的 .docx 写入器。
 *
 * 不使用 Apache POI：那个库会带进十几兆 jar 和大量方法数，而这里需要的只是
 * 「Content_Types + 一份 document.xml」。Word / WPS / LibreOffice 都能正常打开。
 */
object DocxWriter {
    private const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    /** A4 纸宽（twips），用于表格列宽按比例分配。 */
    private const val PAGE_TEXT_WIDTH = 9026

    fun build(title: String?, blocks: List<DocBlock>): ByteArray {
        val body = StringBuilder()
        // 正文里已经有同名的一级标题时不再重复写一次，否则标题会出现两遍
        val duplicatedTitle = !title.isNullOrBlank() && blocks.firstOrNull().let { block ->
            block is DocBlock.Heading && block.level == 1 && block.text.trim() == title.trim()
        }
        if (!title.isNullOrBlank() && !duplicatedTitle) {
            body.append(paragraph(listOf(InlineRun(title, bold = true)), sizeHalfPoints = 36, align = "center"))
            body.append(paragraph(listOf(InlineRun("")), sizeHalfPoints = 22))
        }
        blocks.forEach { body.append(renderBlock(it)) }
        body.append(sectPr())

        val document = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="$NS_W"><w:body>$body</w:body></w:document>
        """.trimIndent()

        return zip(
            mapOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "word/document.xml" to document,
                "word/_rels/document.xml.rels" to documentRels,
                "docProps/core.xml" to coreProps(title),
                "docProps/app.xml" to appProps,
            )
        )
    }

    private fun renderBlock(block: DocBlock): String = when (block) {
        is DocBlock.Heading -> {
            val size = when (block.level) {
                1 -> 32
                2 -> 28
                3 -> 26
                else -> 24
            }
            paragraph(
                runs = listOf(InlineRun(block.text, bold = true)),
                sizeHalfPoints = size,
                spacingBefore = 240,
                spacingAfter = 120,
            )
        }

        is DocBlock.Paragraph -> paragraph(MarkdownLite.inline(block.text))

        is DocBlock.Bullet -> paragraph(
            runs = buildList {
                add(InlineRun("• "))
                addAll(MarkdownLite.inline(block.text))
            },
            indentLeft = 420 + block.depth * 360,
            indentHanging = 240,
        )

        is DocBlock.Numbered -> paragraph(
            runs = buildList {
                add(InlineRun("${block.number}. "))
                addAll(MarkdownLite.inline(block.text))
            },
            indentLeft = 420 + block.depth * 360,
            indentHanging = 300,
        )

        is DocBlock.Quote -> paragraph(
            runs = listOf(InlineRun(MarkdownLite.plain(block.text))),
            indentLeft = 420,
            color = "595959",
        )

        is DocBlock.Code -> paragraph(
            runs = listOf(InlineRun(block.text)),
            fontFamily = "Consolas",
            sizeHalfPoints = 20,
            indentLeft = 240,
            shading = "F2F2F2",
        )

        DocBlock.Divider -> paragraph(
            runs = listOf(InlineRun("────────────────────────")),
            color = "BFBFBF",
            align = "center",
        )

        is DocBlock.Table -> table(block.rows)
    }

    private fun paragraph(
        runs: List<InlineRun>,
        sizeHalfPoints: Int = 22,
        align: String? = null,
        indentLeft: Int = 0,
        indentHanging: Int = 0,
        spacingBefore: Int = 0,
        spacingAfter: Int = 100,
        color: String? = null,
        fontFamily: String? = null,
        shading: String? = null,
    ): String {
        val pPr = buildString {
            append("<w:pPr>")
            append("<w:spacing w:before=\"$spacingBefore\" w:after=\"$spacingAfter\" w:line=\"300\" w:lineRule=\"auto\"/>")
            if (align != null) append("<w:jc w:val=\"$align\"/>")
            if (indentLeft > 0 || indentHanging > 0) {
                append("<w:ind w:left=\"$indentLeft\"")
                if (indentHanging > 0) append(" w:hanging=\"$indentHanging\"")
                append("/>")
            }
            if (shading != null) append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$shading\"/>")
            append("</w:pPr>")
        }

        val bodyText = if (runs.isEmpty()) {
            ""
        } else {
            runs.joinToString("") { run ->
                buildString {
                    append("<w:r><w:rPr>")
                    if (run.bold) append("<w:b/>")
                    if (color != null) append("<w:color w:val=\"$color\"/>")
                    if (fontFamily != null) {
                        append("<w:rFonts w:ascii=\"$fontFamily\" w:hAnsi=\"$fontFamily\" w:eastAsia=\"\"/>")
                    }
                    append("<w:sz w:val=\"$sizeHalfPoints\"/><w:szCs w:val=\"$sizeHalfPoints\"/>")
                    append("</w:rPr>")
                    // 保留首尾空格与换行：换行要转成 <w:br/>
                    val parts = run.text.split("\n")
                    parts.forEachIndexed { index, line ->
                        if (index > 0) append("<w:br/>")
                        append("<w:t xml:space=\"preserve\">").append(escape(line)).append("</w:t>")
                    }
                    append("</w:r>")
                }
            }
        }
        return "<w:p>$pPr$bodyText</w:p>"
    }

    private fun table(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val columns = rows.maxOf { it.size }.coerceAtLeast(1)
        val columnWidth = PAGE_TEXT_WIDTH / columns

        val sb = StringBuilder()
        sb.append("<w:tbl><w:tblPr>")
        sb.append("<w:tblW w:w=\"5000\" w:type=\"pct\"/>")
        sb.append("<w:tblBorders>")
        listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { side ->
            sb.append("<w:$side w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFBFBF\"/>")
        }
        sb.append("</w:tblBorders>")
        sb.append("<w:tblCellMar><w:left w:w=\"108\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar>")
        sb.append("</w:tblPr>")

        sb.append("<w:tblGrid>")
        repeat(columns) { sb.append("<w:gridCol w:w=\"$columnWidth\"/>") }
        sb.append("</w:tblGrid>")

        rows.forEachIndexed { rowIndex, row ->
            val isHeader = rowIndex == 0
            sb.append("<w:tr>")
            if (isHeader) {
                sb.append("<w:trPr><w:tblHeader/></w:trPr>")
            }
            repeat(columns) { columnIndex ->
                val cell = row.getOrElse(columnIndex) { "" }
                sb.append("<w:tc><w:tcPr>")
                sb.append("<w:tcW w:w=\"$columnWidth\" w:type=\"dxa\"/>")
                if (isHeader) sb.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F2F2F2\"/>")
                sb.append("</w:tcPr>")
                sb.append(
                    paragraph(
                        runs = MarkdownLite.inline(cell).map { it.copy(bold = it.bold || isHeader) },
                        sizeHalfPoints = 20,
                        spacingAfter = 40,
                    )
                )
                sb.append("</w:tc>")
            }
            sb.append("</w:tr>")
        }
        sb.append("</w:tbl>")
        // Word 会把相邻的两个表格合并，中间必须留一个空段落
        sb.append(paragraph(listOf(InlineRun("")), spacingAfter = 0))
        return sb.toString()
    }

    private fun sectPr(): String = "<w:sectPr>" +
        "<w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
        "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" " +
        "w:header=\"851\" w:footer=\"992\" w:gutter=\"0\"/>" +
        "</w:sectPr>"

    private val contentTypes: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
        <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
        <Default Extension="xml" ContentType="application/xml"/>
        <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
        <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
        <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
        </Types>
    """.trimIndent()

    private val rootRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
        <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
        <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
        </Relationships>
    """.trimIndent()

    private val documentRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"/>
    """.trimIndent()

    private fun coreProps(title: String?): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
          xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/"
          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
        <dc:title>${escape(title.orEmpty())}</dc:title>
        <dc:creator>来信</dc:creator>
        </cp:coreProperties>
    """.trimIndent()

    private val appProps: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties">
        <Application>来信</Application>
        </Properties>
    """.trimIndent()

    internal fun zip(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zipOut ->
            entries.forEach { (name, content) ->
                val entry = ZipEntry(name)
                // 固定时间戳：同样的输入产出同样的字节，方便比对与复现
                entry.time = 0L
                zipOut.putNextEntry(entry)
                zipOut.write(content.toByteArray(Charsets.UTF_8))
                zipOut.closeEntry()
            }
        }
        return out.toByteArray()
    }

    internal fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("\u0000", "")
}
