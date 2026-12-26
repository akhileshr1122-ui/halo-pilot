package com.haloapps.pdf.office

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.util.Locale

/**
 * Edits a Word file in place: change a paragraph's text and its font / size / colour / style,
 * hide text, find & replace. Everything else in the file (images, headers, layout) is kept
 * byte-for-byte, because only word/document.xml is rewritten.
 */
class DocxEditor(file: File) {

    data class ParaInfo(
        val index: Int,
        val text: String,
        val font: String,
        val fontFromDefault: Boolean,
        val sizePt: Float,
        val color: String,       // RRGGBB
        val bold: Boolean,
        val italic: Boolean,
        val underline: Boolean,
        val hidden: Boolean,
        val inTable: Boolean,
        val style: String?
    )

    private val pkg = Pkg.read(file)
    private val dom: Document = Xml.parse(pkg["word/document.xml"] ?: throw IllegalArgumentException("This isn't a Word .docx file"))
    private val w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val body: Element = Xml.kid(dom.documentElement, "body") ?: throw IllegalArgumentException("Empty Word file")
    private val paras: List<Element> = Xml.desc(body, "p")

    private val defaultFont: String
    private val defaultSize: Float
    private val styleFonts = HashMap<String, Pair<String?, Float?>>()

    init {
        val theme = pkg.xml("word/theme/theme1.xml")
        val minor = theme?.let { Xml.attr(Xml.path(it.documentElement, "themeElements", "fontScheme", "minorFont", "latin"), "typeface") }
        val major = theme?.let { Xml.attr(Xml.path(it.documentElement, "themeElements", "fontScheme", "majorFont", "latin"), "typeface") }
        val styles = pkg.xml("word/styles.xml")
        val defRPr = styles?.let { Xml.path(it.documentElement, "docDefaults", "rPrDefault", "rPr") }
        defaultFont = fontOf(Xml.kid(defRPr, "rFonts"), minor, major) ?: minor ?: "Calibri"
        defaultSize = Xml.attr(Xml.kid(defRPr, "sz"), "val")?.toFloatOrNull()?.div(2f) ?: 10f
        styles?.let { s ->
            for (st in Xml.kids(s.documentElement, "style")) {
                val id = Xml.attr(st, "styleId") ?: continue
                val rPr = Xml.kid(st, "rPr")
                styleFonts[id] = fontOf(Xml.kid(rPr, "rFonts"), minor, major) to Xml.attr(Xml.kid(rPr, "sz"), "val")?.toFloatOrNull()?.div(2f)
            }
        }
    }

    private fun fontOf(rFonts: Element?, minor: String?, major: String?): String? {
        if (rFonts == null) return null
        Xml.attr(rFonts, "ascii")?.let { return it }
        Xml.attr(rFonts, "hAnsi")?.let { return it }
        return when (Xml.attr(rFonts, "asciiTheme")) {
            "minorHAnsi", "minorAscii" -> minor
            "majorHAnsi", "majorAscii" -> major
            else -> null
        }
    }

    val count: Int get() = paras.size

    private fun textRuns(p: Element): List<Element> = Xml.desc(p, "r").filter { r -> Xml.kids(r).any { Xml.local(it) in setOf("t", "tab", "br") } }

    fun paragraphText(p: Element): String = buildString {
        for (r in Xml.desc(p, "r")) for (c in Xml.kids(r)) when (Xml.local(c)) {
            "t" -> append(c.textContent)
            "tab" -> append('\t')
            "br" -> append('\n')
        }
    }

    fun info(i: Int): ParaInfo {
        val p = paras[i]
        val r = textRuns(p).firstOrNull()
        val rPr = Xml.kid(r, "rPr")
        val style = Xml.attr(Xml.path(p, "pPr", "pStyle"), "val")
        val styleFont = style?.let { styleFonts[it] }
        val explicit = fontOf(Xml.kid(rPr, "rFonts"), null, null)
        val font = explicit ?: styleFont?.first ?: defaultFont
        val size = Xml.attr(Xml.kid(rPr, "sz"), "val")?.toFloatOrNull()?.div(2f) ?: styleFont?.second ?: defaultSize
        val color = Xml.attr(Xml.kid(rPr, "color"), "val")?.takeIf { it.length == 6 && it != "auto" } ?: "000000"
        var inTable = false
        var n = p.parentNode
        while (n != null) { if (n is Element && Xml.local(n) == "tbl") { inTable = true; break }; n = n.parentNode }
        return ParaInfo(
            i, paragraphText(p), font, explicit == null, size, color.uppercase(Locale.US),
            on(Xml.kid(rPr, "b")), on(Xml.kid(rPr, "i")),
            Xml.kid(rPr, "u")?.let { Xml.attr(it, "val") != "none" } ?: false,
            Xml.kid(rPr, "vanish") != null, inTable, style
        )
    }

    fun all(): List<ParaInfo> = paras.indices.map { info(it) }

    /** Every font named in the document, with how many paragraphs start with it. */
    fun fontsUsed(): Map<String, Int> = all().groupingBy { it.font }.eachCount()

    private fun on(e: Element?): Boolean {
        if (e == null) return false
        val v = Xml.attr(e, "val") ?: return true
        return v != "0" && v != "false"
    }

    // Order of elements inside <w:rPr>, as the Word schema requires.
    private val rPrOrder = listOf(
        "rStyle", "rFonts", "b", "bCs", "i", "iCs", "caps", "smallCaps", "strike", "dstrike", "outline", "shadow",
        "emboss", "imprint", "noProof", "snapToGrid", "vanish", "webHidden", "color", "spacing", "w", "kern",
        "position", "sz", "szCs", "highlight", "u", "effect", "bdr", "shd", "fitText", "vertAlign", "rtl", "cs",
        "em", "lang", "eastAsianLayout", "specVanish", "oMath"
    )

    private fun setProp(rPr: Element, name: String, attrs: Map<String, String>?) {
        Xml.kids(rPr, name).forEach { rPr.removeChild(it) }
        if (attrs == null) return
        val el = dom.createElementNS(w, "w:$name")
        for ((k, v) in attrs) el.setAttributeNS(w, "w:$k", v)
        val myIndex = rPrOrder.indexOf(name)
        val before = Xml.kids(rPr).firstOrNull { rPrOrder.indexOf(Xml.local(it)) > myIndex }
        if (before != null) rPr.insertBefore(el, before) else rPr.appendChild(el)
    }

    private fun rPrOf(r: Element): Element {
        Xml.kid(r, "rPr")?.let { return it }
        val rPr = dom.createElementNS(w, "w:rPr")
        r.insertBefore(rPr, r.firstChild)
        return rPr
    }

    /**
     * Replaces paragraph [i]'s text and applies any formatting given (null = keep as is).
     * The first run keeps its formatting as the template; other text runs are removed.
     */
    fun edit(
        i: Int, text: String, font: String? = null, sizePt: Float? = null, color: String? = null,
        bold: Boolean? = null, italic: Boolean? = null, underline: Boolean? = null
    ) {
        val p = paras[i]
        val runs = textRuns(p)
        val template: Element = runs.firstOrNull() ?: dom.createElementNS(w, "w:r").also { p.appendChild(it) }
        for (r in runs.drop(1)) {
            val hasDrawing = Xml.kids(r).any { Xml.local(it) in setOf("drawing", "pict", "object") }
            if (hasDrawing) Xml.kids(r).filter { Xml.local(it) in setOf("t", "tab", "br") }.forEach { r.removeChild(it) }
            else r.parentNode.removeChild(r)
        }
        Xml.kids(template).filter { Xml.local(it) != "rPr" && Xml.local(it) !in setOf("drawing", "pict", "object") }.forEach { template.removeChild(it) }
        text.split('\n').forEachIndexed { li, line ->
            if (li > 0) template.appendChild(dom.createElementNS(w, "w:br"))
            line.split('\t').forEachIndexed { ti, piece ->
                if (ti > 0) template.appendChild(dom.createElementNS(w, "w:tab"))
                if (piece.isNotEmpty()) {
                    val t = dom.createElementNS(w, "w:t")
                    t.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve")
                    t.textContent = piece
                    template.appendChild(t)
                }
            }
        }
        val rPr = rPrOf(template)
        font?.let { setProp(rPr, "rFonts", mapOf("ascii" to it, "hAnsi" to it, "cs" to it, "eastAsia" to it)) }
        sizePt?.let {
            val hp = (it * 2).toInt().coerceIn(2, 3276).toString()
            setProp(rPr, "sz", mapOf("val" to hp)); setProp(rPr, "szCs", mapOf("val" to hp))
        }
        color?.let { setProp(rPr, "color", mapOf("val" to it.removePrefix("#").uppercase(Locale.US))) }
        bold?.let { setProp(rPr, "b", if (it) emptyMap() else null) }
        italic?.let { setProp(rPr, "i", if (it) emptyMap() else null) }
        underline?.let { setProp(rPr, "u", if (it) mapOf("val" to "single") else null) }
        if (!rPr.hasChildNodes()) template.removeChild(rPr)
    }

    /** Hides (or shows again) every run in paragraph [i] — Word's "hidden text". */
    fun setHidden(i: Int, hidden: Boolean) {
        for (r in textRuns(paras[i])) setProp(rPrOf(r), "vanish", if (hidden) emptyMap() else null)
    }

    /** Find & replace. Matches inside one run keep their exact formatting. Returns the number replaced. */
    fun replaceAll(find: String, replace: String, matchCase: Boolean = false): Int {
        if (find.isEmpty()) return 0
        var count = 0
        paras.forEachIndexed { idx, p ->
            var inRuns = 0
            for (t in Xml.desc(p, "t")) {
                val s = t.textContent
                if (s.contains(find, !matchCase)) {
                    val n = occurrences(s, find, matchCase)
                    t.textContent = replaceIn(s, find, replace, matchCase)
                    t.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve")
                    inRuns += n
                }
            }
            count += inRuns
            // Matches split across runs (e.g. half bold): rewrite the paragraph with the first run's style.
            val whole = paragraphText(p)
            if (whole.contains(find, !matchCase)) {
                count += occurrences(whole, find, matchCase)
                edit(idx, replaceIn(whole, find, replace, matchCase))
            }
        }
        return count
    }

    private fun occurrences(s: String, f: String, mc: Boolean): Int {
        var n = 0; var i = s.indexOf(f, 0, !mc)
        while (i >= 0) { n++; i = s.indexOf(f, i + f.length, !mc) }
        return n
    }

    private fun replaceIn(s: String, f: String, r: String, mc: Boolean): String =
        if (mc) s.replace(f, r) else s.replace(Regex(Regex.escape(f), RegexOption.IGNORE_CASE), Regex.escapeReplacement(r))

    fun save(out: File) {
        val files = pkg.entries.map { (k, v) -> k to (if (k == "word/document.xml") Xml.serialize(dom) else v) }
        Pkg.write(out, files)
    }
}
