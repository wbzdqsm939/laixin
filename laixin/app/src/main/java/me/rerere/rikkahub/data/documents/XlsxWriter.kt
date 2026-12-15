/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.documents

/**
 * 最小可用的 .xlsx 写入器。
 *
 * 所有单元格统一用 inlineStr 写字符串：数字、日期、以 0 开头的编号都不会被 Excel
 * 自作聪明地改写，对「AI 生成表格」这个场景比猜类型更可靠。
 */
object XlsxWriter {
    data class Sheet(val name: String, val rows: List<List<String>>)

    fun build(sheets: List<Sheet>): ByteArray {
        val safeSheets = sheets.ifEmpty {
            listOf(Sheet("Sheet1", emptyList()))
        }.mapIndexed { index, sheet ->
            sheet.copy(name = sanitizeSheetName(sheet.name, index))
        }

        val entries = linkedMapOf<String, String>()
        entries["[Content_Types].xml"] = contentTypes(safeSheets.size)
        entries["_rels/.rels"] = rootRels
        entries["xl/workbook.xml"] = workbook(safeSheets)
        entries["xl/_rels/workbook.xml.rels"] = workbookRels(safeSheets.size)
        entries["xl/styles.xml"] = styles
        safeSheets.forEachIndexed { index, sheet ->
            entries["xl/worksheets/sheet${index + 1}.xml"] = worksheet(sheet.rows)
        }
        return DocxWriter.zip(entries)
    }

    private fun worksheet(rows: List<List<String>>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")

        val columnCount = rows.maxOfOrNull { it.size } ?: 0
        if (columnCount > 0) {
            sb.append("<cols>")
            repeat(columnCount) { index ->
                sb.append("<col min=\"${index + 1}\" max=\"${index + 1}\" width=\"18\" customWidth=\"1\"/>")
            }
            sb.append("</cols>")
        }

        sb.append("<sheetData>")
        rows.forEachIndexed { rowIndex, row ->
            val rowNumber = rowIndex + 1
            sb.append("<row r=\"$rowNumber\">")
            row.forEachIndexed { columnIndex, value ->
                if (value.isEmpty()) return@forEachIndexed
                val ref = columnName(columnIndex) + rowNumber
                val styleAttr = if (rowIndex == 0) " s=\"1\"" else ""
                sb.append("<c r=\"$ref\" t=\"inlineStr\"$styleAttr><is><t xml:space=\"preserve\">")
                sb.append(DocxWriter.escape(value))
                sb.append("</t></is></c>")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    /** 0 -> A, 25 -> Z, 26 -> AA */
    internal fun columnName(index: Int): String {
        var value = index
        val sb = StringBuilder()
        while (true) {
            sb.insert(0, ('A' + value % 26))
            value = value / 26 - 1
            if (value < 0) break
        }
        return sb.toString()
    }

    private fun sanitizeSheetName(raw: String, index: Int): String {
        val cleaned = raw
            .replace(Regex("[\\\\/*?:\\[\\]]"), " ")
            .trim()
            .take(31)
        return cleaned.ifBlank { "Sheet${index + 1}" }
    }

    private fun contentTypes(sheetCount: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
        append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
        repeat(sheetCount) { index ->
            append("<Override PartName=\"/xl/worksheets/sheet${index + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        }
        append("</Types>")
    }

    private val rootRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
    """.trimIndent()

    private fun workbook(sheets: List<Sheet>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
        append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
        append("<sheets>")
        sheets.forEachIndexed { index, sheet ->
            append("<sheet name=\"${DocxWriter.escape(sheet.name)}\" sheetId=\"${index + 1}\" r:id=\"rId${index + 1}\"/>")
        }
        append("</sheets></workbook>")
    }

    private fun workbookRels(sheetCount: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        repeat(sheetCount) { index ->
            append("<Relationship Id=\"rId${index + 1}\" ")
            append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" ")
            append("Target=\"worksheets/sheet${index + 1}.xml\"/>")
        }
        append("<Relationship Id=\"rId${sheetCount + 1}\" ")
        append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
        append("</Relationships>")
    }

    /** 两个字体：正文 + 加粗（表头用）。够用即可，不做主题色。 */
    private val styles: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        <fonts count="2">
        <font><sz val="11"/><name val="Calibri"/></font>
        <font><b/><sz val="11"/><name val="Calibri"/></font>
        </fonts>
        <fills count="2">
        <fill><patternFill patternType="none"/></fill>
        <fill><patternFill patternType="gray125"/></fill>
        </fills>
        <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
        <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
        <cellXfs count="2">
        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
        <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
        </cellXfs>
        <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
        </styleSheet>
    """.trimIndent()
}
