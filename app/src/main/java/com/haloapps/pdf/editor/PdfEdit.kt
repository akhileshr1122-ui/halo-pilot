package com.haloapps.pdf.editor

import android.graphics.Bitmap
import com.haloapps.pdf.office.PdfRead
import com.haloapps.pdf.office.PdfWord
import com.haloapps.pdf.pdf.PdfOps
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A line of text on a page, with the look the editor shows ("Calibri Bold · 11 pt · #1D3557"). */
data class TextLine(
    val page: Int,
    val text: String,
    val x: Float, val baseline: Float, val right: Float,   // points from the page's top-left
    val size: Float,
    val font: String,
    val rawFont: String,
    val bold: Boolean,
    val italic: Boolean,
    val color: Int,
    val embedded: Boolean,
    val subset: Boolean
) {
    val top: Float get() = baseline - size * 0.92f
    val bottom: Float get() = baseline + size * 0.28f
    val colorHex: String get() = String.format(Locale.US, "#%06X", color and 0xFFFFFF)
}

enum class FontChoice(val label: String) {
    ORIGINAL("Same as original"), HELVETICA("Helvetica / Arial"), TIMES("Times"), COURIER("Courier"), PHONE("Phone font (any language)"), CUSTOM("My font file (.ttf)")
}

sealed class PdfEditOp {
    abstract val page: Int
    /** Cover an area with a colour (whitener / black-out). Rect in points from top-left. */
    data class Cover(override val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float, val color: Int) : PdfEditOp()
    /** Draw text with its baseline at (x, baseline). */
    data class Text(
        override val page: Int, val text: String, val x: Float, val baseline: Float, val size: Float,
        val color: Int, val font: FontChoice, val originalFont: String?, val bold: Boolean, val italic: Boolean,
        val customFont: File? = null
    ) : PdfEditOp()
}

class PageInfo(val width: Float, val height: Float, val rotation: Int)

object PdfEdit {

    fun pages(f: File): List<PageInfo> = PDDocument.load(f).use { d -> d.pages.map { PageInfo(it.cropBox.width, it.cropBox.height, it.rotation) } }

    /** Text lines with their detected font, size, colour and whether the font is inside the PDF. */
    fun lines(f: File): List<TextLine> = PDDocument.load(f).use { doc ->
        val fonts = HashMap<String, Pair<Boolean, Boolean>>() // raw name → embedded, subset
        for (p in doc.pages) {
            val res = p.resources ?: continue
            for (n in res.fontNames) {
                val font = try { res.getFont(n) } catch (_: Exception) { null } ?: continue
                fonts[font.name ?: continue] = font.isEmbedded to (font.name?.matches(Regex("^[A-Z]{6}\\+.*")) == true)
            }
        }
        val words = PdfRead.words(doc)
        group(words).map { ws ->
            val first = ws.first()
            val raw = rawName(first, doc)
            val emb = fonts[raw] ?: (false to false)
            TextLine(
                first.page, ws.joinToString(" ") { it.text }, ws.minOf { it.x }, first.baseline, ws.maxOf { it.right },
                ws.maxOf { it.size }, first.font, raw, first.bold, first.italic, first.color, emb.first, emb.second
            )
        }
    }

    private fun rawName(w: PdfWord, doc: PDDocument): String {
        // PdfWord keeps the cleaned family; find the raw name that cleans to it.
        val res = doc.getPage(w.page).resources ?: return w.font
        for (n in res.fontNames) {
            val f = try { res.getFont(n) } catch (_: Exception) { null } ?: continue
            val raw = f.name ?: continue
            if (PdfRead.cleanFontName(raw) == w.font && (raw.lowercase(Locale.US).contains("bold") == w.bold)) return raw
        }
        return w.font
    }

    /** Words on the same baseline with normal spacing and the same style form one editable line. */
    private fun group(words: List<PdfWord>): List<List<PdfWord>> {
        val out = ArrayList<MutableList<PdfWord>>()
        for (w in words.sortedWith(compareBy({ it.page }, { it.baseline }, { it.x }))) {
            val cur = out.lastOrNull()
            val last = cur?.last()
            val same = last != null && last.page == w.page && abs(last.baseline - w.baseline) < max(1.5f, w.size * 0.3f) &&
                w.x - last.right < w.size * 1.2f && w.x >= last.x && abs(last.size - w.size) < 0.6f &&
                last.font == w.font && last.bold == w.bold && last.color == w.color
            if (same) cur!! += w else out += mutableListOf(w)
        }
        return out
    }

    /** The standard PDF font nearest to the detected family. */
    private fun standard(family: String, bold: Boolean, italic: Boolean): PDType1Font {
        val f = family.lowercase(Locale.US)
        return when {
            listOf("times", "serif", "georgia", "garamond", "cambria", "book", "minion", "palatino").any { f.contains(it) } && !f.contains("sans") ->
                if (bold && italic) PDType1Font.TIMES_BOLD_ITALIC else if (bold) PDType1Font.TIMES_BOLD else if (italic) PDType1Font.TIMES_ITALIC else PDType1Font.TIMES_ROMAN
            listOf("courier", "mono", "consol", "code").any { f.contains(it) } ->
                if (bold && italic) PDType1Font.COURIER_BOLD_OBLIQUE else if (bold) PDType1Font.COURIER_BOLD else if (italic) PDType1Font.COURIER_OBLIQUE else PDType1Font.COURIER
            else ->
                if (bold && italic) PDType1Font.HELVETICA_BOLD_OBLIQUE else if (bold) PDType1Font.HELVETICA_BOLD else if (italic) PDType1Font.HELVETICA_OBLIQUE else PDType1Font.HELVETICA
        }
    }

    private val phoneFonts = listOf(
        "/system/fonts/Roboto-Regular.ttf", "/system/fonts/NotoSans-Regular.ttf", "/system/fonts/DroidSans.ttf",
        "/system/fonts/NotoSerif-Regular.ttf"
    )

    private fun canEncode(font: PDFont, text: String): Boolean = try { font.encode(text); true } catch (_: Exception) { false }

    private fun pickFont(doc: PDDocument, page: PDPage, op: PdfEditOp.Text, cache: HashMap<String, PDFont>): PDFont {
        fun phone(): PDFont {
            cache["phone"]?.let { return it }
            for (p in phoneFonts) {
                val f = File(p)
                if (!f.exists()) continue
                try { return PDType0Font.load(doc, f).also { cache["phone"] = it } } catch (_: Exception) {}
            }
            return PDType1Font.HELVETICA
        }
        val wanted: PDFont = when (op.font) {
            FontChoice.ORIGINAL -> {
                // Reuse the PDF's own font when it is complete (not a subset) and has every character.
                var found: PDFont? = null
                page.resources?.let { res ->
                    for (n in res.fontNames) {
                        val f = try { res.getFont(n) } catch (_: Exception) { null } ?: continue
                        if (f.name == op.originalFont && f.isEmbedded && f.name?.matches(Regex("^[A-Z]{6}\\+.*")) == false && canEncode(f, op.text)) { found = f; break }
                    }
                }
                found ?: standard(op.originalFont?.let { PdfRead.cleanFontName(it) } ?: "Helvetica", op.bold, op.italic)
            }
            FontChoice.HELVETICA -> standard("Helvetica", op.bold, op.italic)
            FontChoice.TIMES -> standard("Times", op.bold, op.italic)
            FontChoice.COURIER -> standard("Courier", op.bold, op.italic)
            FontChoice.PHONE -> phone()
            FontChoice.CUSTOM -> op.customFont?.let { f ->
                cache[f.absolutePath] ?: try { PDType0Font.load(doc, f).also { cache[f.absolutePath] = it } } catch (_: Exception) { null }
            } ?: phone()
        }
        // Standard fonts only cover Western letters; fall back to a phone font for anything else.
        return if (canEncode(wanted, op.text)) wanted else phone()
    }

    private fun rgb(c: Int) = PDColor(floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f), PDDeviceRGB.INSTANCE)

    /**
     * Applies the edits. With [flatten], every edited page is turned into a picture afterwards,
     * so covered text is really gone (it can't be selected or copied any more).
     */
    fun apply(src: File, ops: List<PdfEditOp>, out: File, flatten: Boolean) {
        val tmp = if (flatten) File(out.parentFile, out.nameWithoutExtension + "-tmp.pdf") else out
        PDDocument.load(src).use { doc ->
            val cache = HashMap<String, PDFont>()
            for ((pi, pageOps) in ops.groupBy { it.page }) {
                val page = doc.getPage(pi)
                val box = page.cropBox
                fun ux(x: Float) = box.lowerLeftX + x
                fun uy(yFromTop: Float) = box.upperRightY - yFromTop
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    for (op in pageOps) when (op) {
                        is PdfEditOp.Cover -> {
                            cs.setNonStrokingColor(rgb(op.color))
                            val l = min(op.left, op.right); val r = max(op.left, op.right)
                            val t = min(op.top, op.bottom); val b = max(op.top, op.bottom)
                            cs.addRect(ux(l), uy(b), r - l, b - t)
                            cs.fill()
                        }
                        is PdfEditOp.Text -> {
                            val font = pickFont(doc, page, op, cache)
                            cs.beginText()
                            cs.setFont(font, op.size)
                            cs.setNonStrokingColor(rgb(op.color))
                            cs.newLineAtOffset(ux(op.x), uy(op.baseline))
                            cs.showText(op.text)
                            cs.endText()
                        }
                    }
                }
            }
            doc.save(tmp)
        }
        if (flatten) {
            flattenPages(tmp, ops.map { it.page }.toSet(), out)
            tmp.delete()
        }
    }

    /** Replaces the given pages with 200-dpi pictures of themselves. */
    private fun flattenPages(src: File, pages: Set<Int>, out: File) {
        val images = HashMap<Int, Bitmap>()
        PdfOps.renderPages(src, 200) { i, _, bmp -> if (i in pages) images[i] = bmp else bmp.recycle() }
        PDDocument.load(src).use { doc ->
            for ((i, bmp) in images) {
                val old = doc.getPage(i)
                val box: PDRectangle = old.cropBox
                val turned = old.rotation % 180 != 0
                val w = if (turned) box.height else box.width
                val h = if (turned) box.width else box.height
                val fresh = PDPage(PDRectangle(w, h))
                val img = JPEGFactory.createFromImage(doc, bmp, 0.9f)
                PDPageContentStream(doc, fresh).use { cs -> cs.drawImage(img, 0f, 0f, w, h) }
                doc.pages.insertBefore(fresh, old)
                doc.removePage(old)
                bmp.recycle()
            }
            doc.save(out)
        }
    }

    /** Width the new text will take, for previews (points). */
    fun measure(text: String, size: Float, family: String, bold: Boolean, italic: Boolean): Float = try {
        standard(family, bold, italic).getStringWidth(text) / 1000f * size
    } catch (_: Exception) { text.length * size * 0.5f }
}
