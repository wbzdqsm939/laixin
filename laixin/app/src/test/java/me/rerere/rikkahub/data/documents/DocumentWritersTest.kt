/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.documents

import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 把三个写入器的产物落到 /tmp/documents-test/，方便用 LibreOffice 真开一次。
 * 单测只保证包结构正确；能不能被 Word/PPT 打开由外层脚本验证。
 */
class DocumentWritersTest {
    private val outDir = File("/tmp/documents-test").apply { mkdirs() }

    private val sampleMarkdown = """
        # 一周工作总结

        这一周主要在修自动压缩的缓存问题，顺带把工作模式的权限边界定下来了。

        ## 做了什么

        - 定位了摘要消息被当成用户消息的问题
        - 时间戳每轮都变，导致前缀缓存失效
          - 二级列表项
        - 补了诊断用的请求头

        ## 下周计划

        1. 文档生成
        2. 定时任务
        3. 工作模式

        | 项目 | 状态 | 备注 |
        | --- | --- | --- |
        | 文档生成 | 进行中 | 四种格式 |
        | 定时任务 | 待开始 | 复用 workflow |

        > 缓存命中率从 21.8k 恢复到 24.6k。

        ```
        d=+2 第一条不同=-1
        ```
    """.trimIndent()

    @Test
    fun `docx has expected parts and is not empty`() {
        val bytes = DocxWriter.build("一周工作总结", MarkdownLite.parse(sampleMarkdown))
        File(outDir, "test.docx").writeBytes(bytes)

        val entries = zipEntries(bytes)
        assertTrue(entries.contains("[Content_Types].xml"))
        assertTrue(entries.contains("word/document.xml"))
        assertTrue(entries.contains("_rels/.rels"))
        assertTrue(bytes.size > 1000)
    }

    @Test
    fun `pptx has master layout theme and slides`() {
        val bytes = PptxWriter.build(
            title = "来信 · 一周进展",
            subtitle = "2026-12-08",
            slides = listOf(
                PptxWriter.Slide(
                    title = "做了什么",
                    bullets = listOf(
                        "- 修掉自动压缩的缓存 bug",
                        "- 定下工作模式的权限边界",
                        "  - 定时任务不能自行开权限",
                    ),
                ),
                PptxWriter.Slide(title = "下周", bullets = listOf("1. 文档生成", "2. 定时任务")),
            ),
        )
        File(outDir, "test.pptx").writeBytes(bytes)

        val entries = zipEntries(bytes)
        assertTrue(entries.contains("ppt/presentation.xml"))
        assertTrue(entries.contains("ppt/slideMasters/slideMaster1.xml"))
        assertTrue(entries.contains("ppt/slideLayouts/slideLayout1.xml"))
        assertTrue(entries.contains("ppt/theme/theme1.xml"))
        assertTrue(entries.contains("ppt/slides/slide1.xml"))
        assertTrue(entries.contains("ppt/slides/slide2.xml"))
        assertTrue(entries.contains("ppt/slides/slide3.xml"))
    }

    @Test
    fun `xlsx has workbook and sheets`() {
        val bytes = XlsxWriter.build(
            listOf(
                XlsxWriter.Sheet(
                    name = "账目",
                    rows = listOf(
                        listOf("日期", "项", "金额"),
                        listOf("2026-12-01", "服务器", "45"),
                        listOf("2026-12-05", "域名", "5"),
                    ),
                ),
                XlsxWriter.Sheet(name = "备注", rows = listOf(listOf("这是第二个 sheet"))),
            )
        )
        File(outDir, "test.xlsx").writeBytes(bytes)

        val entries = zipEntries(bytes)
        assertTrue(entries.contains("xl/workbook.xml"))
        assertTrue(entries.contains("xl/worksheets/sheet1.xml"))
        assertTrue(entries.contains("xl/worksheets/sheet2.xml"))
    }

    @Test
    fun `markdown parse keeps structure`() {
        val blocks = MarkdownLite.parse(sampleMarkdown)
        assertTrue(blocks.any { it is DocBlock.Heading && it.level == 1 })
        assertTrue(blocks.any { it is DocBlock.Bullet && it.depth == 1 })
        assertTrue(blocks.any { it is DocBlock.Numbered })
        assertTrue(blocks.any { it is DocBlock.Table })
        assertTrue(blocks.any { it is DocBlock.Quote })
        assertTrue(blocks.any { it is DocBlock.Code })

        val table = blocks.filterIsInstance<DocBlock.Table>().first()
        assertEquals(3, table.rows.size)
        assertEquals(listOf("项目", "状态", "备注"), table.rows[0])
    }

    @Test
    fun `inline runs detect bold`() {
        val runs = MarkdownLite.inline("正常 **加粗** 正常")
        assertEquals(3, runs.size)
        assertTrue(runs[1].bold)
        assertEquals("加粗", runs[1].text)
        assertEquals("正常 加粗 正常", MarkdownLite.plain("正常 **加粗** 正常"))
    }

    @Test
    fun `column name maps beyond Z`() {
        assertEquals("A", XlsxWriter.columnName(0))
        assertEquals("Z", XlsxWriter.columnName(25))
        assertEquals("AA", XlsxWriter.columnName(26))
        assertEquals("AB", XlsxWriter.columnName(27))
    }

    private fun zipEntries(bytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                names += entry.name
                entry = zip.nextEntry
            }
        }
        return names
    }
}
