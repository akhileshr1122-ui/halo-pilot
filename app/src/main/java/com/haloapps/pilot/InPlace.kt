package com.haloapps.pilot

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Changes words inside the text of a PDF itself, so that nothing of the old words is left in the file. That only goes where a whole
 * line is one piece of text in a font that has all the letters; elsewhere the new line has to be painted over the old one.
 */
object InPlace {
    private fun read(font: PDFont, b: ByteArray): String {
        val i = ByteArrayInputStream(b)
        val s = StringBuilder()
        while (i.available() > 0) { val code = font.readCode(i); s.append(font.toUnicode(code) ?: return "") }
        return s.toString()
    }
    private fun plain(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private class Piece(val at: Int, val font: PDFont, val text: String)

    /** Every shown text of the page with its font. `at`: the place of the operator in the tokens. */
    private fun pieces(page: PDPage, tokens: List<Any>): List<Piece> {
        val out = ArrayList<Piece>()
        var font: PDFont? = null
        val fonts = ArrayDeque<PDFont?>()
        for ((n, t) in tokens.withIndex()) {
            if (t !is Operator) continue
            when (t.name) {
                "q" -> fonts.addLast(font)
                "Q" -> font = if (fonts.isEmpty()) null else fonts.removeLast()
                "Tf" -> font = (tokens.getOrNull(n - 2) as? COSName)?.let { try { page.resources.getFont(it) } catch (_: Exception) { null } }
                "Tj", "TJ" -> {
                    val f = font ?: continue
                    val s = when (val a = tokens.getOrNull(n - 1)) { is COSString -> read(f, a.bytes); is COSArray -> a.toList().filterIsInstance<COSString>().joinToString("") { read(f, it.bytes) }; else -> "" }
                    if (s.isNotEmpty()) out += Piece(n, f, s)
                }
            }
        }
        return out
    }

    /** `lines`: the lines as they are seen on each page, to know which pieces are a whole line. How many places were changed; they are in `out` then. */
    fun replace(src: File, out: File, find: String, to: String, lines: Map<Int, List<String>>): Int {
        val want = Regex(Regex.escape(find), RegexOption.IGNORE_CASE)
        var done = 0
        PDDocument.load(src).use { doc ->
            for (n in 0 until doc.numberOfPages) {
                val whole = lines[n].orEmpty().map(::plain).toSet()
                if (whole.none { want.containsMatchIn(it) }) continue
                val page = doc.getPage(n)
                val parser = PDFStreamParser(page)
                parser.parse()
                val tokens = ArrayList<Any>(parser.tokens)
                val all = try { pieces(page, tokens) } catch (_: Exception) { continue }
                // A font can hold only the letters that were used with it.
                val has = all.groupBy { it.font.name }.mapValues { (_, l) -> l.flatMap { it.text.toList() }.toSet() }
                var here = 0
                for (p in all) {
                    val times = want.findAll(p.text).count()
                    if (times == 0 || plain(p.text) !in whole) continue
                    val cut = p.font.name?.matches(Regex("^[A-Z]{6}\\+.*")) == true
                    if (cut && !to.all { it in has[p.font.name].orEmpty() }) continue
                    val text = want.replace(p.text, Regex.escapeReplacement(to))
                    val bytes = try { p.font.encode(text) } catch (_: Exception) { continue }
                    if (read(p.font, bytes) != text) continue
                    tokens[p.at - 1] = COSString(bytes)
                    tokens[p.at] = Operator.getOperator("Tj")
                    here += times
                }
                if (here == 0) continue
                val stream = PDStream(doc)
                stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(tokens) }
                page.setContents(stream)
                done += here
            }
            if (done > 0) doc.save(out)
        }
        return done
    }
}
