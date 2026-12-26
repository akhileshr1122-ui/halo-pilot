package com.haloapps.pdf.office

import android.graphics.Bitmap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A word on a PDF page with where it is and how it looks. Coordinates: points from the top-left. */
class PdfWord(
    val page: Int, val text: String,
    val x: Float, val baseline: Float, val right: Float,
    val size: Float, val font: String, val bold: Boolean, val italic: Boolean, val color: Int
)

/** Reads PDFs into the model: text with fonts for Word, columns for Excel, pictures too. */
object PdfRead {

    private class Collector : PDFTextStripper() {
        val words = ArrayList<PdfWord>()
        private val colors = IdentityHashMap<TextPosition, Int>()

        override fun processTextPosition(text: TextPosition) {
            colors[text] = try { graphicsState.nonStrokingColor.toRGB() } catch (_: Exception) { 0 }
            super.processTextPosition(text)
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            if (textPositions.isEmpty() || text.isBlank()) return
            val first = textPositions.first()
            val last = textPositions.last()
            val name = first.font?.name ?: ""
            val clean = cleanFontName(name)
            val lower = name.lowercase(Locale.US)
            words += PdfWord(
                currentPageNo - 1, text,
                first.xDirAdj, first.yDirAdj, last.xDirAdj + last.widthDirAdj,
                first.fontSizeInPt.takeIf { it > 0f } ?: first.fontSize,
                clean,
                lower.contains("bold") || lower.contains("black") || lower.contains("heavy") || lower.contains("semibold"),
                lower.contains("italic") || lower.contains("oblique"),
                colors[first] ?: 0
            )
        }
    }

    /** "ABCDEF+Calibri-Bold" → "Calibri". */
    fun cleanFontName(name: String): String {
        var n = name.substringAfter('+')
        n = n.substringBefore(',')
        n = n.replace(Regex("(?i)[-_]?(bold|italic|oblique|regular|roman|semibold|medium|light|black|heavy|mt|ps)+$"), "")
        n = n.replace(Regex("(?i)(PSMT|MT)$"), "")
        return n.replace(Regex("([a-z])([A-Z])"), "$1 $2").trim().ifBlank { "Helvetica" }
    }

    fun words(doc: PDDocument): List<PdfWord> {
        val c = Collector()
        c.sortByPosition = true
        c.getText(doc)
        return c.words
    }

    private class Line(val words: List<PdfWord>) {
        val baseline = words.first().baseline
        val size = words.maxOf { it.size }
        val left = words.minOf { it.x }
        val text get() = words.joinToString(" ") { it.text }
    }

    private fun lines(words: List<PdfWord>): List<Line> {
        val sorted = words.sortedWith(compareBy({ it.baseline }, { it.x }))
        val out = ArrayList<MutableList<PdfWord>>()
        for (w in sorted) {
            val cur = out.lastOrNull()
            if (cur != null && abs(cur.first().baseline - w.baseline) < max(2f, w.size * 0.4f)) cur += w
            else out += mutableListOf(w)
        }
        return out.map { Line(it.sortedBy { w -> w.x }) }
    }

    private fun hex(c: Int): String? = if ((c and 0xFFFFFF) == 0) null else String.format(Locale.US, "%06X", c and 0xFFFFFF)

    /** PDF → model with paragraphs (for Word, PowerPoint, text, HTML). */
    fun read(f: File, withPictures: Boolean = true, status: (String) -> Unit = {}): Doc {
        PDDocument.load(f).use { doc ->
            if (doc.numberOfPages == 0) throw IllegalArgumentException("This PDF has no pages")
            val box = doc.getPage(0).cropBox
            val words = words(doc).groupBy { it.page }
            val bodySize = words.values.flatten().groupingBy { (it.size * 2).toInt() / 2f }.eachCount().maxByOrNull { it.value }?.key ?: 11f
            val sections = ArrayList<Section>()
            for (pi in 0 until doc.numberOfPages) {
                status("Reading page ${pi + 1} of ${doc.numberOfPages}…")
                val blocks = ArrayList<Block>()
                val ls = lines(words[pi] ?: emptyList())
                var current = ArrayList<Run>()
                var curHeading = 0
                var prev: Line? = null
                fun flush() {
                    if (current.isNotEmpty()) blocks += Para(OfficeReader.mergeRuns(current), curHeading)
                    current = ArrayList()
                }
                for (l in ls) {
                    val heading = when {
                        l.size >= bodySize * 1.6f -> 1
                        l.size >= bodySize * 1.25f -> 2
                        else -> 0
                    }
                    val p = prev
                    val newPara = p == null || heading != curHeading ||
                        (l.baseline - p.baseline) > max(p.size, l.size) * 1.75f ||
                        abs(l.size - p.size) > 1.5f ||
                        p.text.trimEnd().let { it.endsWith(".") || it.endsWith(":") } && (l.left - p.left) > 8f
                    if (newPara) { flush(); curHeading = heading }
                    else current += Run(" ")
                    l.words.forEachIndexed { i, w ->
                        if (i > 0) current += Run(" ")
                        current += Run(w.text, w.bold, w.italic, false, (w.size * 2).toInt() / 2f, hex(w.color), w.font)
                    }
                    prev = l
                }
                flush()
                if (withPictures) blocks += pictures(doc, pi)
                sections += Section(SectionKind.PAGE, "Page ${pi + 1}", blocks)
            }
            return Doc(sections, f.nameWithoutExtension, pageW = box.width / 72f, pageH = box.height / 72f, margin = 0.75f)
        }
    }

    private fun pictures(doc: PDDocument, pi: Int): List<Picture> {
        val out = ArrayList<Picture>()
        try {
            val res = doc.getPage(pi).resources ?: return out
            for (name in res.xObjectNames) {
                if (out.size >= 20) break
                val xo = try { res.getXObject(name) } catch (_: Exception) { null }
                if (xo !is PDImageXObject) continue
                if (xo.width < 64 || xo.height < 64) continue
                try {
                    var bmp: Bitmap = xo.image
                    val big = max(bmp.width, bmp.height)
                    if (big > 1600) bmp = Bitmap.createScaledBitmap(bmp, bmp.width * 1600 / big, bmp.height * 1600 / big, true)
                    val bos = ByteArrayOutputStream()
                    val flat = if (bmp.hasAlpha()) {
                        val o = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
                        android.graphics.Canvas(o).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
                        o
                    } else bmp
                    flat.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                    out += Picture(bos.toByteArray(), "jpeg", flat.width, flat.height)
                } catch (_: Throwable) {
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** PDF → one table per page, with columns found from how words line up. For Excel. */
    fun tables(f: File): Doc {
        PDDocument.load(f).use { doc ->
            val byPage = words(doc).groupBy { it.page }
            val sections = ArrayList<Section>()
            for (pi in 0 until doc.numberOfPages) {
                val ls = lines(byPage[pi] ?: emptyList())
                // Split each line into cells wherever the gap between words is wide.
                val rows = ls.map { l ->
                    val cells = ArrayList<Pair<Float, MutableList<PdfWord>>>()
                    for (w in l.words) {
                        val cur = cells.lastOrNull()
                        val gap = if (cur == null) Float.MAX_VALUE else w.x - cur.second.last().right
                        if (cur == null || gap > max(w.size * 1.1f, 6f)) cells += w.x to mutableListOf(w) else cur.second += w
                    }
                    cells
                }
                // Column starts: cluster the left edges of all cells on the page.
                val starts = rows.flatMap { r -> r.map { it.first } }.sorted()
                val cols = ArrayList<Float>()
                for (x in starts) if (cols.isEmpty() || x - cols.last() > 14f) cols += x
                val table = rows.map { r ->
                    val arr = Array(max(1, cols.size)) { "" }
                    val bold = BooleanArray(arr.size)
                    for ((x, ws) in r) {
                        var ci = cols.indexOfLast { it <= x + 7f }
                        if (ci < 0) ci = 0
                        while (ci < arr.size - 1 && arr[ci].isNotEmpty()) ci++
                        arr[ci] = (if (arr[ci].isEmpty()) "" else arr[ci] + " ") + ws.joinToString(" ") { it.text }
                        bold[ci] = ws.all { it.bold }
                    }
                    arr.mapIndexed { i, t -> Cell.of(t.trim(), bold[i]) }
                }
                sections += Section(SectionKind.SHEET, "Page ${pi + 1}", if (table.isEmpty()) emptyList() else listOf(Table(table)))
            }
            return Doc(sections, f.nameWithoutExtension)
        }
    }

    /** Width of the longest line on the page relative to the page, for picking text size. */
    fun pageWidthPt(f: File): Pair<Float, Float> = PDDocument.load(f).use { d ->
        val b = d.getPage(0).cropBox
        val r = d.getPage(0).rotation
        if (r == 90 || r == 270) b.height to b.width else b.width to b.height
    }

    @Suppress("unused")
    private fun clamp(v: Float, lo: Float, hi: Float) = min(hi, max(lo, v))
}
