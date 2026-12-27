package com.haloapps.pilot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.haloapps.pdf.editor.EditUtil
import com.haloapps.pdf.editor.FontChoice
import com.haloapps.pdf.editor.PdfEdit
import com.haloapps.pdf.editor.PdfEditOp
import com.haloapps.pdf.office.DocxEditor
import com.haloapps.pdf.office.HtmlPdf
import com.haloapps.pdf.office.HtmlWriter
import com.haloapps.pdf.office.OfficeCompress
import com.haloapps.pdf.office.OfficeReader
import com.haloapps.pdf.office.OfficeWriter
import com.haloapps.pdf.office.PdfRead
import com.haloapps.pdf.pdf.PdfOps
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Locale

/**
 * Documents without internet and without Termux. The work itself is done by the code of the user's Halo PDF app
 * (package com.haloapps.pdf, copied from the multi-doc repository); this only picks the right part of it.
 */
object Docs {
    /** `say`: what happened, for the user. `text`: what is written in the document, when that was asked. */
    class Done @JvmOverloads constructor(@JvmField val files: List<File>, @JvmField val say: String, @JvmField val text: String = "")

    @JvmField val ALL = "merge, split, pick, drop, rotate, compress, number, watermark, replace, hide, to_pdf, to_word, to_excel, to_text, to_images, read"

    private fun kind(f: File) = f.extension.lowercase(Locale.US)
    private fun picture(f: File) = kind(f) in setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "bmp")

    /** Not on the main thread. Mistakes come as IllegalArgumentException with words for the user. */
    @JvmStatic
    fun run(ctx: Context, op: String, given: List<File>, find: String, to: String, pages: String, dir: File): Done {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        require(given.isNotEmpty()) { "Say which document." }
        val f = given[0]
        val base = f.nameWithoutExtension
        fun out(name: String) = File(dir, name)
        fun pdf(what: File = f): File {
            require(kind(what) == "pdf") { "${what.name} is not a PDF." }
            return what
        }
        fun chosen(): List<Int> {
            require(pages.isNotBlank()) { "Say which pages." }
            return PdfOps.parsePages(pages, PdfOps.pageCount(pdf()))
        }
        when (op) {
            "merge" -> {
                require(given.size > 1) { "Merging needs at least two documents." }
                val o = out("$base merged.pdf")
                PdfOps.merge(given.map { if (kind(it) == "pdf") it else toPdf(ctx, listOf(it), File(dir, ".${it.nameWithoutExtension}.pdf")) }, o)
                dir.listFiles()?.filter { it.name.startsWith(".") }?.forEach { it.delete() }
                return Done(listOf(o), "I merged ${given.size} documents into one PDF with ${PdfOps.pageCount(o)} pages.")
            }
            "split" -> {
                val n = PdfOps.pageCount(pdf())
                val groups = if (pages.isBlank()) (0 until n).map { listOf(it) } else PdfOps.parseGroups(pages, n)
                val files = groups.mapIndexed { i, g -> out("$base part ${i + 1}.pdf").also { PdfOps.pick(f, g, it) } }
                return Done(files, "I split it into ${files.size} PDFs.")
            }
            "pick" -> { val p = chosen(); val o = out("$base pages.pdf"); PdfOps.pick(f, p, o); return Done(listOf(o), "I made a PDF with ${p.size} of its pages.") }
            "drop" -> {
                val p = chosen().toSet()
                val keep = (0 until PdfOps.pageCount(f)).filter { it !in p }
                require(keep.isNotEmpty()) { "That would remove every page." }
                val o = out("$base shorter.pdf"); PdfOps.pick(f, keep, o)
                return Done(listOf(o), "I took out ${p.size} pages; ${keep.size} are left.")
            }
            "rotate" -> {
                val turn = if (to.lowercase(Locale.US).contains("left")) 270 else to.filter { it.isDigit() }.toIntOrNull() ?: 90
                val o = out("$base turned.pdf")
                PdfOps.rotate(pdf(), o, turn, if (pages.isBlank()) null else chosen())
                return Done(listOf(o), "I turned the pages.")
            }
            "compress" -> {
                val o = out("$base small.${kind(f)}")
                if (kind(f) != "pdf") { val (a, b) = OfficeCompress.compress(f, o, 1); return Done(listOf(o), "It went from ${size(a)} to ${size(b)}.") }
                val m = Regex("([\\d.]+)\\s*(kb|mb)", RegexOption.IGNORE_CASE).find(to)
                if (m != null) {
                    val most = (m.groupValues[1].toDouble() * if (m.groupValues[2].equals("mb", true)) 1048576 else 1024).toLong()
                    val note = PdfOps.compressToSize(f, o, most) { }
                    return Done(listOf(o), note.replace(" · ", ", ").replace("→", "to") + ".")
                }
                val smaller = PdfOps.compress(f, o, 1)
                return Done(listOf(o), if (smaller) "It went from ${size(f.length())} to ${size(o.length())}." else "It is already as small as it gets, ${size(f.length())}.")
            }
            "number" -> { val o = out("$base numbered.pdf"); PdfOps.pageNumbers(pdf(), o, 0, 0); return Done(listOf(o), "I added page numbers.") }
            "watermark" -> { require(to.isNotBlank()) { "Say what the watermark should read." }; val o = out("$base marked.pdf"); PdfOps.watermark(pdf(), o, to, 0.25f, true); return Done(listOf(o), "I put the watermark $to on every page.") }
            "replace", "hide" -> {
                require(find.isNotBlank()) { "Say which words." }
                val o = out("$base edited.${kind(f)}")
                var missed = 0
                var under = false
                val n = when (kind(f)) {
                    "docx" -> { val e = DocxEditor(f); val k = if (op == "replace") e.replaceAll(find, to) else e.replaceAll(find, "█".repeat(find.length.coerceAtMost(12))); if (k > 0) e.save(o); k }
                    "pdf" -> edit(f, o, find, if (op == "hide") null else to).let { missed = it.missed; under = it.under; it.done }
                    else -> throw IllegalArgumentException("I can change words in PDF and Word files, not in ${f.name}.")
                }
                require(n > 0) { if (missed > 0) "The words “$find” run over two lines or two styles in ${f.name}, and I can't change that here." else "The words “$find” are not in ${f.name}." }
                val where = "$n ${if (n == 1) "place" else "places"}"
                if (op == "hide") return Done(listOf(o), if (kind(f) == "docx") "I replaced $find with bars in $where." else "I blacked out $find in $where. The pages it was on are pictures now, so it is really gone.")
                val rest = if (missed > 0) " $missed more ${if (missed == 1) "runs" else "run"} over two lines or styles and ${if (missed == 1) "is" else "are"} not changed." else ""
                val old = if (under) " The page looks right, but a program that reads the file can still find the old words under the new ones." else ""
                return Done(listOf(o), "I changed $where.$rest$old")
            }
            "to_pdf" -> { val o = out("$base.pdf"); toPdf(ctx, given, o); return Done(listOf(o), "I made a PDF.") }
            "to_word" -> { val o = out("$base.docx"); OfficeWriter.docx(PdfRead.read(pdf()), o); return Done(listOf(o), "I made a Word file. The layout can differ a little from the PDF.") }
            "to_excel" -> { val o = out("$base.xlsx"); OfficeWriter.xlsx(PdfRead.tables(pdf()), o); return Done(listOf(o), "I made an Excel file. Please check the columns.") }
            "to_text" -> { val o = out("$base.txt"); o.writeText(text(f)); return Done(listOf(o), "I saved the text.") }
            "to_images" -> {
                val files = ArrayList<File>()
                PdfOps.renderPages(pdf(), 150) { i, _, b -> val o = out("$base page ${i + 1}.jpg"); o.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; b.recycle(); files += o }
                return Done(files, "I made ${files.size} pictures.")
            }
            "read" -> { val t = text(f); return Done(emptyList(), if (t.isBlank()) "There is no text in it, so it is probably a scan." else "", t) }
        }
        throw IllegalArgumentException("I can't do “$op” with a document. I can: $ALL.")
    }

    private fun size(b: Long) = if (b >= 1048576) String.format(Locale.US, "%.1f MB", b / 1048576.0) else "${maxOf(1, b / 1024)} KB"

    private fun text(f: File): String = when (kind(f)) {
        "pdf" -> PdfOps.text(f)
        "docx" -> DocxEditor(f).all().joinToString("\n") { it.text }
        "xlsx", "pptx" -> { val t = File.createTempFile("t", ".txt"); try { OfficeWriter.txt(if (kind(f) == "xlsx") OfficeReader.xlsx(f) else OfficeReader.pptx(f), t); t.readText() } finally { t.delete() } }
        else -> f.readText()
    }

    private fun toPdf(ctx: Context, from: List<File>, o: File): File {
        if (from.all { picture(it) }) {
            PdfOps.imagesToPdf(from.map { photo(it) }, o, 1, 18f)
            return o
        }
        val f = from[0]
        val html: String
        var w = 8.5f
        var h = 11f
        when (kind(f)) {
            "html", "htm" -> html = f.readText()
            "docx", "xlsx", "pptx", "txt", "csv", "md" -> {
                val d = when (kind(f)) { "docx" -> OfficeReader.docx(f); "xlsx" -> OfficeReader.xlsx(f); "pptx" -> OfficeReader.pptx(f); else -> OfficeReader.txt(f) }
                html = HtmlWriter.html(d)
                val s = HtmlWriter.pageSizeInches(d); w = s.first; h = s.second
            }
            else -> throw IllegalArgumentException("I can't turn ${f.name} into a PDF.")
        }
        runBlocking { HtmlPdf.render(ctx, o, w, h, html = html) }
        return o
    }

    /** Big photos are read smaller, so that several fit in the memory. */
    private fun photo(f: File): Bitmap {
        val b = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(f)) { d, i, _ ->
            d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            val k = maxOf(i.size.width, i.size.height) / 2400f
            if (k > 1) d.setTargetSize((i.size.width / k).toInt(), (i.size.height / k).toInt())
        }
        return b ?: BitmapFactory.decodeFile(f.path)
    }

    private class Changed(val done: Int, val missed: Int, val under: Boolean = false)

    /** Where the words stand, also when they run over the end of a line: the words of the page that each find covers. */
    private fun places(f: File, find: String): List<List<com.haloapps.pdf.office.PdfWord>> = com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { d ->
        val want = Regex(find.trim().split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
        PdfRead.words(d).groupBy { it.page }.toSortedMap().values.flatMap { ws ->
            val at = IntArray(ws.size)
            val all = StringBuilder()
            ws.forEachIndexed { i, w -> if (i > 0) all.append(' '); at[i] = all.length; all.append(w.text) }
            want.findAll(all).map { m -> ws.filterIndexed { i, w -> at[i] <= m.range.last && at[i] + w.text.length > m.range.first } }.toList()
        }
    }

    /** Changes words in a PDF where they stand, in the same font, size and colour. `to` null: blacks them out for good. */
    private fun edit(f: File, o: File, find: String, to: String?): Changed {
        val ops = ArrayList<PdfEditOp>()
        val all = places(f, find)
        if (to == null) {
            // Whole words are covered, so that no part of a number stays readable.
            for (w in all.flatten()) ops += PdfEditOp.Cover(w.page, w.x - 1f, w.baseline - w.size * 0.95f, w.right + 1f, w.baseline + w.size * 0.3f, 0xFF000000.toInt())
            if (ops.isNotEmpty()) PdfEdit.apply(f, ops, o, flatten = true)
            return Changed(all.size, 0)
        }
        // First inside the text itself, then over what is left.
        val inside = try { InPlace.replace(f, o, find, to, PdfEdit.lines(f).groupBy({ it.page }, { it.text })) } catch (e: Exception) { android.util.Log.w("halo", "in place", e); 0 }
        if (inside > 0 && inside >= all.size) return Changed(inside, 0)
        val left = if (inside > 0) File(o.parentFile, ".left.pdf").also { o.copyTo(it, true) } else f
        // The new words may contain the old ones; what is changed already must not be changed again.
        if (inside > 0 && to.contains(find, true)) { left.delete(); return Changed(inside, all.size - inside) }
        var n = 0
        var page = -1
        var shot: Bitmap? = null
        val info = PdfEdit.pages(left)
        val want = Regex(Regex.escape(find), RegexOption.IGNORE_CASE)
        for (l in PdfEdit.lines(left)) {
            val times = want.findAll(l.text).count()
            if (times == 0) continue
            n += times
            if (l.page != page) { shot?.recycle(); shot = EditUtil.renderPage(left, l.page, 1200); page = l.page }
            val k = 1200f / info[l.page].width
            val paper = EditUtil.background(shot!!, (l.x * k).toInt(), (l.top * k).toInt(), (l.right * k).toInt(), (l.bottom * k).toInt())
            ops += PdfEditOp.Cover(l.page, l.x - 0.5f, l.top, l.right + 0.5f, l.bottom, paper)
            ops += PdfEditOp.Text(l.page, l.text.replace(want, Regex.escapeReplacement(to)), l.x, l.baseline, l.size, l.color, FontChoice.ORIGINAL, l.rawFont, l.bold, l.italic)
        }
        shot?.recycle()
        if (n > 0) PdfEdit.apply(left, ops, o, flatten = false)
        if (inside > 0) left.delete()
        return Changed(n + inside, maxOf(0, all.size - n - inside), n > 0)
    }
}
