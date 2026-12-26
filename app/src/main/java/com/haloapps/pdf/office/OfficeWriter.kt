package com.haloapps.pdf.office

import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Writes the shared [Doc] model as .docx, .pptx, .xlsx or .txt. Pure JDK. */
object OfficeWriter {

    private const val HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    private const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val EMU_PER_IN = 914400L

    private fun esc(s: String) = Xml.esc(s)
    private fun b(s: String) = s.toByteArray(Charsets.UTF_8)

    private class Rel(val id: String, val type: String, val target: String)

    private fun relsXml(rels: List<Rel>): String = buildString {
        append(HEAD).append("<Relationships xmlns=\"$REL_NS\">")
        for (r in rels) append("<Relationship Id=\"${r.id}\" Type=\"$R_NS/${r.type}\" Target=\"${esc(r.target)}\"/>")
        append("</Relationships>")
    }

    private fun hex(c: String?): String? = c?.uppercase(Locale.US)?.takeIf { it.length == 6 && it.all { ch -> ch in '0'..'9' || ch in 'A'..'F' } }

    // =====================================================================================
    // Word
    // =====================================================================================

    fun docx(doc: Doc, out: File) {
        val media = ArrayList<Pair<String, ByteArray>>()
        val rels = arrayListOf(
            Rel("rIdStyles", "styles", "styles.xml"),
            Rel("rIdNumbering", "numbering", "numbering.xml")
        )
        val pageWTw = (doc.pageW * 1440).roundToInt()
        val pageHTw = (doc.pageH * 1440).roundToInt()
        val marTw = (doc.margin * 1440).roundToInt()
        val textWTw = max(1440, pageWTw - 2 * marTw)
        var picId = 0

        fun runsXml(runs: List<Run>, forcedSize: Float? = null): String = buildString {
            for (r in runs) {
                val rPr = buildString {
                    r.font?.let { append("<w:rFonts w:ascii=\"${esc(it)}\" w:hAnsi=\"${esc(it)}\" w:cs=\"${esc(it)}\"/>") }
                    if (r.bold) append("<w:b/>")
                    if (r.italic) append("<w:i/>")
                    hex(r.color)?.let { append("<w:color w:val=\"$it\"/>") }
                    (forcedSize ?: r.sizePt)?.let { append("<w:sz w:val=\"${(it * 2).roundToInt().coerceIn(2, 3276)}\"/>") }
                    if (r.underline) append("<w:u w:val=\"single\"/>")
                }
                append("<w:r>")
                if (rPr.isNotEmpty()) append("<w:rPr>").append(rPr).append("</w:rPr>")
                val parts = r.text.split('\n')
                parts.forEachIndexed { i, line ->
                    if (i > 0) append("<w:br/>")
                    val tabs = line.split('\t')
                    tabs.forEachIndexed { j, piece ->
                        if (j > 0) append("<w:tab/>")
                        if (piece.isNotEmpty()) append("<w:t xml:space=\"preserve\">").append(esc(piece)).append("</w:t>")
                    }
                }
                append("</w:r>")
            }
        }

        fun paraXml(p: Para, forcedSize: Float? = null): String = buildString {
            append("<w:p>")
            val pPr = buildString {
                if (p.heading in 1..3) append("<w:pStyle w:val=\"Heading${p.heading}\"/>")
                if (p.bullet) append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>")
                when (p.align) {
                    Align.CENTER -> append("<w:jc w:val=\"center\"/>")
                    Align.RIGHT -> append("<w:jc w:val=\"right\"/>")
                    Align.JUSTIFY -> append("<w:jc w:val=\"both\"/>")
                    Align.LEFT -> {}
                }
            }
            if (pPr.isNotEmpty()) append("<w:pPr>").append(pPr).append("</w:pPr>")
            append(runsXml(p.runs, forcedSize))
            append("</w:p>")
        }

        fun pictureXml(pic: Picture, maxWTw: Int): String {
            picId++
            val ext = if (pic.ext == "png") "png" else "jpeg"
            val name = "image$picId.$ext"
            media += "word/media/$name" to pic.bytes
            val rid = "rIdImg$picId"
            rels += Rel(rid, "image", "media/$name")
            val wPx = max(1, pic.widthPx)
            val hPx = max(1, pic.heightPx)
            var cx = wPx * 9525L
            var cy = hPx * 9525L
            val maxCx = maxWTw * 635L // 1 twip = 635 EMU
            val maxCy = (max(1440, pageHTw - 2 * marTw) * 635L * 9) / 10
            val s = min(1.0, min(maxCx.toDouble() / cx, maxCy.toDouble() / cy))
            cx = (cx * s).roundToLong(); cy = (cy * s).roundToLong()
            return "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
                "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$picId\" name=\"Picture $picId\"/>" +
                "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
                "<pic:nvPicPr><pic:cNvPr id=\"$picId\" name=\"$name\"/><pic:cNvPicPr/></pic:nvPicPr>" +
                "<pic:blipFill><a:blip r:embed=\"$rid\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
                "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
                "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
        }

        fun tableXml(t: Table): String = buildString {
            val n = max(1, t.cols)
            val weights = (0 until n).map { i -> t.colWidths?.getOrNull(i)?.takeIf { it > 0 } ?: 1f }
            val total = weights.sum()
            val widths = weights.map { max(200, (textWTw * it / total).roundToInt()) }
            val small = if (n > 8) 7f else if (n > 5) 9f else null
            val border = "w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFBFBF\""
            append("<w:tbl><w:tblPr><w:tblW w:w=\"${widths.sum()}\" w:type=\"dxa\"/><w:tblBorders>")
            for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) append("<w:$side $border/>")
            append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/></w:tblPr><w:tblGrid>")
            widths.forEach { append("<w:gridCol w:w=\"$it\"/>") }
            append("</w:tblGrid>")
            for (row in t.rows) {
                append("<w:tr>")
                for (i in 0 until n) {
                    val c = row.getOrNull(i) ?: Cell(emptyList())
                    append("<w:tc><w:tcPr><w:tcW w:w=\"${widths[i]}\" w:type=\"dxa\"/>")
                    hex(c.fill)?.let { append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$it\"/>") }
                    append("</w:tcPr>")
                    if (c.paras.isEmpty()) append("<w:p/>")
                    else c.paras.forEach { p -> append(paraXml(p.copy(runs = p.runs.map { r -> if (c.bold) r.copy(bold = true) else r }, heading = 0), small)) }
                    append("</w:tc>")
                }
                append("</w:tr>")
            }
            append("</w:tbl><w:p/>")
        }

        val body = StringBuilder()
        doc.sections.forEachIndexed { si, sec ->
            if (si > 0) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            if (sec.kind == SectionKind.SHEET) body.append(paraXml(Para(listOf(Run(sec.name)), heading = 2)))
            for (bl in sec.blocks) {
                when (bl) {
                    is Para -> body.append(paraXml(bl))
                    is Table -> body.append(tableXml(bl))
                    is Picture -> body.append(pictureXml(bl, textWTw))
                    PageBreak -> body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                }
            }
        }
        val landscape = doc.pageW > doc.pageH
        val document = HEAD + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
            "xmlns:r=\"$R_NS\" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
            "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
            "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>" + body +
            "<w:sectPr><w:pgSz w:w=\"$pageWTw\" w:h=\"$pageHTw\"${if (landscape) " w:orient=\"landscape\"" else ""}/>" +
            "<w:pgMar w:top=\"$marTw\" w:right=\"$marTw\" w:bottom=\"$marTw\" w:left=\"$marTw\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>" +
            "</w:body></w:document>"

        val styles = HEAD + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\" w:eastAsia=\"Calibri\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/><w:lang w:val=\"en-US\"/></w:rPr></w:rPrDefault>" +
            "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
            "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>" +
            heading(1, 32) + heading(2, 26) + heading(3, 24) +
            "<w:style w:type=\"paragraph\" w:styleId=\"ListParagraph\"><w:name w:val=\"List Paragraph\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:ind w:left=\"720\"/></w:pPr></w:style>" +
            "<w:style w:type=\"table\" w:default=\"1\" w:styleId=\"TableNormal\"><w:name w:val=\"Normal Table\"/><w:tblPr><w:tblInd w:w=\"0\" w:type=\"dxa\"/><w:tblCellMar><w:top w:w=\"0\" w:type=\"dxa\"/><w:left w:w=\"108\" w:type=\"dxa\"/><w:bottom w:w=\"0\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>" +
            "</w:styles>"

        val numbering = HEAD + "<w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\"hybridMultilevel\"/>" +
            "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"\u2022\"/><w:lvlJc w:val=\"left\"/>" +
            "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\"/></w:rPr></w:lvl></w:abstractNum>" +
            "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>"

        val types = HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
            "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
            "<Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>" +
            "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
            "</Types>"

        val files = arrayListOf(
            "[Content_Types].xml" to b(types),
            "_rels/.rels" to b(HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$R_NS/officeDocument\" Target=\"word/document.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
                "</Relationships>"),
            "docProps/core.xml" to b(coreXml(doc.title)),
            "word/document.xml" to b(document),
            "word/styles.xml" to b(styles),
            "word/numbering.xml" to b(numbering),
            "word/_rels/document.xml.rels" to b(relsXml(rels))
        )
        files += media
        Pkg.write(out, files)
    }

    private fun heading(level: Int, halfPts: Int) =
        "<w:style w:type=\"paragraph\" w:styleId=\"Heading$level\"><w:name w:val=\"heading $level\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
            "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"80\"/><w:outlineLvl w:val=\"${level - 1}\"/></w:pPr>" +
            "<w:rPr><w:b/><w:color w:val=\"1F2A44\"/><w:sz w:val=\"$halfPts\"/></w:rPr></w:style>"

    private fun coreXml(title: String) = HEAD +
        "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
        "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
        "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><dc:title>${esc(title)}</dc:title><dc:creator>Halo PDF</dc:creator></cp:coreProperties>"

    // =====================================================================================
    // PowerPoint
    // =====================================================================================

    private const val P_NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$R_NS\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""

    private class SlideOut(val xml: String, val rels: List<Rel>)

    /** One slide = list of shapes in slide fractions. Built from the section's shapes, or laid out from its blocks. */
    private fun planSlides(doc: Doc): List<Pair<List<Shape>, String?>> {
        val out = ArrayList<Pair<List<Shape>, String?>>()
        for (sec in doc.sections) {
            if (sec.shapes.isNotEmpty()) { out += sec.shapes to sec.background; continue }
            // Lay out flowing content: a new slide at each heading, or when the slide is full.
            var title: Para? = if (sec.kind == SectionKind.SHEET) Para(listOf(Run(sec.name)), 1) else null
            var body = ArrayList<Para>()
            var chars = 0
            fun flush() {
                if (title == null && body.isEmpty()) return
                val shapes = ArrayList<Shape>()
                title?.let { shapes += Shape(0.05f, 0.05f, 0.9f, 0.16f, listOf(it.copy(heading = 1, bullet = false)), isTitle = true) }
                if (body.isNotEmpty()) {
                    val top = if (title != null) 0.24f else 0.07f
                    val size = when { chars > 900 -> 12f; chars > 600 -> 14f; chars > 350 -> 16f; else -> 20f }
                    shapes += Shape(0.06f, top, 0.88f, 0.92f - top, body.map { p -> p.copy(runs = p.runs.map { it.copy(sizePt = size) }) })
                }
                out += shapes to null
                title = null; body = ArrayList(); chars = 0
            }
            for (bl in sec.blocks) {
                when (bl) {
                    is Para -> {
                        if (bl.heading in 1..2 && bl.text.isNotBlank()) { flush(); title = bl; continue }
                        if (bl.text.isBlank()) continue
                        if (chars + bl.text.length > 1100 || body.size >= 14) { val t = title; flush(); title = t?.let { it.copy(runs = listOf(Run(it.text + " (cont.)"))) } }
                        body += if (bl.heading > 0) bl.copy(runs = bl.runs.map { it.copy(bold = true) }, heading = 0) else bl
                        chars += bl.text.length
                    }
                    is Table -> {
                        val t = title
                        if (body.isNotEmpty()) flush() else title = null
                        val chunk = 12
                        val cols = min(10, bl.cols)
                        var i = 0
                        while (i < bl.rows.size) {
                            val rows = bl.rows.subList(i, min(bl.rows.size, i + chunk)).map { it.take(cols) }
                            val shapes = ArrayList<Shape>()
                            val top = if (t != null) 0.24f else 0.06f
                            t?.let { shapes += Shape(0.05f, 0.05f, 0.9f, 0.16f, listOf(it.copy(heading = 1)), isTitle = true) }
                            shapes += Shape(0.05f, top, 0.9f, min(0.9f - top, 0.06f * rows.size), table = Table(rows, bl.colWidths?.take(cols)))
                            out += shapes to null
                            i += chunk
                        }
                    }
                    is Picture -> {
                        val t = title
                        if (body.isNotEmpty()) flush() else title = null
                        val onlyPicture = sec.blocks.size == 1 && t == null
                        val top = if (t != null) 0.24f else if (onlyPicture) 0f else 0.05f
                        val availW = if (onlyPicture) 1f else 0.9f
                        val availH = if (onlyPicture) 1f else 0.95f - top
                        val slideAspect = doc.slideW / doc.slideH
                        val picAspect = max(1, bl.widthPx).toFloat() / max(1, bl.heightPx)
                        var w = availW
                        var h = w * slideAspect / picAspect
                        if (h > availH) { h = availH; w = h * picAspect / slideAspect }
                        val shapes = ArrayList<Shape>()
                        t?.let { shapes += Shape(0.05f, 0.05f, 0.9f, 0.16f, listOf(it.copy(heading = 1)), isTitle = true) }
                        shapes += Shape((1f - w) / 2f, top + (availH - h) / 2f, w, h, picture = bl)
                        out += shapes to null
                    }
                    PageBreak -> {}
                }
            }
            flush()
        }
        if (out.isEmpty()) out += listOf(Shape(0.05f, 0.4f, 0.9f, 0.2f, listOf(Para(listOf(Run(doc.title.ifBlank { " " })), 1, Align.CENTER)), isTitle = true)) to null
        return out
    }

    fun pptx(doc: Doc, out: File) {
        val cx = (doc.slideW * EMU_PER_IN).roundToLong().coerceIn(914400L, 51206400L)
        val cy = (doc.slideH * EMU_PER_IN).roundToLong().coerceIn(914400L, 51206400L)
        val plans = planSlides(doc)
        val files = ArrayList<Pair<String, ByteArray>>()
        var imageNo = 0

        plans.forEachIndexed { si, (shapes, bg) ->
            val rels = arrayListOf(Rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"))
            var id = 2
            val tree = StringBuilder()
            for (s in shapes) {
                val x = (s.x * cx).roundToLong().coerceAtLeast(0)
                val y = (s.y * cy).roundToLong().coerceAtLeast(0)
                val w = (s.w * cx).roundToLong().coerceAtLeast(12700)
                val h = (s.h * cy).roundToLong().coerceAtLeast(12700)
                val xfrm = "<a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm>"
                val sid = id++
                when {
                    s.picture != null -> {
                        imageNo++
                        val ext = if (s.picture.ext == "png") "png" else "jpeg"
                        val name = "image$imageNo.$ext"
                        files += "ppt/media/$name" to s.picture.bytes
                        val rid = "rId${rels.size + 1}"
                        rels += Rel(rid, "image", "../media/$name")
                        tree.append("<p:pic><p:nvPicPr><p:cNvPr id=\"$sid\" name=\"Picture $sid\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>")
                        tree.append("<p:blipFill><a:blip r:embed=\"$rid\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>")
                        tree.append("<p:spPr>$xfrm<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
                    }
                    s.table != null -> tree.append(pptTable(s.table, sid, xfrm.replace("a:xfrm", "p:xfrm"), w))
                    else -> {
                        tree.append("<p:sp><p:nvSpPr><p:cNvPr id=\"$sid\" name=\"${if (s.isTitle) "Title" else "Text"} $sid\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>")
                        tree.append("<p:spPr>$xfrm<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>")
                        tree.append(hex(s.fill)?.let { "<a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill>" } ?: "<a:noFill/>")
                        tree.append("</p:spPr><p:txBody><a:bodyPr wrap=\"square\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\"${if (s.isTitle) " anchor=\"ctr\"" else ""}><a:normAutofit/></a:bodyPr><a:lstStyle/>")
                        val paras = s.paras.ifEmpty { listOf(Para(emptyList())) }
                        for (p in paras) tree.append(pptPara(p, if (s.isTitle) 32f else 18f))
                        tree.append("</p:txBody></p:sp>")
                    }
                }
            }
            val bgXml = hex(bg)?.let { "<p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>" } ?: ""
            val xml = HEAD + "<p:sld $P_NS><p:cSld>$bgXml<p:spTree>" + GROUP_HEADER + tree +
                "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
            files += "ppt/slides/slide${si + 1}.xml" to b(xml)
            files += "ppt/slides/_rels/slide${si + 1}.xml.rels" to b(relsXml(rels))
        }

        val n = plans.size
        val presRels = ArrayList<Rel>()
        presRels += Rel("rId1", "slideMaster", "slideMasters/slideMaster1.xml")
        presRels += Rel("rId2", "theme", "theme/theme1.xml")
        presRels += Rel("rId3", "presProps", "presProps.xml")
        presRels += Rel("rId4", "viewProps", "viewProps.xml")
        presRels += Rel("rId5", "tableStyles", "tableStyles.xml")
        for (i in 1..n) presRels += Rel("rId${i + 10}", "slide", "slides/slide$i.xml")

        val pres = HEAD + "<p:presentation $P_NS saveSubsetFonts=\"1\"><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>" +
            "<p:sldIdLst>" + (1..n).joinToString("") { "<p:sldId id=\"${255 + it}\" r:id=\"rId${it + 10}\"/>" } + "</p:sldIdLst>" +
            "<p:sldSz cx=\"$cx\" cy=\"$cy\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>"

        val master = HEAD + "<p:sldMaster $P_NS><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg><p:spTree>" + GROUP_HEADER + "</p:spTree></p:cSld>" +
            "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>" +
            "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>"
        val layout = HEAD + "<p:sldLayout $P_NS type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\"><p:spTree>" + GROUP_HEADER +
            "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"

        val types = HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
            "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>" +
            "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>" +
            "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>" +
            "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>" +
            "<Override PartName=\"/ppt/presProps.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presProps+xml\"/>" +
            "<Override PartName=\"/ppt/viewProps.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.viewProps+xml\"/>" +
            "<Override PartName=\"/ppt/tableStyles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.tableStyles+xml\"/>" +
            "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
            (1..n).joinToString("") { "<Override PartName=\"/ppt/slides/slide$it.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>" } +
            "</Types>"

        val all = arrayListOf(
            "[Content_Types].xml" to b(types),
            "_rels/.rels" to b(HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$R_NS/officeDocument\" Target=\"ppt/presentation.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
                "</Relationships>"),
            "docProps/core.xml" to b(coreXml(doc.title)),
            "ppt/presentation.xml" to b(pres),
            "ppt/_rels/presentation.xml.rels" to b(relsXml(presRels)),
            "ppt/presProps.xml" to b(HEAD + "<p:presentationPr $P_NS/>"),
            "ppt/viewProps.xml" to b(HEAD + "<p:viewPr $P_NS/>"),
            "ppt/tableStyles.xml" to b(HEAD + "<a:tblStyleLst xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" def=\"{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}\"/>"),
            "ppt/slideMasters/slideMaster1.xml" to b(master),
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to b(relsXml(listOf(Rel("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"), Rel("rId2", "theme", "../theme/theme1.xml")))),
            "ppt/slideLayouts/slideLayout1.xml" to b(layout),
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to b(relsXml(listOf(Rel("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")))),
            "ppt/theme/theme1.xml" to b(THEME)
        )
        all += files
        Pkg.write(out, all)
    }

    private const val GROUP_HEADER = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"

    private fun pptRun(r: Run, defaultSize: Float, bold: Boolean = false): String = buildString {
        val size = ((r.sizePt ?: defaultSize) * 100).roundToInt().coerceIn(100, 400000)
        append("<a:rPr lang=\"en-US\" sz=\"$size\"")
        if (r.bold || bold) append(" b=\"1\"")
        if (r.italic) append(" i=\"1\"")
        if (r.underline) append(" u=\"sng\"")
        append(" dirty=\"0\">")
        hex(r.color)?.let { append("<a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill>") }
        r.font?.let { append("<a:latin typeface=\"${esc(it)}\"/>") }
        append("</a:rPr>")
    }

    private fun pptPara(p: Para, defaultSize: Float, bold: Boolean = false): String = buildString {
        append("<a:p>")
        val algn = when (p.align) { Align.CENTER -> " algn=\"ctr\""; Align.RIGHT -> " algn=\"r\""; Align.JUSTIFY -> " algn=\"just\""; Align.LEFT -> "" }
        if (p.bullet) append("<a:pPr marL=\"285750\" indent=\"-285750\"$algn><a:buFont typeface=\"Arial\"/><a:buChar char=\"\u2022\"/></a:pPr>")
        else append("<a:pPr$algn><a:buNone/></a:pPr>")
        for (r in p.runs) {
            val lines = r.text.split('\n')
            lines.forEachIndexed { i, line ->
                if (i > 0) append("<a:br>").append(pptRun(r, defaultSize, bold)).append("</a:br>")
                if (line.isNotEmpty()) {
                    append("<a:r>").append(pptRun(r, defaultSize, bold)).append("<a:t>").append(esc(line.replace('\t', ' '))).append("</a:t></a:r>")
                }
            }
        }
        val endSize = ((p.runs.firstOrNull()?.sizePt ?: defaultSize) * 100).roundToInt().coerceIn(100, 400000)
        append("<a:endParaRPr lang=\"en-US\" sz=\"$endSize\" dirty=\"0\"/></a:p>")
    }

    private fun pptTable(t: Table, id: Int, xfrm: String, widthEmu: Long): String = buildString {
        val n = max(1, t.cols)
        val weights = (0 until n).map { t.colWidths?.getOrNull(it)?.takeIf { w -> w > 0 } ?: 1f }
        val total = weights.sum()
        val widths = weights.map { (widthEmu * it / total).roundToLong().coerceAtLeast(12700) }
        val size = if (n > 6) 10f else 12f
        append("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"$id\" name=\"Table $id\"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>")
        append(xfrm)
        append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr firstRow=\"1\"/><a:tblGrid>")
        widths.forEach { append("<a:gridCol w=\"$it\"/>") }
        append("</a:tblGrid>")
        val line = "w=\"6350\"><a:solidFill><a:srgbClr val=\"BFBFBF\"/></a:solidFill>"
        for (row in t.rows) {
            append("<a:tr h=\"304800\">")
            for (i in 0 until n) {
                val c = row.getOrNull(i) ?: Cell(emptyList())
                append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>")
                val paras = c.paras.ifEmpty { listOf(Para(emptyList())) }
                for (p in paras) append(pptPara(p.copy(bullet = false), size, c.bold))
                append("</a:txBody><a:tcPr><a:lnL $line</a:lnL><a:lnR $line</a:lnR><a:lnT $line</a:lnT><a:lnB $line</a:lnB>")
                append(hex(c.fill)?.let { "<a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill>" } ?: "<a:noFill/>")
                append("</a:tcPr></a:tc>")
            }
            append("</a:tr>")
        }
        append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>")
    }

    private val THEME: String = HEAD + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Office Theme\"><a:themeElements>" +
        "<a:clrScheme name=\"Office\"><a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1>" +
        "<a:dk2><a:srgbClr val=\"44546A\"/></a:dk2><a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2>" +
        "<a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1><a:accent2><a:srgbClr val=\"ED7D31\"/></a:accent2><a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3>" +
        "<a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4><a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5><a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6>" +
        "<a:hlink><a:srgbClr val=\"0563C1\"/></a:hlink><a:folHlink><a:srgbClr val=\"954F72\"/></a:folHlink></a:clrScheme>" +
        "<a:fontScheme name=\"Office\"><a:majorFont><a:latin typeface=\"Calibri Light\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont>" +
        "<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme>" +
        "<a:fmtScheme name=\"Office\"><a:fillStyleLst>" + "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>".repeat(3) + "</a:fillStyleLst>" +
        "<a:lnStyleLst>" + "<a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln>".repeat(3) + "</a:lnStyleLst>" +
        "<a:effectStyleLst>" + "<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3) + "</a:effectStyleLst>" +
        "<a:bgFillStyleLst>" + "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>".repeat(3) + "</a:bgFillStyleLst></a:fmtScheme>" +
        "</a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"

    // =====================================================================================
    // Excel
    // =====================================================================================

    private val NUMBER = Regex("^-?(0|[1-9][0-9]{0,14})(\\.[0-9]{1,10})?$")

    fun xlsx(doc: Doc, out: File) {
        class Sheet(val name: String, val rows: List<List<Cell>>, val widths: List<Float>?)
        val sheets = ArrayList<Sheet>()
        val used = HashSet<String>()
        fun sheetName(raw: String): String {
            var base = raw.replace(Regex("[\\[\\]:*?/\\\\]"), " ").trim().ifBlank { "Sheet" }.take(28)
            if (base.startsWith("'")) base = base.drop(1)
            var name = base
            var i = 2
            while (!used.add(name.lowercase(Locale.US))) { name = "${base.take(25)} ($i)"; i++ }
            return name
        }
        for (sec in doc.sections) {
            val rows = ArrayList<List<Cell>>()
            var widths: List<Float>? = null
            for (bl in sec.blocks) {
                when (bl) {
                    is Table -> {
                        if (rows.isNotEmpty()) rows += emptyList<Cell>()
                        rows.addAll(bl.rows)
                        if (widths == null) widths = bl.colWidths?.takeIf { sec.kind == SectionKind.SHEET }
                    }
                    is Para -> if (bl.text.isNotBlank()) rows += listOf(Cell.of(bl.text, bold = bl.heading > 0 || bl.runs.all { it.bold }))
                    else -> {}
                }
            }
            if (rows.isEmpty() && sec.kind != SectionKind.SHEET && doc.sections.size > 1) continue
            sheets += Sheet(sheetName(sec.name), rows, widths)
        }
        if (sheets.isEmpty()) sheets += Sheet("Sheet1", emptyList(), null)

        val files = ArrayList<Pair<String, ByteArray>>()
        sheets.forEachIndexed { si, sh ->
            val cols = sh.rows.maxOfOrNull { it.size } ?: 0
            val sb = StringBuilder(HEAD)
            sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$R_NS\">")
            if (cols > 0) {
                sb.append("<cols>")
                for (c in 0 until cols) {
                    val w = sh.widths?.getOrNull(c) ?: run {
                        val longest = sh.rows.maxOfOrNull { r -> r.getOrNull(c)?.text?.lines()?.maxOfOrNull { it.length } ?: 0 } ?: 0
                        (longest + 2).coerceIn(8, 60).toFloat()
                    }
                    sb.append("<col min=\"${c + 1}\" max=\"${c + 1}\" width=\"${String.format(Locale.US, "%.2f", w)}\" customWidth=\"1\"/>")
                }
                sb.append("</cols>")
            }
            sb.append("<sheetData>")
            sh.rows.forEachIndexed { ri, row ->
                if (row.isEmpty()) return@forEachIndexed
                sb.append("<row r=\"${ri + 1}\">")
                row.forEachIndexed { ci, cell ->
                    val text = cell.text.take(32767)
                    if (text.isEmpty()) return@forEachIndexed
                    val ref = colName(ci) + (ri + 1)
                    val style = if (cell.bold || cell.paras.any { p -> p.runs.isNotEmpty() && p.runs.all { it.bold } }) " s=\"1\"" else ""
                    if (NUMBER.matches(text.trim())) sb.append("<c r=\"$ref\"$style><v>${text.trim()}</v></c>")
                    else sb.append("<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(text)}</t></is></c>")
                }
                sb.append("</row>")
            }
            sb.append("</sheetData></worksheet>")
            files += "xl/worksheets/sheet${si + 1}.xml" to b(sb.toString())
        }

        val wb = HEAD + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$R_NS\"><sheets>" +
            sheets.mapIndexed { i, s -> "<sheet name=\"${esc(s.name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" }.joinToString("") +
            "</sheets></workbook>"
        val wbRels = sheets.indices.map { Rel("rId${it + 1}", "worksheet", "worksheets/sheet${it + 1}.xml") } +
            Rel("rId${sheets.size + 1}", "styles", "styles.xml")
        val styles = HEAD + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font></fonts>" +
            "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
            "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
        val types = HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
            "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
            sheets.indices.joinToString("") { "<Override PartName=\"/xl/worksheets/sheet${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" } +
            "</Types>"

        val all = arrayListOf(
            "[Content_Types].xml" to b(types),
            "_rels/.rels" to b(HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$R_NS/officeDocument\" Target=\"xl/workbook.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
                "</Relationships>"),
            "docProps/core.xml" to b(coreXml(doc.title)),
            "xl/workbook.xml" to b(wb),
            "xl/_rels/workbook.xml.rels" to b(relsXml(wbRels)),
            "xl/styles.xml" to b(styles)
        )
        all += files
        Pkg.write(out, all)
    }

    fun colName(i: Int): String {
        var n = i + 1
        val sb = StringBuilder()
        while (n > 0) { val r = (n - 1) % 26; sb.insert(0, ('A' + r)); n = (n - 1) / 26 }
        return sb.toString()
    }

    // =====================================================================================
    // Text
    // =====================================================================================

    fun txt(doc: Doc, out: File) {
        val sb = StringBuilder()
        doc.sections.forEachIndexed { i, sec ->
            if (i > 0) sb.append("\n\n")
            if (sec.kind != SectionKind.PAGE || doc.sections.size > 1) sb.append("=== ").append(sec.name).append(" ===\n\n")
            for (bl in sec.blocks) {
                when (bl) {
                    is Para -> sb.append(if (bl.bullet) "• " else "").append(bl.text).append('\n')
                    is Table -> { bl.rows.forEach { r -> sb.append(r.joinToString("\t") { it.text.replace('\n', ' ') }).append('\n') }; sb.append('\n') }
                    is Picture -> sb.append("[picture]\n")
                    PageBreak -> sb.append("\n")
                }
            }
        }
        out.writeText(sb.toString())
    }
}
