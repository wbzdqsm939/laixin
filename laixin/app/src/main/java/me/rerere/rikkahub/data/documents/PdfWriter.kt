/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.documents

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream

/**
 * 用系统自带的 PdfDocument 画 PDF。
 *
 * 不引第三方 PDF 库：Android 从 API 19 起就有 PdfDocument，中文靠系统字体回退，
 * 包体零增长。代价是排版要自己算——下面就是一个很朴素的流式排版器：
 * 自上而下逐块画，画到页底就换页。
 */
object PdfWriter {
    private const val PAGE_WIDTH = 595   // A4 @72dpi
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 56f
    private val TEXT_WIDTH = PAGE_WIDTH - MARGIN * 2

    fun build(title: String?, blocks: List<DocBlock>): ByteArray {
        val document = PdfDocument()
        val writer = FlowWriter(document)

        val duplicatedTitle = !title.isNullOrBlank() && blocks.firstOrNull().let { block ->
            block is DocBlock.Heading && block.level == 1 && block.text.trim() == title.trim()
        }
        if (!title.isNullOrBlank() && !duplicatedTitle) {
            writer.drawTitle(title)
        }
        blocks.forEach { writer.drawBlock(it) }
        writer.finish()

        val out = ByteArrayOutputStream()
        document.writeTo(out)
        document.close()
        return out.toByteArray()
    }

    private class FlowWriter(private val document: PdfDocument) {
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var y = 0f
        private var pageNumber = 0

        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val boldPaint = Paint(bodyPaint).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val monoPaint = Paint(bodyPaint).apply {
            textSize = 9f
            typeface = Typeface.MONOSPACE
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#BFBFBF")
            strokeWidth = 0.6f
        }
        private val shadePaint = Paint().apply { color = Color.parseColor("#F2F2F2") }

        fun finish() {
            page?.let { document.finishPage(it) }
            page = null
        }

        private fun ensurePage() {
            if (page == null) {
                pageNumber += 1
                val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
                val newPage = document.startPage(info)
                page = newPage
                canvas = newPage.canvas
                y = MARGIN
            }
        }

        private fun newPage() {
            finish()
            ensurePage()
        }

        private fun ensureSpace(height: Float) {
            ensurePage()
            if (y + height > PAGE_HEIGHT - MARGIN) newPage()
        }

        fun drawTitle(title: String) {
            val paint = Paint(boldPaint).apply { textSize = 20f }
            wrap(title, paint, TEXT_WIDTH).forEachIndexed { index, line ->
                ensureSpace(26f)
                canvas?.drawText(line, MARGIN, y + 18f, paint)
                y += 26f
                if (index == 0) y += 4f
            }
            y += 10f
        }

        fun drawBlock(block: DocBlock) {
            when (block) {
                is DocBlock.Heading -> {
                    val paint = Paint(boldPaint).apply {
                        textSize = when (block.level) {
                            1 -> 18f
                            2 -> 15f
                            3 -> 13f
                            else -> 12f
                        }
                    }
                    val lineHeight = paint.textSize * 1.5f
                    y += 8f
                    wrap(block.text, paint, TEXT_WIDTH).forEach { line ->
                        ensureSpace(lineHeight)
                        canvas?.drawText(line, MARGIN, y + paint.textSize, paint)
                        y += lineHeight
                    }
                    y += 2f
                }

                is DocBlock.Paragraph -> drawText(MarkdownLite.plain(block.text), bodyPaint, indent = 0f)

                is DocBlock.Bullet -> drawText(
                    "• " + MarkdownLite.plain(block.text),
                    bodyPaint,
                    indent = block.depth * 12f,
                )

                is DocBlock.Numbered -> drawText(
                    "${block.number}. " + MarkdownLite.plain(block.text),
                    bodyPaint,
                    indent = block.depth * 12f,
                )

                is DocBlock.Quote -> drawText(
                    MarkdownLite.plain(block.text),
                    Paint(bodyPaint).apply { color = Color.parseColor("#595959") },
                    indent = 14f,
                )

                is DocBlock.Code -> drawText(block.text, monoPaint, indent = 10f, shade = true)

                DocBlock.Divider -> {
                    ensureSpace(12f)
                    canvas?.drawLine(MARGIN, y + 6f, PAGE_WIDTH - MARGIN, y + 6f, linePaint)
                    y += 16f
                }

                is DocBlock.Table -> drawTable(block.rows)
            }
        }

        private fun drawText(
            text: String,
            paint: Paint,
            indent: Float,
            shade: Boolean = false,
        ) {
            val width = TEXT_WIDTH - indent
            val lineHeight = paint.textSize * 1.45f
            wrap(text, paint, width).forEach { line ->
                ensureSpace(lineHeight)
                if (shade) {
                    canvas?.drawRect(
                        MARGIN + indent - 4f,
                        y,
                        MARGIN + indent + width,
                        y + lineHeight,
                        shadePaint,
                    )
                }
                canvas?.drawText(line, MARGIN + indent, y + paint.textSize, paint)
                y += lineHeight
            }
        }

        private fun drawTable(rows: List<List<String>>) {
            if (rows.isEmpty()) return
            val columns = rows.maxOf { it.size }.coerceAtLeast(1)
            val columnWidth = TEXT_WIDTH / columns
            val cellPaint = Paint(bodyPaint).apply { textSize = 10f }
            val headerPaint = Paint(boldPaint).apply { textSize = 10f }
            val cellPadding = 5f
            val lineHeight = cellPaint.textSize * 1.4f

            rows.forEachIndexed { rowIndex, row ->
                val paint = if (rowIndex == 0) headerPaint else cellPaint
                val wrapped = (0 until columns).map { columnIndex ->
                    wrap(
                        text = row.getOrElse(columnIndex) { "" },
                        paint = paint,
                        maxWidth = columnWidth - cellPadding * 2,
                    )
                }
                val rowHeight = (wrapped.maxOfOrNull { it.size } ?: 1) * lineHeight + cellPadding * 2

                ensureSpace(rowHeight)
                val top = y
                if (rowIndex == 0) {
                    canvas?.drawRect(MARGIN, top, MARGIN + TEXT_WIDTH, top + rowHeight, shadePaint)
                }
                // 竖线
                for (columnIndex in 0..columns) {
                    val x = MARGIN + columnWidth * columnIndex
                    canvas?.drawLine(x, top, x, top + rowHeight, linePaint)
                }
                // 横线
                canvas?.drawLine(MARGIN, top, MARGIN + TEXT_WIDTH, top, linePaint)
                canvas?.drawLine(MARGIN, top + rowHeight, MARGIN + TEXT_WIDTH, top + rowHeight, linePaint)

                wrapped.forEachIndexed { columnIndex, lines ->
                    val x = MARGIN + columnWidth * columnIndex + cellPadding
                    lines.forEachIndexed { lineIndex, line ->
                        canvas?.drawText(
                            line,
                            x,
                            top + cellPadding + paint.textSize + lineIndex * lineHeight,
                            paint,
                        )
                    }
                }
                y += rowHeight
            }
            y += 6f
        }

        /** 逐字换行：中文没有空格可断，只能按宽度切；拉丁文尽量在空格处断。 */
        private fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
            if (text.isEmpty()) return listOf("")
            if (maxWidth <= 0f) return listOf(text)
            val lines = mutableListOf<String>()
            text.split('\n').forEach { paragraph ->
                if (paragraph.isEmpty()) {
                    lines += ""
                    return@forEach
                }
                var buffer = StringBuilder()
                var lastSpace = -1
                paragraph.forEach { ch ->
                    buffer.append(ch)
                    if (ch == ' ') lastSpace = buffer.length - 1
                    if (paint.measureText(buffer.toString()) > maxWidth) {
                        if (lastSpace > 0 && lastSpace < buffer.length - 1) {
                            val head = buffer.substring(0, lastSpace)
                            val tail = buffer.substring(lastSpace + 1)
                            lines += head
                            buffer = StringBuilder(tail)
                            lastSpace = -1
                        } else {
                            val head = buffer.substring(0, buffer.length - 1)
                            if (head.isNotEmpty()) lines += head
                            buffer = StringBuilder(buffer.last().toString())
                            lastSpace = -1
                        }
                    }
                }
                if (buffer.isNotEmpty()) lines += buffer.toString()
            }
            return if (lines.isEmpty()) listOf("") else lines
        }
    }
}
