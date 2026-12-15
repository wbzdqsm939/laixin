/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools

import androidx.core.net.toUri
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.documents.DocBlock
import me.rerere.rikkahub.data.documents.DocxWriter
import me.rerere.rikkahub.data.documents.MarkdownLite
import me.rerere.rikkahub.data.documents.PdfWriter
import me.rerere.rikkahub.data.documents.PptxWriter
import me.rerere.rikkahub.data.documents.XlsxWriter
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager

/**
 * 工作模式。
 *
 * 设计上只有两种状态：
 *  - 关闭：模型只拿到一个 [createRequestWorkModeTool]，知道「有这么个模式、可以申请」，
 *    但看不到任何具体工具，也调用不了。
 *  - 开启：才注入四个文档工具。
 *
 * 这样「关闭时只显示一句话」是结构上保证的，不是靠提示词约束。
 */
object WorkMode {
    const val REQUEST_TOOL_NAME = "request_work_mode"

    const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val MIME_PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val MIME_PDF = "application/pdf"

    /** 关闭状态给模型看到的那一句话。 */
    const val CLOSED_DESCRIPTION =
        "工作模式可以帮用户生成 Word、PPT、Excel、PDF 文件，当前未开启，需要用户授权后才能使用。"
}

/**
 * 关闭状态下的唯一入口：申请开启。
 *
 * 这个工具自己**不**改任何设置——真正写入 workModeEnabled 的是聊天页那个授权弹窗。
 * 执行到这里只表示「用户已经点过同意」，所以它只把当前状态如实回报给模型。
 * 即使将来某条路径绕过了批准，最坏结果是模式没开，而不是被悄悄打开。
 */
fun createRequestWorkModeTool(
    isEnabled: suspend () -> Boolean,
): Tool = Tool(
    name = WorkMode.REQUEST_TOOL_NAME,
    description = WorkMode.CLOSED_DESCRIPTION +
        " When the user asks for a document, spreadsheet, slides or a PDF, call this tool to request access. " +
        "The user will see a confirmation dialog. Do not claim the files were created before they approve.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                putJsonObject("reason") {
                    put("type", "string")
                    put("description", "In the user's language, one short sentence: what you will make once work mode is on.")
                }
            },
            required = emptyList(),
        )
    },
    needsApproval = true,
    execute = { args ->
        val reason = runCatching {
            args.jsonObject["reason"]?.jsonPrimitive?.content.orEmpty()
        }.getOrDefault("")
        val enabled = runCatching { isEnabled() }.getOrDefault(false)
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("success", enabled)
                    put("work_mode", if (enabled) "enabled" else "still_disabled")
                    put(
                        "note",
                        if (enabled) {
                            "用户已同意开启工作模式。文档工具现在可用——直接继续完成任务，不要重复申请。"
                        } else {
                            "用户还没有同意开启工作模式，文档工具不可用。不要假装已经生成文件。"
                        }
                    )
                    if (reason.isNotBlank()) put("request", reason)
                }.toString()
            )
        )
    },
)

/**
 * 开启状态下的四个文档工具。
 *
 * 模型只需要写 Markdown，转换和排版在写入器里做；文件名、扩展名、大小、MIME 全部由这里兜底，
 * 免得模型给出 `report` 这种没有后缀的名字。
 */
fun createWorkModeDocumentTools(filesManager: FilesManager): List<Tool> = listOf(
    createWordTool(filesManager),
    createPowerpointTool(filesManager),
    createSpreadsheetTool(filesManager),
    createPdfTool(filesManager),
)

private fun createWordTool(filesManager: FilesManager): Tool = Tool(
    name = "create_word_document",
    description = "Create a Word (.docx) document and attach it to this conversation. " +
        "Write the body as Markdown: # headings, - bullets, 1. numbered lists, | a | b | tables, > quotes, ``` code blocks.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                putJsonObject("filename") {
                    put("type", "string")
                    put("description", "File name without extension. Chinese is fine. Defaults to a dated name.")
                }
                putJsonObject("content") {
                    put("type", "string")
                    put("description", "The whole document in Markdown. Do not wrap it in a code fence.")
                }
            },
            required = listOf("content"),
        )
    },
    execute = { args ->
        val params = args.jsonObject
        val content = params["content"]?.jsonPrimitive?.content.orEmpty()
        if (content.isBlank()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("content is empty")))
        }
        val title = firstHeading(content)
        val blocks = MarkdownLite.parse(content)
        val bytes = DocxWriter.build(title, blocks)
        saveAndReport(
            filesManager = filesManager,
            bytes = bytes,
            baseName = params["filename"]?.jsonPrimitive?.content,
            fallbackName = title ?: defaultName("文档"),
            extension = "docx",
            mime = WorkMode.MIME_DOCX,
            summary = "Word 文档已生成，共 ${countParagraphs(blocks)} 段/项。",
        )
    },
)

private fun createPowerpointTool(filesManager: FilesManager): Tool = Tool(
    name = "create_powerpoint",
    description = "Create a PowerPoint (.pptx) deck and attach it to this conversation. " +
        "Give one entry in `slides` per page: a short title plus 3-6 bullets. " +
        "Bullets may start with two spaces to nest one level.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                putJsonObject("filename") {
                    put("type", "string")
                    put("description", "File name without extension. Defaults to a dated name.")
                }
                putJsonObject("title") {
                    put("type", "string")
                    put("description", "Cover title (first slide).")
                }
                putJsonObject("subtitle") {
                    put("type", "string")
                    put("description", "Optional cover subtitle, e.g. the date or the author.")
                }
                putJsonObject("slides") {
                    put("type", "array")
                    put("description", "Content slides, in order. The cover is generated from title/subtitle.")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            putJsonObject("title") { put("type", "string") }
                            putJsonObject("bullets") {
                                put("type", "array")
                                put("items", buildJsonObject { put("type", "string") })
                            }
                        })
                        put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("title")) })
                    })
                }
            },
            required = listOf("title", "slides"),
        )
    },
    execute = { args ->
        val params = args.jsonObject
        val slides = params["slides"]?.let { element ->
            runCatching {
                element.jsonArray.map { item ->
                    val obj = item.jsonObject
                    PptxWriter.Slide(
                        title = obj["title"]?.jsonPrimitive?.content.orEmpty(),
                        bullets = obj["bullets"]?.jsonArray
                            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                            .orEmpty(),
                    )
                }
            }.getOrNull()
        }.orEmpty()

        if (slides.isEmpty()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("slides is empty")))
        }

        val title = params["title"]?.jsonPrimitive?.content.orEmpty().ifBlank { "演示文稿" }
        val subtitle = params["subtitle"]?.jsonPrimitive?.content
        val bytes = PptxWriter.build(title, subtitle, slides)
        saveAndReport(
            filesManager = filesManager,
            bytes = bytes,
            baseName = params["filename"]?.jsonPrimitive?.content,
            fallbackName = title,
            extension = "pptx",
            mime = WorkMode.MIME_PPTX,
            summary = "PPT 已生成，共 ${slides.size + 1} 页（含封面）。",
        )
    },
)

private fun createSpreadsheetTool(filesManager: FilesManager): Tool = Tool(
    name = "create_spreadsheet",
    description = "Create an Excel (.xlsx) workbook and attach it to this conversation. " +
        "Each sheet has a name and rows; the first row is treated as the header. " +
        "Values are written as text, so numbers keep exactly what you send.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                putJsonObject("filename") {
                    put("type", "string")
                    put("description", "File name without extension. Defaults to a dated name.")
                }
                putJsonObject("sheets") {
                    put("type", "array")
                    put("description", "One or more sheets.")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            putJsonObject("name") { put("type", "string") }
                            putJsonObject("rows") {
                                put("type", "array")
                                put("description", "Array of rows, each row an array of cell strings.")
                                put("items", buildJsonObject {
                                    put("type", "array")
                                    put("items", buildJsonObject { put("type", "string") })
                                })
                            }
                        })
                        put("required", buildJsonArray {
                            add(kotlinx.serialization.json.JsonPrimitive("name"))
                            add(kotlinx.serialization.json.JsonPrimitive("rows"))
                        })
                    })
                }
            },
            required = listOf("sheets"),
        )
    },
    execute = { args ->
        val params = args.jsonObject
        val sheets = params["sheets"]?.let { element ->
            runCatching {
                element.jsonArray.map { item ->
                    val obj = item.jsonObject
                    XlsxWriter.Sheet(
                        name = obj["name"]?.jsonPrimitive?.content.orEmpty(),
                        rows = obj["rows"]?.jsonArray?.map { row ->
                            row.jsonArray.map { cell -> cell.jsonPrimitive.contentOrNull.orEmpty() }
                        }.orEmpty(),
                    )
                }
            }.getOrNull()
        }.orEmpty()

        if (sheets.isEmpty()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("sheets is empty")))
        }

        val bytes = XlsxWriter.build(sheets)
        saveAndReport(
            filesManager = filesManager,
            bytes = bytes,
            baseName = params["filename"]?.jsonPrimitive?.content,
            fallbackName = defaultName("表格"),
            extension = "xlsx",
            mime = WorkMode.MIME_XLSX,
            summary = "Excel 已生成，共 ${sheets.size} 个工作表。",
        )
    },
)

private fun createPdfTool(filesManager: FilesManager): Tool = Tool(
    name = "create_pdf",
    description = "Create a PDF and attach it to this conversation. " +
        "Write the body as Markdown; headings, lists, tables and quotes are all rendered.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                putJsonObject("filename") {
                    put("type", "string")
                    put("description", "File name without extension. Defaults to a dated name.")
                }
                putJsonObject("content") {
                    put("type", "string")
                    put("description", "The whole document in Markdown. Do not wrap it in a code fence.")
                }
            },
            required = listOf("content"),
        )
    },
    execute = { args ->
        val params = args.jsonObject
        val content = params["content"]?.jsonPrimitive?.content.orEmpty()
        if (content.isBlank()) {
            return@Tool listOf(UIMessagePart.Text(errorJson("content is empty")))
        }
        val title = firstHeading(content)
        val blocks = MarkdownLite.parse(content)
        val bytes = PdfWriter.build(title, blocks)
        saveAndReport(
            filesManager = filesManager,
            bytes = bytes,
            baseName = params["filename"]?.jsonPrimitive?.content,
            fallbackName = title ?: defaultName("文档"),
            extension = "pdf",
            mime = WorkMode.MIME_PDF,
            summary = "PDF 已生成，共 ${countParagraphs(blocks)} 段/项。",
        )
    },
)

private suspend fun saveAndReport(
    filesManager: FilesManager,
    bytes: ByteArray,
    baseName: String?,
    fallbackName: String,
    extension: String,
    mime: String,
    summary: String,
): List<UIMessagePart> {
    val displayName = buildFileName(baseName, fallbackName, extension)
    val entity = filesManager.saveManagedFromBytes(
        folder = FileFolders.UPLOAD,
        bytes = bytes,
        displayName = displayName,
        mimeType = mime,
    )
    val file = filesManager.getFile(entity)
    val document = UIMessagePart.Document(
        url = file.toUri().toString(),
        fileName = displayName,
        mime = mime,
    )
    val payload = buildJsonObject {
        put("success", true)
        put("file_name", displayName)
        put("size_bytes", bytes.size)
        put("message", summary + "文件已附在对话里，用户可以直接点开、分享或保存。")
    }
    return listOf(UIMessagePart.Text(payload.toString()), document)
}

private fun buildFileName(baseName: String?, fallback: String, extension: String): String {
    val raw = baseName?.trim().orEmpty().ifBlank { fallback }
    val withoutExtension = raw
        .substringBeforeLast('.', raw)
        .replace(Regex("[\\\\/:*?\"<>|]"), " ")
        .trim()
        .take(60)
    val safe = withoutExtension.ifBlank { "文档" }
    return "$safe.$extension"
}

private fun defaultName(prefix: String): String {
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMdd-HHmm"))
    return "$prefix-$stamp"
}

/** 第一行 `# 标题` 会被当成文档标题，同时从正文里去掉，避免重复出现两遍。 */
private fun firstHeading(markdown: String): String? {
    val firstLine = markdown.lineSequence().firstOrNull { it.isNotBlank() } ?: return null
    val match = Regex("^#\\s+(.*)$").find(firstLine.trim()) ?: return null
    return match.groupValues[1].trim().ifBlank { null }
}

private fun countParagraphs(blocks: List<DocBlock>): Int = blocks.count { it !is DocBlock.Divider }

private fun errorJson(message: String): String = buildJsonObject {
    put("success", false)
    put("error", message)
}.toString()
