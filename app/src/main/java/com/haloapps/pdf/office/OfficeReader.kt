package com.haloapps.pdf.office

import org.w3c.dom.Element
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

/** Reads .docx, .pptx, .xlsx and .txt into the shared [Doc] model. */
object OfficeReader {

    // =====================================================================================
    // Word (.docx)
    // =====================================================================================

    fun docx(f: File): Doc {
        val pkg = Pkg.read(f)
        val main = "word/document.xml"
        val doc = pkg.xml(main) ?: throw IllegalArgumentException("This isn't a Word .docx file")
        val rels = pkg.rels(main)
        val headingOf = docxHeadingStyles(pkg)
        val body = Xml.kid(doc.documentElement, "body") ?: throw IllegalArgumentException("Empty Word file")

        val blocks = ArrayList<Block>()
        for (el in Xml.kids(body)) {
            when (Xml.local(el)) {
                "p" -> blocks += docxParagraph(el, pkg, rels, headingOf)
                "tbl" -> blocks += docxTable(el, pkg, rels, headingOf)
                "sdt" -> Xml.kid(el, "sdtContent")?.let { c ->
                    for (inner in Xml.kids(c)) {
                        if (Xml.local(inner) == "p") blocks += docxParagraph(inner, pkg, rels, headingOf)
                        if (Xml.local(inner) == "tbl") blocks += docxTable(inner, pkg, rels, headingOf)
                    }
                }
            }
        }
        // Page size and margins (twips → inches)
        val sect = Xml.kid(body, "sectPr")
        val pgSz = Xml.kid(sect, "pgSz")
        val pgMar = Xml.kid(sect, "pgMar")
        val w = Xml.attr(pgSz, "w")?.toFloatOrNull()?.div(1440f) ?: 8.5f
        val h = Xml.attr(pgSz, "h")?.toFloatOrNull()?.div(1440f) ?: 11f
        val m = Xml.attr(pgMar, "left")?.toFloatOrNull()?.div(1440f) ?: 1f
        return Doc(listOf(Section(SectionKind.PAGE, f.nameWithoutExtension, blocks)), f.nameWithoutExtension, w, h, m.coerceIn(0.2f, 2f))
    }

    private fun docxHeadingStyles(pkg: Pkg): Map<String, Int> {
        val map = HashMap<String, Int>()
        val styles = pkg.xml("word/styles.xml") ?: return map
        for (s in Xml.kids(styles.documentElement, "style")) {
            val id = Xml.attr(s, "styleId") ?: continue
            val name = Xml.attr(Xml.kid(s, "name"), "val")?.lowercase(Locale.US) ?: id.lowercase(Locale.US)
            val level = when {
                name == "title" -> 1
                name.startsWith("heading ") -> name.removePrefix("heading ").trim().toIntOrNull()
                else -> Xml.attr(Xml.path(s, "pPr", "outlineLvl"), "val")?.toIntOrNull()?.plus(1)
            }
            if (level != null && level in 1..9) map[id] = level.coerceAtMost(3)
        }
        return map
    }

    private fun docxParagraph(p: Element, pkg: Pkg, rels: Map<String, String>, headingOf: Map<String, Int>): List<Block> {
        val out = ArrayList<Block>()
        val pPr = Xml.kid(p, "pPr")
        val style = Xml.attr(Xml.kid(pPr, "pStyle"), "val")
        val heading = style?.let { headingOf[it] } ?: 0
        val align = when (Xml.attr(Xml.kid(pPr, "jc"), "val")) {
            "center" -> Align.CENTER
            "right", "end" -> Align.RIGHT
            "both", "distribute" -> Align.JUSTIFY
            else -> Align.LEFT
        }
        val bullet = Xml.kid(pPr, "numPr") != null || (style?.lowercase(Locale.US)?.contains("list") == true)
        val runs = ArrayList<Run>()
        var pageBreak = false
        val pictures = ArrayList<Picture>()
        for (r in Xml.desc(p, "r")) {
            if (isInside(r, "del", p)) continue
            val rPr = Xml.kid(r, "rPr")
            val base = Run(
                text = "",
                bold = onOff(Xml.kid(rPr, "b")),
                italic = onOff(Xml.kid(rPr, "i")),
                underline = Xml.kid(rPr, "u")?.let { Xml.attr(it, "val") != "none" } ?: false,
                sizePt = Xml.attr(Xml.kid(rPr, "sz"), "val")?.toFloatOrNull()?.div(2f),
                color = Xml.attr(Xml.kid(rPr, "color"), "val")?.takeIf { it.length == 6 && it != "auto" },
                font = Xml.attr(Xml.kid(rPr, "rFonts"), "ascii") ?: Xml.attr(Xml.kid(rPr, "rFonts"), "hAnsi")
            )
            val sb = StringBuilder()
            for (c in Xml.kids(r)) {
                when (Xml.local(c)) {
                    "t" -> sb.append(c.textContent)
                    "tab" -> sb.append('\t')
                    "br", "cr" -> if (Xml.attr(c, "type") == "page") pageBreak = true else sb.append('\n')
                    "noBreakHyphen" -> sb.append('-')
                    "sym" -> sb.append(Xml.attr(c, "char")?.toIntOrNull(16)?.let { Char(it) } ?: ' ')
                    "drawing", "pict", "object" -> {
                        for (blip in Xml.desc(c, "blip") + Xml.desc(c, "imagedata")) {
                            val id = Xml.rel(blip, "embed") ?: Xml.rel(blip, "id") ?: continue
                            val bytes = rels[id]?.let { pkg[it] } ?: continue
                            val pic = ImageInfo.picture(bytes)
                            if (pic.widthPx > 0 && pic.ext != "gif") pictures += pic
                        }
                    }
                }
            }
            if (sb.isNotEmpty()) runs += base.copy(text = sb.toString())
        }
        val para = Para(mergeRuns(runs), heading, align, bullet && heading == 0)
        if (para.runs.isNotEmpty() || pictures.isEmpty()) out += para
        out += pictures
        if (pageBreak) out += PageBreak
        return out
    }

    private fun isInside(e: Element, name: String, stop: Element): Boolean {
        var n = e.parentNode
        while (n != null && n != stop) {
            if (n is Element && Xml.local(n) == name) return true
            n = n.parentNode
        }
        return false
    }

    private fun onOff(e: Element?): Boolean {
        if (e == null) return false
        val v = Xml.attr(e, "val") ?: return true
        return v != "0" && v != "false" && v != "off"
    }

    private fun docxTable(t: Element, pkg: Pkg, rels: Map<String, String>, headingOf: Map<String, Int>): Table {
        val rows = ArrayList<List<Cell>>()
        for (tr in Xml.kids(t, "tr")) {
            val cells = ArrayList<Cell>()
            for (tc in Xml.kids(tr, "tc")) {
                val paras = ArrayList<Para>()
                for (el in Xml.kids(tc)) {
                    if (Xml.local(el) == "p") docxParagraph(el, pkg, rels, headingOf).filterIsInstance<Para>().forEach { paras += it }
                    if (Xml.local(el) == "tbl") {
                        // nested table: flatten to text lines
                        docxTable(el, pkg, rels, headingOf).rows.forEach { r ->
                            paras += Para(listOf(Run(r.joinToString("  |  ") { it.text })))
                        }
                    }
                }
                val fill = Xml.attr(Xml.path(tc, "tcPr", "shd"), "fill")?.takeIf { it.length == 6 && it != "auto" }
                val span = Xml.attr(Xml.path(tc, "tcPr", "gridSpan"), "val")?.toIntOrNull() ?: 1
                cells += Cell(paras, fill)
                repeat(span - 1) { cells += Cell(emptyList(), fill) }
            }
            rows += cells
        }
        val grid = Xml.kids(Xml.kid(t, "tblGrid"), "gridCol").mapNotNull { Xml.attr(it, "w")?.toFloatOrNull() }
        return Table(rows, grid.takeIf { it.isNotEmpty() })
    }

    // =====================================================================================
    // PowerPoint (.pptx)
    // =====================================================================================

    private class Box(val x: Long, val y: Long, val w: Long, val h: Long)

    fun pptx(f: File): Doc {
        val pkg = Pkg.read(f)
        val presPath = "ppt/presentation.xml"
        val pres = pkg.xml(presPath) ?: throw IllegalArgumentException("This isn't a PowerPoint .pptx file")
        val sz = Xml.kid(pres.documentElement, "sldSz")
        val cx = Xml.attr(sz, "cx")?.toLongOrNull() ?: 12192000L
        val cy = Xml.attr(sz, "cy")?.toLongOrNull() ?: 6858000L
        val presRels = pkg.rels(presPath)
        val slidePaths = Xml.kids(Xml.kid(pres.documentElement, "sldIdLst"), "sldId").mapNotNull { presRels[Xml.rel(it)] }

        val sections = ArrayList<Section>()
        slidePaths.forEachIndexed { index, path ->
            val slide = pkg.xml(path) ?: return@forEachIndexed
            val rels = pkg.rels(path)
            // placeholder positions from layout and master
            val layoutPath = rels.values.firstOrNull { it.contains("slideLayout") }
            val masterPath = layoutPath?.let { lp -> pkg.rels(lp).values.firstOrNull { it.contains("slideMaster") } }
            val phPos = HashMap<String, Box>()
            masterPath?.let { placeholderBoxes(pkg, it, phPos) }
            layoutPath?.let { placeholderBoxes(pkg, it, phPos) }

            val shapes = ArrayList<Shape>()
            val tree = Xml.path(slide.documentElement, "cSld", "spTree")
            collectShapes(tree, pkg, rels, phPos, cx, cy, Transform.IDENTITY, shapes)

            val bg = Xml.attr(Xml.path(slide.documentElement, "cSld", "bg", "bgPr", "solidFill", "srgbClr"), "val")

            // Reading order for text formats: top to bottom, then left to right.
            val ordered = shapes.sortedWith(compareBy({ (it.y * 20).toInt() }, { it.x }))
            val blocks = ArrayList<Block>()
            for (s in ordered) {
                if (s.isTitle) s.paras.forEach { blocks += it.copy(heading = 2, bullet = false) }
                else blocks += s.paras
                s.table?.let { blocks += it }
                s.picture?.let { blocks += it }
            }
            val title = ordered.firstOrNull { it.isTitle }?.paras?.joinToString(" ") { it.text }?.trim()
            sections += Section(SectionKind.SLIDE, title?.takeIf { it.isNotEmpty() } ?: "Slide ${index + 1}", blocks, shapes, bg)
        }
        return Doc(sections, f.nameWithoutExtension, slideW = cx / 914400f, slideH = cy / 914400f)
    }

    private class Transform(val offX: Double, val offY: Double, val sx: Double, val sy: Double) {
        fun apply(b: Box) = Box((offX + b.x * sx).roundToLong(), (offY + b.y * sy).roundToLong(), (b.w * sx).roundToLong(), (b.h * sy).roundToLong())

        companion object {
            val IDENTITY = Transform(0.0, 0.0, 1.0, 1.0)
        }
    }

    private fun xfrmBox(xfrm: Element?): Box? {
        val off = Xml.kid(xfrm, "off") ?: return null
        val ext = Xml.kid(xfrm, "ext") ?: return null
        return Box(
            Xml.attr(off, "x")?.toLongOrNull() ?: 0, Xml.attr(off, "y")?.toLongOrNull() ?: 0,
            Xml.attr(ext, "cx")?.toLongOrNull() ?: 0, Xml.attr(ext, "cy")?.toLongOrNull() ?: 0
        )
    }

    private fun phKey(sp: Element): List<String> {
        val ph = Xml.desc(sp, "ph").firstOrNull() ?: return emptyList()
        val type = Xml.attr(ph, "type") ?: "body"
        val idx = Xml.attr(ph, "idx")
        val keys = ArrayList<String>()
        if (idx != null) keys += "idx:$idx"
        keys += "type:$type"
        if (type == "ctrTitle") keys += "type:title"
        if (type == "subTitle") keys += "type:body"
        return keys
    }

    private fun placeholderBoxes(pkg: Pkg, path: String, into: HashMap<String, Box>) {
        val d = pkg.xml(path) ?: return
        for (sp in Xml.desc(d.documentElement, "sp")) {
            val box = xfrmBox(Xml.path(sp, "spPr", "xfrm")) ?: continue
            for (k in phKey(sp)) into[k] = box
        }
    }

    private fun collectShapes(
        tree: Element?, pkg: Pkg, rels: Map<String, String>, ph: Map<String, Box>,
        cx: Long, cy: Long, tf: Transform, out: MutableList<Shape>
    ) {
        for (el in Xml.kids(tree)) {
            when (Xml.local(el)) {
                "sp" -> {
                    val keys = phKey(el)
                    val type = keys.firstOrNull { it.startsWith("type:") }?.removePrefix("type:")
                    val isTitle = type == "title" || type == "ctrTitle"
                    val raw = xfrmBox(Xml.path(el, "spPr", "xfrm"))
                        ?: keys.firstNotNullOfOrNull { ph[it] }
                        ?: if (isTitle) Box(cx / 20, cy / 25, cx * 9 / 10, cy / 6) else Box(cx / 20, cy / 4, cx * 9 / 10, cy * 2 / 3)
                    val box = tf.apply(raw)
                    var paras = pptxParas(Xml.kid(el, "txBody"), isTitle, keys.isNotEmpty() && !isTitle && type != "subTitle")
                    // Title-slide placeholders are centred by the layout unless the text says otherwise.
                    if (type == "ctrTitle" || type == "subTitle") {
                        val explicit = Xml.desc(el, "pPr").any { Xml.attr(it, "algn") != null }
                        if (!explicit) paras = paras.map { it.copy(align = Align.CENTER) }
                    }
                    val fill = Xml.attr(Xml.path(el, "spPr", "solidFill", "srgbClr"), "val")
                    if (paras.any { it.text.isNotBlank() } || fill != null) {
                        out += Shape(box.x.toFloat() / cx, box.y.toFloat() / cy, box.w.toFloat() / cx, box.h.toFloat() / cy, paras, fill = fill, isTitle = isTitle)
                    }
                }
                "pic" -> {
                    val blip = Xml.desc(el, "blip").firstOrNull()
                    val id = Xml.rel(blip, "embed")
                    val bytes = id?.let { rels[it] }?.let { pkg[it] }
                    val raw = xfrmBox(Xml.path(el, "spPr", "xfrm"))
                    if (bytes != null && raw != null) {
                        val pic = ImageInfo.picture(bytes)
                        if (pic.widthPx > 0 && pic.ext != "gif") {
                            val b = tf.apply(raw)
                            out += Shape(b.x.toFloat() / cx, b.y.toFloat() / cy, b.w.toFloat() / cx, b.h.toFloat() / cy, picture = pic)
                        }
                    }
                }
                "graphicFrame" -> {
                    val tbl = Xml.desc(el, "tbl").firstOrNull()
                    val raw = xfrmBox(Xml.kid(el, "xfrm"))
                    if (tbl != null && raw != null) {
                        val rows = Xml.kids(tbl, "tr").map { tr ->
                            Xml.kids(tr, "tc").map { tc ->
                                val fill = Xml.attr(Xml.path(tc, "tcPr", "solidFill", "srgbClr"), "val")
                                Cell(pptxParas(Xml.kid(tc, "txBody"), false, false), fill)
                            }
                        }
                        val widths = Xml.kids(Xml.kid(tbl, "tblGrid"), "gridCol").mapNotNull { Xml.attr(it, "w")?.toFloatOrNull() }
                        val b = tf.apply(raw)
                        out += Shape(b.x.toFloat() / cx, b.y.toFloat() / cy, b.w.toFloat() / cx, b.h.toFloat() / cy, table = Table(rows, widths.takeIf { it.isNotEmpty() }))
                    }
                }
                "grpSp" -> {
                    val x = Xml.path(el, "grpSpPr", "xfrm")
                    val outer = xfrmBox(x)
                    val chOff = Xml.kid(x, "chOff")
                    val chExt = Xml.kid(x, "chExt")
                    val child = if (outer != null && chOff != null && chExt != null) {
                        val ox = Xml.attr(chOff, "x")?.toDoubleOrNull() ?: 0.0
                        val oy = Xml.attr(chOff, "y")?.toDoubleOrNull() ?: 0.0
                        val ex = max(1.0, Xml.attr(chExt, "cx")?.toDoubleOrNull() ?: 1.0)
                        val ey = max(1.0, Xml.attr(chExt, "cy")?.toDoubleOrNull() ?: 1.0)
                        val sx = outer.w / ex
                        val sy = outer.h / ey
                        // child point p → outer.off + (p - chOff) * s, then the parent transform
                        val local = Transform(outer.x - ox * sx, outer.y - oy * sy, sx, sy)
                        Transform(tf.offX + local.offX * tf.sx, tf.offY + local.offY * tf.sy, local.sx * tf.sx, local.sy * tf.sy)
                    } else tf
                    collectShapes(el, pkg, rels, ph, cx, cy, child, out)
                }
            }
        }
    }

    private fun pptxParas(txBody: Element?, isTitle: Boolean, bulletsByDefault: Boolean): List<Para> {
        if (txBody == null) return emptyList()
        val out = ArrayList<Para>()
        for (p in Xml.kids(txBody, "p")) {
            val pPr = Xml.kid(p, "pPr")
            val align = when (Xml.attr(pPr, "algn")) {
                "ctr" -> Align.CENTER
                "r" -> Align.RIGHT
                "just" -> Align.JUSTIFY
                else -> Align.LEFT
            }
            val noBullet = Xml.kid(pPr, "buNone") != null
            val hasBullet = Xml.kid(pPr, "buChar") != null || Xml.kid(pPr, "buAutoNum") != null
            val runs = ArrayList<Run>()
            for (c in Xml.kids(p)) {
                when (Xml.local(c)) {
                    "r", "fld" -> {
                        val rPr = Xml.kid(c, "rPr")
                        val text = Xml.kid(c, "t")?.textContent ?: ""
                        runs += Run(
                            text,
                            bold = Xml.attr(rPr, "b") == "1",
                            italic = Xml.attr(rPr, "i") == "1",
                            underline = Xml.attr(rPr, "u")?.let { it != "none" } ?: false,
                            sizePt = Xml.attr(rPr, "sz")?.toFloatOrNull()?.div(100f),
                            color = Xml.attr(Xml.path(rPr, "solidFill", "srgbClr"), "val"),
                            font = Xml.attr(Xml.kid(rPr, "latin"), "typeface")?.takeIf { !it.startsWith("+") }
                        )
                    }
                    "br" -> runs += Run("\n")
                }
            }
            val merged = mergeRuns(runs)
            val text = merged.joinToString("") { it.text }
            if (text.isBlank() && out.isEmpty()) continue
            out += Para(merged, if (isTitle) 1 else 0, align, !isTitle && !noBullet && (hasBullet || bulletsByDefault) && text.isNotBlank())
        }
        return out
    }

    // =====================================================================================
    // Excel (.xlsx)
    // =====================================================================================

    fun xlsx(f: File, maxRows: Int = 5000, maxCols: Int = 60): Doc {
        val pkg = Pkg.read(f)
        val wbPath = "xl/workbook.xml"
        val wb = pkg.xml(wbPath) ?: throw IllegalArgumentException("This isn't an Excel .xlsx file")
        val wbRels = pkg.rels(wbPath)
        val date1904 = Xml.attr(Xml.kid(wb.documentElement, "workbookPr"), "date1904") in setOf("1", "true")

        val shared = ArrayList<String>()
        pkg.xml("xl/sharedStrings.xml")?.let { ss ->
            for (si in Xml.kids(ss.documentElement, "si")) {
                shared += Xml.desc(si, "t").filter { !isInside(it, "rPh", si) }.joinToString("") { it.textContent }
            }
        }

        // Styles: which cell formats are dates, and which use bold fonts.
        val dateStyles = HashSet<Int>()
        val boldStyles = HashSet<Int>()
        val fillStyles = HashMap<Int, String>()
        pkg.xml("xl/styles.xml")?.let { st ->
            val root = st.documentElement
            val custom = HashMap<Int, String>()
            for (nf in Xml.kids(Xml.kid(root, "numFmts"), "numFmt")) {
                val id = Xml.attr(nf, "numFmtId")?.toIntOrNull() ?: continue
                custom[id] = Xml.attr(nf, "formatCode") ?: ""
            }
            val boldFonts = Xml.kids(Xml.kid(root, "fonts"), "font").mapIndexedNotNull { i, fe -> if (Xml.kid(fe, "b") != null) i else null }.toSet()
            val fills = Xml.kids(Xml.kid(root, "fills"), "fill").map { fe ->
                Xml.attr(Xml.path(fe, "patternFill", "fgColor"), "rgb")?.takeLast(6)
            }
            Xml.kids(Xml.kid(root, "cellXfs"), "xf").forEachIndexed { i, xf ->
                val nf = Xml.attr(xf, "numFmtId")?.toIntOrNull() ?: 0
                if (nf in 14..22 || nf in 45..47 || custom[nf]?.let { isDateFormat(it) } == true) dateStyles += i
                val font = Xml.attr(xf, "fontId")?.toIntOrNull() ?: 0
                if (font in boldFonts) boldStyles += i
                val fill = Xml.attr(xf, "fillId")?.toIntOrNull() ?: 0
                fills.getOrNull(fill)?.let { if (it != "000000" && it != "FFFFFF") fillStyles[i] = it }
            }
        }

        val sections = ArrayList<Section>()
        for (sheet in Xml.kids(Xml.kid(wb.documentElement, "sheets"), "sheet")) {
            val name = Xml.attr(sheet, "name") ?: "Sheet"
            if (Xml.attr(sheet, "state") == "hidden") continue
            val path = wbRels[Xml.rel(sheet)] ?: continue
            val ws = pkg.xml(path) ?: continue
            val grid = HashMap<Int, HashMap<Int, Cell>>()
            var lastRow = -1
            var lastCol = -1
            for (row in Xml.kids(Xml.kid(ws.documentElement, "sheetData"), "row")) {
                val rIdx = (Xml.attr(row, "r")?.toIntOrNull() ?: (lastRow + 2)) - 1
                if (rIdx >= maxRows) break
                var nextCol = 0
                for (c in Xml.kids(row, "c")) {
                    val ref = Xml.attr(c, "r")
                    val col = ref?.let { colIndex(it) } ?: nextCol
                    nextCol = col + 1
                    if (col >= maxCols) continue
                    val s = Xml.attr(c, "s")?.toIntOrNull() ?: 0
                    val v = Xml.kid(c, "v")?.textContent
                    val text = when (Xml.attr(c, "t")) {
                        "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                        "inlineStr" -> Xml.desc(Xml.kid(c, "is"), "t").joinToString("") { it.textContent }
                        "b" -> if (v == "1") "TRUE" else "FALSE"
                        "str", "e" -> v ?: ""
                        else -> if (v == null) "" else if (s in dateStyles) serialToDate(v, date1904) else number(v)
                    }
                    if (text.isEmpty() && s !in fillStyles) continue
                    grid.getOrPut(rIdx) { HashMap() }[col] = Cell(listOf(Para(listOf(Run(text, bold = s in boldStyles)))), fillStyles[s], s in boldStyles)
                    lastCol = max(lastCol, col)
                    lastRow = max(lastRow, rIdx)
                }
            }
            // Trim the empty top-left area too, so a sheet that starts at C5 doesn't waste space.
            val firstRow = grid.keys.minOrNull() ?: 0
            val firstCol = grid.values.flatMap { it.keys }.minOrNull() ?: 0
            val rows = if (lastRow < 0) emptyList() else (firstRow..lastRow).map { r ->
                (firstCol..lastCol).map { c -> grid[r]?.get(c) ?: Cell(emptyList()) }
            }
            val widths = HashMap<Int, Float>()
            for (colEl in Xml.kids(Xml.kid(ws.documentElement, "cols"), "col")) {
                val min = Xml.attr(colEl, "min")?.toIntOrNull() ?: continue
                val maxC = Xml.attr(colEl, "max")?.toIntOrNull() ?: min
                val w = Xml.attr(colEl, "width")?.toFloatOrNull() ?: continue
                for (i in min..minOf(maxC, maxCols)) widths[i - 1] = w
            }
            val colWidths = if (lastCol < 0) null else (firstCol..lastCol).map { widths[it] ?: 9f }
            sections += Section(SectionKind.SHEET, name, if (rows.isEmpty()) emptyList() else listOf(Table(rows, colWidths)))
        }
        return Doc(sections, f.nameWithoutExtension, pageW = 11f, pageH = 8.5f, margin = 0.5f)
    }

    fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1)
            else break
        }
        return n - 1
    }

    private fun isDateFormat(code: String): Boolean {
        val clean = code.replace(Regex("\"[^\"]*\""), "").replace(Regex("\\[[^\\]]*\\]"), "").lowercase(Locale.US)
        return clean.contains('y') || clean.contains('d') || (clean.contains('m') && !clean.contains('0') && !clean.contains('#'))
    }

    private fun serialToDate(v: String, date1904: Boolean): String {
        val d = v.toDoubleOrNull() ?: return v
        val base = if (date1904) LocalDate.of(1904, 1, 1) else LocalDate.of(1899, 12, 30)
        val days = kotlin.math.floor(d).toLong()
        val frac = d - days
        val date = base.plusDays(days)
        return if (frac < 1e-9) date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        else LocalDateTime.of(date, java.time.LocalTime.ofSecondOfDay(((frac * 86400).roundToLong()).coerceIn(0, 86399)))
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }

    private fun number(v: String): String {
        val d = v.toDoubleOrNull() ?: return v
        if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e15) return d.toLong().toString()
        val s = String.format(Locale.US, "%.10f", d).trimEnd('0').trimEnd('.')
        return s
    }

    // =====================================================================================
    // Plain text
    // =====================================================================================

    fun txt(f: File): Doc {
        val text = f.readText().replace("\r\n", "\n")
        val blocks = text.split("\n").map { Para(listOf(Run(it))) }
        return Doc(listOf(Section(SectionKind.PAGE, f.nameWithoutExtension, blocks)), f.nameWithoutExtension)
    }

    /** Joins neighbouring runs that look the same, so writers produce tidy output. */
    fun mergeRuns(runs: List<Run>): List<Run> {
        val out = ArrayList<Run>()
        for (r in runs) {
            if (r.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.copy(text = "") == r.copy(text = "")) out[out.size - 1] = last.copy(text = last.text + r.text)
            else out += r
        }
        return out
    }
}
