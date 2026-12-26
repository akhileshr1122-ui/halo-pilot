package com.haloapps.pdf.office

import java.util.Base64
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Turns the model into a self-contained HTML page. Used for "to HTML" and, through the phone's
 * WebView print engine, for every "to PDF" conversion — so pages, slides and sheets each get
 * the right paper size.
 */
object HtmlWriter {

    fun pageSizeInches(doc: Doc): Pair<Float, Float> {
        val kinds = doc.sections.map { it.kind }.toSet()
        return when {
            kinds == setOf(SectionKind.SLIDE) -> doc.slideW to doc.slideH
            else -> doc.pageW to doc.pageH
        }
    }

    fun html(doc: Doc, forPrint: Boolean = true): String {
        val (pw, ph) = pageSizeInches(doc)
        val slides = doc.sections.all { it.kind == SectionKind.SLIDE }
        val margin = if (slides) 0f else doc.margin
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>").append(e(doc.title)).append("</title><style>")
        sb.append("@page{size:${f(pw)}in ${f(ph)}in;margin:${f(margin)}in}")
        sb.append("html,body{margin:0;padding:0}")
        sb.append("body{font-family:Calibri,Carlito,'Segoe UI',Roboto,Arial,sans-serif;font-size:11pt;line-height:1.3;color:#111}")
        sb.append("p{margin:0 0 6pt}h1{font-size:18pt;margin:12pt 0 6pt}h2{font-size:14pt;margin:10pt 0 4pt}h3{font-size:12pt;margin:8pt 0 4pt}")
        sb.append("ul{margin:0 0 6pt 0;padding-left:20pt}li{margin:0 0 3pt}")
        sb.append("table{border-collapse:collapse;margin:0 0 8pt;table-layout:fixed;width:100%}")
        sb.append("td{border:0.6pt solid #bfbfbf;padding:2pt 4pt;vertical-align:top;overflow-wrap:anywhere}")
        sb.append("td p{margin:0}img{max-width:100%;height:auto}")
        sb.append(".pb{break-after:page;page-break-after:always}")
        sb.append(".slide{position:relative;overflow:hidden;width:${f(pw)}in;height:${f(ph)}in;background:#fff;break-after:page;page-break-after:always}")
        sb.append(".shape{position:absolute;box-sizing:border-box;padding:0.05in 0.1in;overflow:hidden}")
        sb.append(".shape p{margin:0 0 4pt}.shape ul{padding-left:18pt}")
        sb.append(".sheet td{font-size:9pt;white-space:pre-wrap}.sheet h2{font-size:12pt}")
        if (!forPrint) sb.append("body{background:#eee}.page{background:#fff;max-width:${f(pw)}in;margin:16px auto;padding:${f(doc.margin)}in;box-shadow:0 1px 4px #0003}.slide{margin:16px auto;box-shadow:0 1px 4px #0003}")
        sb.append("</style></head><body>")

        doc.sections.forEachIndexed { si, sec ->
            val last = si == doc.sections.size - 1
            when {
                sec.kind == SectionKind.SLIDE && sec.shapes.isNotEmpty() -> slide(sb, sec)
                sec.kind == SectionKind.SLIDE -> {
                    // A slide without positions (e.g. made from a document): simple flow on a slide page
                    sb.append("<div class=\"slide\" style=\"padding:0.4in;box-sizing:border-box\">")
                    blocks(sb, sec.blocks)
                    sb.append("</div>")
                }
                sec.kind == SectionKind.SHEET -> {
                    sb.append("<div class=\"sheet${if (last) "" else " pb"}\">")
                    if (doc.sections.size > 1) sb.append("<h2>").append(e(sec.name)).append("</h2>")
                    for (bl in sec.blocks) if (bl is Table) sheetTable(sb, bl, pw - 2 * margin)
                    sb.append("</div>")
                }
                else -> {
                    sb.append("<div class=\"page${if (last) "" else " pb"}\">")
                    blocks(sb, sec.blocks)
                    sb.append("</div>")
                }
            }
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun slide(sb: StringBuilder, sec: Section) {
        val bg = sec.background?.let { "background:#$it;" } ?: ""
        sb.append("<div class=\"slide\" style=\"$bg\">")
        for (s in sec.shapes) {
            val pos = "left:${pct(s.x)}%;top:${pct(s.y)}%;width:${pct(s.w)}%;height:${pct(s.h)}%;"
            val fill = s.fill?.let { "background:#$it;" } ?: ""
            when {
                s.picture != null -> sb.append("<img class=\"shape\" style=\"${pos}padding:0;object-fit:fill\" src=\"").append(dataUri(s.picture)).append("\">")
                s.table != null -> {
                    sb.append("<div class=\"shape\" style=\"$pos$fill;padding:0;overflow:visible\">")
                    table(sb, s.table, 12f)
                    sb.append("</div>")
                }
                else -> {
                    val valign = if (s.isTitle) "display:flex;flex-direction:column;justify-content:center;" else ""
                    sb.append("<div class=\"shape\" style=\"$pos$fill$valign\">")
                    blocks(sb, s.paras, if (s.isTitle) 32f else 18f, inShape = true)
                    sb.append("</div>")
                }
            }
        }
        sb.append("</div>")
    }

    private fun blocks(sb: StringBuilder, list: List<Block>, defaultSize: Float? = null, inShape: Boolean = false) {
        var inList = false
        for (bl in list) {
            if (inList && !(bl is Para && bl.bullet)) { sb.append("</ul>"); inList = false }
            when (bl) {
                is Para -> {
                    val style = align(bl.align)
                    when {
                        bl.bullet -> {
                            if (!inList) { sb.append("<ul>"); inList = true }
                            sb.append("<li style=\"$style\">").append(runs(bl.runs, defaultSize)).append("</li>")
                        }
                        bl.heading in 1..3 && !inShape -> sb.append("<h${bl.heading} style=\"$style\">").append(runs(bl.runs, null)).append("</h${bl.heading}>")
                        else -> {
                            val content = runs(bl.runs, defaultSize)
                            sb.append("<p style=\"$style\">").append(if (content.isEmpty()) "&nbsp;" else content).append("</p>")
                        }
                    }
                }
                is Table -> table(sb, bl, null)
                is Picture -> sb.append("<p style=\"text-align:center\"><img src=\"").append(dataUri(bl)).append("\"></p>")
                PageBreak -> sb.append("<div class=\"pb\"></div>")
            }
        }
        if (inList) sb.append("</ul>")
    }

    private fun table(sb: StringBuilder, t: Table, size: Float?) {
        val n = max(1, t.cols)
        val weights = (0 until n).map { t.colWidths?.getOrNull(it)?.takeIf { w -> w > 0 } ?: 1f }
        val total = weights.sum()
        sb.append("<table><colgroup>")
        weights.forEach { sb.append("<col style=\"width:${pct(it / total)}%\">") }
        sb.append("</colgroup>")
        for (row in t.rows) {
            sb.append("<tr>")
            for (i in 0 until n) {
                val c = row.getOrNull(i) ?: Cell(emptyList())
                val fill = c.fill?.let { " style=\"background:#$it\"" } ?: ""
                sb.append("<td$fill>")
                for (p in c.paras) {
                    sb.append("<p style=\"${align(p.align)}\">").append(runs(p.runs.map { if (c.bold) it.copy(bold = true) else it }, size)).append("</p>")
                }
                sb.append("</td>")
            }
            sb.append("</tr>")
        }
        sb.append("</table>")
    }

    /** Spreadsheets: scale wide sheets down so every column fits on the page. */
    private fun sheetTable(sb: StringBuilder, t: Table, printableIn: Float) {
        val n = max(1, t.cols)
        val widthsCh = (0 until n).map { t.colWidths?.getOrNull(it)?.takeIf { w -> w > 0 } ?: 9f }
        val totalIn = widthsCh.sumOf { (it * 7.5f + 12f).toDouble() }.toFloat() / 96f // Excel width units → inches
        val zoom = min(1f, printableIn / max(0.1f, totalIn))
        sb.append("<table style=\"width:${f(totalIn)}in;${if (zoom < 1f) "zoom:${f(zoom)};" else ""}\"><colgroup>")
        widthsCh.forEach { sb.append("<col style=\"width:${f((it * 7.5f + 12f) / 96f)}in\">") }
        sb.append("</colgroup>")
        for (row in t.rows) {
            sb.append("<tr>")
            for (i in 0 until n) {
                val c = row.getOrNull(i) ?: Cell(emptyList())
                val style = StringBuilder()
                c.fill?.let { style.append("background:#$it;") }
                if (c.bold) style.append("font-weight:bold;")
                if (looksNumeric(c.text)) style.append("text-align:right;")
                sb.append("<td style=\"$style\">").append(e(c.text)).append("</td>")
            }
            sb.append("</tr>")
        }
        sb.append("</table>")
    }

    private fun looksNumeric(s: String) = s.isNotEmpty() && s.trim().matches(Regex("^[-+]?[$€£₹]?[0-9][0-9,]*(\\.[0-9]+)?%?$"))

    private fun runs(list: List<Run>, defaultSize: Float?): String {
        val sb = StringBuilder()
        for (r in list) {
            val st = StringBuilder()
            if (r.bold) st.append("font-weight:bold;")
            if (r.italic) st.append("font-style:italic;")
            if (r.underline) st.append("text-decoration:underline;")
            (r.sizePt ?: defaultSize)?.let { st.append("font-size:${f(it)}pt;") }
            r.color?.let { st.append("color:#$it;") }
            r.font?.let { st.append("font-family:'${it.replace("'", "")}',Calibri,Carlito,Arial,sans-serif;") }
            val text = e(r.text).replace("\n", "<br>").replace("\t", "&emsp;")
            if (st.isEmpty()) sb.append(text) else sb.append("<span style=\"$st\">").append(text).append("</span>")
        }
        return sb.toString()
    }

    private fun align(a: Align) = when (a) {
        Align.CENTER -> "text-align:center"
        Align.RIGHT -> "text-align:right"
        Align.JUSTIFY -> "text-align:justify"
        Align.LEFT -> ""
    }

    fun dataUri(p: Picture): String = "data:${p.mime};base64," + Base64.getEncoder().encodeToString(p.bytes)

    private fun pct(v: Float) = String.format(Locale.US, "%.3f", v * 100f)
    private fun f(v: Float) = String.format(Locale.US, "%.3f", v)

    fun e(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) when (ch) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            else -> sb.append(ch)
        }
        return sb.toString()
    }
}
