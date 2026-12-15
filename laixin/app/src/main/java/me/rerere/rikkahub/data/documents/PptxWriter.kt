/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.documents

/**
 * 最小可用的 .pptx 写入器。
 *
 * pptx 不像 docx 可以只写一份 document.xml——它必须有 master / layout / theme 这条链，
 * 缺一个 PowerPoint 就打不开。这里用「一张空白版式 + 手工文本框」的形式绕开所有占位符，
 * 结构固定、可预测，代价是拿不到 PowerPoint 的版式功能（那本来也不是我们要的）。
 */
object PptxWriter {
    data class Slide(val title: String, val bullets: List<String>)

    private const val SLIDE_CX = 12192000
    private const val SLIDE_CY = 6858000

    private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_P = "http://schemas.openxmlformats.org/presentationml/2006/main"

    fun build(title: String?, subtitle: String?, slides: List<Slide>): ByteArray {
        val safeSlides = slides.ifEmpty { listOf(Slide(title.orEmpty().ifBlank { "空白页" }, emptyList())) }
        val totalSlides = safeSlides.size + 1 // 第一页是封面

        val entries = linkedMapOf<String, String>()
        entries["[Content_Types].xml"] = contentTypes(totalSlides)
        entries["_rels/.rels"] = rootRels
        entries["ppt/presentation.xml"] = presentation(totalSlides)
        entries["ppt/_rels/presentation.xml.rels"] = presentationRels(totalSlides)
        entries["ppt/slideMasters/slideMaster1.xml"] = slideMaster
        entries["ppt/slideMasters/_rels/slideMaster1.xml.rels"] = slideMasterRels
        entries["ppt/slideLayouts/slideLayout1.xml"] = slideLayout
        entries["ppt/slideLayouts/_rels/slideLayout1.xml.rels"] = slideLayoutRels
        entries["ppt/theme/theme1.xml"] = theme
        entries["ppt/presProps.xml"] = presProps
        entries["ppt/viewProps.xml"] = viewProps
        entries["ppt/tableStyles.xml"] = tableStyles

        // 封面
        entries["ppt/slides/slide1.xml"] = coverSlide(
            title = title.orEmpty().ifBlank { "未命名" },
            subtitle = subtitle.orEmpty(),
        )
        entries["ppt/slides/_rels/slide1.xml.rels"] = slideRels

        safeSlides.forEachIndexed { index, slide ->
            val number = index + 2
            entries["ppt/slides/slide$number.xml"] = contentSlide(slide)
            entries["ppt/slides/_rels/slide$number.xml.rels"] = slideRels
        }
        return DocxWriter.zip(entries)
    }

    // ---- 幻灯片内容 ----

    private fun coverSlide(title: String, subtitle: String): String {
        val body = buildString {
            append(
                textShape(
                    id = 2,
                    x = 914400,
                    y = 2200000,
                    cx = SLIDE_CX - 1828800,
                    cy = 1400000,
                    paragraphs = listOf(
                        listOf(
                            TextRun(text = title, size = 4400, bold = true, align = "ctr"),
                        )
                    ),
                )
            )
            if (subtitle.isNotBlank()) {
                append(
                    textShape(
                        id = 3,
                        x = 914400,
                        y = 3700000,
                        cx = SLIDE_CX - 1828800,
                        cy = 900000,
                        paragraphs = listOf(
                            listOf(TextRun(text = subtitle, size = 2000, align = "ctr", color = "595959")),
                        ),
                    )
                )
            }
        }
        return slideXml(body)
    }

    private fun contentSlide(slide: Slide): String {
        val body = buildString {
            append(
                textShape(
                    id = 2,
                    x = 838200,
                    y = 457200,
                    cx = SLIDE_CX - 1676400,
                    cy = 1200000,
                    paragraphs = listOf(
                        listOf(TextRun(text = slide.title, size = 3600, bold = true)),
                    ),
                    autofit = true,
                )
            )
            if (slide.bullets.isNotEmpty()) {
                // 按 MarkdownLite 的规则把 "-" 缩进还原成层级：两个空格一级
                val paragraphs = slide.bullets.mapNotNull { raw ->
                    if (raw.isBlank()) return@mapNotNull null
                    val depth = raw.length - raw.trimStart().length
                    listOf(
                        TextRun(
                            text = MarkdownLite.plain(raw.trim().removePrefix("- ").removePrefix("* ")),
                            size = 2000,
                            bullet = true,
                            level = (depth / 2).coerceIn(0, 4),
                        )
                    )
                }
                append(
                    textShape(
                        id = 3,
                        x = 838200,
                        y = 1600200,
                        cx = SLIDE_CX - 1676400,
                        cy = SLIDE_CY - 2100200,
                        paragraphs = paragraphs,
                    )
                )
            }
        }
        return slideXml(body)
    }

    private data class TextRun(
        val text: String,
        val size: Int,
        val bold: Boolean = false,
        val align: String? = null,
        val bullet: Boolean = false,
        val level: Int = 0,
        val color: String? = null,
    )

    private fun textShape(
        id: Int,
        x: Int,
        y: Int,
        cx: Int,
        cy: Int,
        paragraphs: List<List<TextRun>>,
        autofit: Boolean = false,
    ): String {
        val bodyPr = if (autofit) {
            "<a:bodyPr wrap=\"square\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\"><a:normAutofit/></a:bodyPr>"
        } else {
            "<a:bodyPr wrap=\"square\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\"/>"
        }

        val paragraphsXml = if (paragraphs.isEmpty()) {
            "<a:p><a:endParaRPr lang=\"zh-CN\"/></a:p>"
        } else {
            paragraphs.joinToString("") { runs ->
                val first = runs.firstOrNull() ?: return@joinToString "<a:p><a:endParaRPr lang=\"zh-CN\"/></a:p>"
                val pPr = buildString {
                    append("<a:pPr")
                    if (first.bullet) {
                        val left = 342900 + first.level * 457200
                        append(" marL=\"$left\" indent=\"-342900\"")
                    }
                    if (first.align != null) append(" algn=\"${first.align}\"")
                    append(">")
                    if (first.bullet) {
                        append("<a:buFont typeface=\"Arial\"/><a:buChar char=\"•\"/>")
                    } else {
                        append("<a:buNone/>")
                    }
                    append("</a:pPr>")
                }
                val runsXml = runs.joinToString("") { run ->
                    buildString {
                        append("<a:r><a:rPr lang=\"zh-CN\" altLang=\"en-US\" sz=\"${run.size}\"")
                        if (run.bold) append(" b=\"1\"")
                        if (run.color != null) {
                            append("><a:solidFill><a:srgbClr val=\"${run.color}\"/></a:solidFill></a:rPr>")
                        } else {
                            append("/>")
                        }
                        append("<a:t>").append(DocxWriter.escape(run.text)).append("</a:t></a:r>")
                    }
                }
                "<a:p>$pPr$runsXml</a:p>"
            }
        }

        return "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"TextBox $id\"/>" +
            "<p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>" +
            "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
            "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr>" +
            "<p:txBody>$bodyPr<a:lstStyle/>$paragraphsXml</p:txBody></p:sp>"
    }

    private fun slideXml(shapes: String): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sld xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P"><p:cSld><p:spTree>
        <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
        <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
        $shapes
        </p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>
    """.trimIndent()

    // ---- 包结构 ----

    private fun contentTypes(slideCount: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>")
        append("<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>")
        append("<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>")
        append("<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>")
        append("<Override PartName=\"/ppt/presProps.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presProps+xml\"/>")
        append("<Override PartName=\"/ppt/viewProps.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.viewProps+xml\"/>")
        append("<Override PartName=\"/ppt/tableStyles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.tableStyles+xml\"/>")
        repeat(slideCount) { index ->
            append("<Override PartName=\"/ppt/slides/slide${index + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
        }
        append("</Types>")
    }

    private val rootRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
        </Relationships>
    """.trimIndent()

    private fun presentation(slideCount: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<p:presentation xmlns:a=\"$NS_A\" xmlns:r=\"$NS_R\" xmlns:p=\"$NS_P\">")
        append("<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>")
        append("<p:sldIdLst>")
        repeat(slideCount) { index ->
            append("<p:sldId id=\"${256 + index}\" r:id=\"rId${6 + index}\"/>")
        }
        append("</p:sldIdLst>")
        append("<p:sldSz cx=\"$SLIDE_CX\" cy=\"$SLIDE_CY\"/>")
        append("<p:notesSz cx=\"6858000\" cy=\"9144000\"/>")
        append("</p:presentation>")
    }

    private fun presentationRels(slideCount: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>")
        append("<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"theme/theme1.xml\"/>")
        append("<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/presProps\" Target=\"presProps.xml\"/>")
        append("<Relationship Id=\"rId4\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/viewProps\" Target=\"viewProps.xml\"/>")
        append("<Relationship Id=\"rId5\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/tableStyles\" Target=\"tableStyles.xml\"/>")
        repeat(slideCount) { index ->
            append("<Relationship Id=\"rId${6 + index}\" ")
            append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" ")
            append("Target=\"slides/slide${index + 1}.xml\"/>")
        }
        append("</Relationships>")
    }

    private val slideMaster: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sldMaster xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P"><p:cSld>
        <p:bg><p:bgRef idx="1001"><a:schemeClr val="bg1"/></p:bgRef></p:bg>
        <p:spTree>
        <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
        <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
        </p:spTree></p:cSld>
        <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
        <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
        <p:txStyles>
        <p:titleStyle><a:lvl1pPr><a:defRPr sz="4400" b="1"/></a:lvl1pPr></p:titleStyle>
        <p:bodyStyle><a:lvl1pPr><a:defRPr sz="2000"/></a:lvl1pPr></p:bodyStyle>
        <p:otherStyle><a:lvl1pPr><a:defRPr sz="1800"/></a:lvl1pPr></p:otherStyle>
        </p:txStyles>
        </p:sldMaster>
    """.trimIndent()

    private val slideMasterRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
        <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
        </Relationships>
    """.trimIndent()

    private val slideLayout: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sldLayout xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P" type="blank" preserve="1"><p:cSld name="空白">
        <p:spTree>
        <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
        <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
        </p:spTree></p:cSld>
        <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>
    """.trimIndent()

    private val slideLayoutRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
        </Relationships>
    """.trimIndent()

    private val slideRels: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
        </Relationships>
    """.trimIndent()

    private val presProps: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:presentationPr xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P"/>
    """.trimIndent()

    private val viewProps: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:viewPr xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P"><p:gridSpacing cx="76200" cy="76200"/></p:viewPr>
    """.trimIndent()

    private val tableStyles: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <a:tblStyleLst xmlns:a="$NS_A" def="{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}"/>
    """.trimIndent()

    private val theme: String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <a:theme xmlns:a="$NS_A" name="来信"><a:themeElements>
        <a:clrScheme name="来信">
        <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
        <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
        <a:dk2><a:srgbClr val="3B3838"/></a:dk2>
        <a:lt2><a:srgbClr val="F5F3F0"/></a:lt2>
        <a:accent1><a:srgbClr val="8C6A4A"/></a:accent1>
        <a:accent2><a:srgbClr val="5B7C8D"/></a:accent2>
        <a:accent3><a:srgbClr val="9A8C7A"/></a:accent3>
        <a:accent4><a:srgbClr val="7D6B54"/></a:accent4>
        <a:accent5><a:srgbClr val="6E7F6B"/></a:accent5>
        <a:accent6><a:srgbClr val="B08968"/></a:accent6>
        <a:hlink><a:srgbClr val="0563C1"/></a:hlink>
        <a:folHlink><a:srgbClr val="954F72"/></a:folHlink>
        </a:clrScheme>
        <a:fontScheme name="来信">
        <a:majorFont><a:latin typeface="Calibri Light"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>
        <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont>
        </a:fontScheme>
        <a:fmtScheme name="来信">
        <a:fillStyleLst>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"><a:tint val="50000"/></a:schemeClr></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"><a:shade val="50000"/></a:schemeClr></a:solidFill>
        </a:fillStyleLst>
        <a:lnStyleLst>
        <a:ln w="6350" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln>
        <a:ln w="12700" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln>
        <a:ln w="19050" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln>
        </a:lnStyleLst>
        <a:effectStyleLst>
        <a:effectStyle><a:effectLst/></a:effectStyle>
        <a:effectStyle><a:effectLst/></a:effectStyle>
        <a:effectStyle><a:effectLst/></a:effectStyle>
        </a:effectStyleLst>
        <a:bgFillStyleLst>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"><a:tint val="95000"/></a:schemeClr></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"><a:shade val="95000"/></a:schemeClr></a:solidFill>
        </a:bgFillStyleLst>
        </a:fmtScheme>
        </a:themeElements>
        <a:objectDefaults/>
        <a:extraClrSchemeLst/>
        </a:theme>
    """.trimIndent()
}
