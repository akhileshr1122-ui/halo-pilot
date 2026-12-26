package com.haloapps.pdf.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.IdentityHashMap
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** All PDF work runs on the phone with PDFBox and Android's PdfRenderer — nothing is uploaded. */
object PdfOps {

    private val MEM: MemoryUsageSetting get() = MemoryUsageSetting.setupMixed(64L * 1024 * 1024)

    fun pageCount(f: File): Int = PDDocument.load(f).use { it.numberOfPages }

    // ---------- page ranges ----------

    /** "1-3, 5, 8-10" → zero-based page indices, in the order written. */
    fun parsePages(text: String, count: Int): List<Int> =
        parseGroups(text, count).flatten().distinct()

    /** Each comma-separated part becomes a group: "1-3, 4-6" → [[0,1,2],[3,4,5]]. */
    fun parseGroups(text: String, count: Int): List<List<Int>> {
        val groups = mutableListOf<List<Int>>()
        for (raw in text.split(',', ';')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val pieces = part.split('-').map { it.trim() }
            val a: Int
            val b: Int
            if (pieces.size == 1) {
                a = pieces[0].toIntOrNull() ?: throw IllegalArgumentException("\"$part\" isn't a page number")
                b = a
            } else if (pieces.size == 2) {
                a = pieces[0].toIntOrNull() ?: throw IllegalArgumentException("\"$part\" isn't a page range")
                b = if (pieces[1].isEmpty() || pieces[1].equals("end", true)) count
                else pieces[1].toIntOrNull() ?: throw IllegalArgumentException("\"$part\" isn't a page range")
            } else throw IllegalArgumentException("\"$part\" isn't a page range")
            if (a < 1 || b < 1 || a > count || b > count) {
                throw IllegalArgumentException("Page $part is outside 1–$count")
            }
            groups += if (a <= b) (a..b).map { it - 1 } else (a downTo b).map { it - 1 }
        }
        if (groups.isEmpty()) throw IllegalArgumentException("Type the pages, for example 1-3, 5")
        return groups
    }

    // ---------- organize ----------

    fun merge(files: List<File>, out: File) {
        val m = PDFMergerUtility()
        files.forEach { m.addSource(it) }
        m.destinationFileName = out.absolutePath
        m.mergeDocuments(MEM)
    }

    /** Writes the given pages (zero-based, in order; repeats allowed) into a new PDF. */
    fun pick(src: File, pages: List<Int>, out: File, extraRotation: Map<Int, Int> = emptyMap()) {
        PDDocument.load(src, MEM).use { doc ->
            PDDocument().use { nd ->
                for (i in pages) {
                    val p = nd.importPage(doc.getPage(i))
                    val r = extraRotation[i] ?: 0
                    if (r != 0) p.rotation = norm(p.rotation + r)
                }
                nd.save(out)
            }
        }
    }

    fun rotate(src: File, out: File, degrees: Int, pages: List<Int>? = null) {
        PDDocument.load(src, MEM).use { doc ->
            doc.pages.forEachIndexed { i, page ->
                if (pages == null || i in pages) page.rotation = norm(page.rotation + degrees)
            }
            doc.save(out)
        }
    }

    private fun norm(r: Int) = ((r % 360) + 360) % 360

    // ---------- optimize ----------

    /**
     * Re-encodes the pictures inside the PDF at a lower quality / size.
     * level 0 = less compression, 1 = recommended, 2 = extreme.
     * Text and vector graphics stay sharp and selectable.
     */
    fun compress(src: File, out: File, level: Int): Boolean {
        val quality = floatArrayOf(0.75f, 0.55f, 0.35f)[level.coerceIn(0, 2)]
        val maxDim = intArrayOf(2400, 1600, 1100)[level.coerceIn(0, 2)]
        PDDocument.load(src, MEM).use { doc ->
            val done = IdentityHashMap<COSBase, PDImageXObject>()
            for (page in doc.pages) {
                val res = page.resources ?: continue
                for (name in res.xObjectNames.toList()) {
                    val xo = try { res.getXObject(name) } catch (_: Exception) { null }
                    if (xo !is PDImageXObject) continue
                    try {
                        val key: COSBase = xo.cosObject
                        val cached = done[key]
                        if (cached != null) { res.put(name, cached); continue }
                        if (xo.isStencil || xo.softMask != null) continue
                        val bmp: Bitmap = xo.image ?: continue
                        val big = max(bmp.width, bmp.height)
                        val scaled = if (big > maxDim) {
                            val f = maxDim.toFloat() / big
                            Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * f).roundToInt()), max(1, (bmp.height * f).roundToInt()), true)
                        } else bmp
                        val jpg = JPEGFactory.createFromImage(doc, scaled, quality)
                        done[key] = jpg
                        res.put(name, jpg)
                    } catch (_: Throwable) {
                        // Leave pictures we can't read untouched.
                    }
                }
            }
            doc.save(out)
        }
        if (out.length() >= src.length()) {
            src.copyTo(out, overwrite = true)
            return false
        }
        return true
    }

    /**
     * Gets a PDF under [maxBytes] (for upload limits like "PDF under 200 KB").
     * First tries normal compression (text stays selectable); if that isn't enough, turns pages
     * into pictures at lower and lower quality. Returns a note for the user.
     */
    fun compressToSize(src: File, out: File, maxBytes: Long, onStep: (String) -> Unit): String {
        if (src.length() <= maxBytes) { src.copyTo(out, true); return "Already under the limit (${src.length() / 1024} KB)" }
        for (level in 0..2) {
            onStep("Compressing pictures (step ${level + 1})…")
            compress(src, out, level)
            if (out.length() <= maxBytes) return "${src.length() / 1024} KB → ${out.length() / 1024} KB · text still selectable"
        }
        val tries = listOf(150 to 0.70f, 120 to 0.60f, 100 to 0.50f, 85 to 0.42f, 72 to 0.35f, 60 to 0.30f, 50 to 0.25f)
        for ((dpi, q) in tries) {
            onStep("Shrinking pages to $dpi dpi…")
            PDDocument().use { nd ->
                renderPages(src, dpi) { _, _, bmp ->
                    val w = bmp.width * 72f / dpi
                    val h = bmp.height * 72f / dpi
                    val page = PDPage(PDRectangle(w, h))
                    nd.addPage(page)
                    val img = JPEGFactory.createFromImage(nd, bmp, q)
                    PDPageContentStream(nd, page).use { cs -> cs.drawImage(img, 0f, 0f, w, h) }
                    bmp.recycle()
                }
                nd.save(out)
            }
            if (out.length() <= maxBytes) return "${src.length() / 1024} KB → ${out.length() / 1024} KB · pages saved as pictures at $dpi dpi, so text can't be selected"
        }
        return "Smallest possible: ${out.length() / 1024} KB — still over the limit. Try splitting the PDF into parts."
    }

    /**
     * Changes every page to [w] × [h] points (portrait; landscape pages get the landscape size),
     * scaling and centring the content so nothing is cut off.
     */
    fun resizePages(src: File, out: File, w: Float, h: Float) {
        PDDocument.load(src, MEM).use { doc ->
            for (page in doc.pages) {
                val b = page.cropBox
                val turned = page.rotation % 180 != 0
                val shownLandscape = if (turned) b.height > b.width else b.width > b.height
                // target in the page's own (unrotated) coordinates
                var tw = if (shownLandscape) max(w, h) else min(w, h)
                var th = if (shownLandscape) min(w, h) else max(w, h)
                if (turned) { val t = tw; tw = th; th = t }
                val s = min(tw / b.width, th / b.height)
                val dx = (tw - b.width * s) / 2f - b.lowerLeftX * s
                val dy = (th - b.height * s) / 2f - b.lowerLeftY * s
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.PREPEND, true, false).use { cs ->
                    cs.transform(Matrix(s, 0f, 0f, s, dx, dy))
                }
                val box = PDRectangle(tw, th)
                page.mediaBox = box
                page.cropBox = box
                page.trimBox = box
                page.bleedBox = box
                page.artBox = box
            }
            doc.save(out)
        }
    }

    // ---------- edit ----------

    /** position 0 = bottom centre, 1 = bottom right, 2 = top right. style 0 = "3", 1 = "Page 3 of 9". */
    fun pageNumbers(src: File, out: File, position: Int, style: Int, startAt: Int = 1) {
        PDDocument.load(src, MEM).use { doc ->
            val n = doc.numberOfPages
            val font = PDType1Font.HELVETICA
            val size = 10f
            doc.pages.forEachIndexed { i, page ->
                val box = page.cropBox
                val num = i + startAt
                val text = if (style == 0) "$num" else "Page $num of ${n + startAt - 1}"
                val tw = font.getStringWidth(text) / 1000f * size
                val x = if (position == 0) box.lowerLeftX + (box.width - tw) / 2f else box.upperRightX - tw - 28f
                val y = if (position == 2) box.upperRightY - 28f else box.lowerLeftY + 20f
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setNonStrokingColor(PDColor(floatArrayOf(0.2f, 0.2f, 0.22f), PDDeviceRGB.INSTANCE))
                    cs.newLineAtOffset(x, y)
                    cs.showText(text)
                    cs.endText()
                }
            }
            doc.save(out)
        }
    }

    fun watermark(src: File, out: File, text: String, opacity: Float, diagonal: Boolean) {
        val clean = text.filter { it.code in 32..126 }.ifBlank { "WATERMARK" }
        PDDocument.load(src, MEM).use { doc ->
            val font = PDType1Font.HELVETICA_BOLD
            for (page in doc.pages) {
                val box = page.cropBox
                val w = box.width
                val h = box.height
                val cx = box.lowerLeftX + w / 2f
                val cy = box.lowerLeftY + h / 2f
                val target = if (diagonal) kotlin.math.sqrt(w * w + h * h) * 0.7f else w * 0.8f
                val unit = font.getStringWidth(clean) / 1000f
                val fs = min(target / max(unit, 0.01f), h / 5f)
                val tw = unit * fs
                val gs = PDExtendedGraphicsState()
                gs.setNonStrokingAlphaConstant(opacity.coerceIn(0.05f, 1f))
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.setGraphicsStateParameters(gs)
                    cs.setNonStrokingColor(PDColor(floatArrayOf(0.90f, 0.22f, 0.27f), PDDeviceRGB.INSTANCE))
                    cs.beginText()
                    cs.setFont(font, fs)
                    if (diagonal) {
                        cs.setTextMatrix(Matrix.getRotateInstance(atan2(h, w).toDouble(), cx, cy))
                        cs.newLineAtOffset(-tw / 2f, -fs / 3f)
                    } else {
                        cs.newLineAtOffset(cx - tw / 2f, cy - fs / 3f)
                    }
                    cs.showText(clean)
                    cs.endText()
                    cs.restoreGraphicsState()
                }
            }
            doc.save(out)
        }
    }

    /** Trims the same margin (in millimetres) from every side of every page. */
    fun crop(src: File, out: File, mm: Float) {
        val pt = mm * 72f / 25.4f
        PDDocument.load(src, MEM).use { doc ->
            for (page in doc.pages) {
                val b = page.cropBox
                if (b.width > 2 * pt + 36 && b.height > 2 * pt + 36) {
                    page.cropBox = PDRectangle(b.lowerLeftX + pt, b.lowerLeftY + pt, b.width - 2 * pt, b.height - 2 * pt)
                }
            }
            doc.save(out)
        }
    }

    /** pages: 0 = first, 1 = last, 2 = all. The signature goes in the bottom-right corner. */
    fun sign(src: File, out: File, signature: Bitmap, pages: Int) {
        PDDocument.load(src, MEM).use { doc ->
            val img = LosslessFactory.createFromImage(doc, signature)
            val n = doc.numberOfPages
            val targets = when (pages) { 0 -> listOf(0); 1 -> listOf(n - 1); else -> (0 until n).toList() }
            for (i in targets) {
                val page: PDPage = doc.getPage(i)
                val b = page.cropBox
                val w = b.width * 0.30f
                val h = w * signature.height / signature.width
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.drawImage(img, b.upperRightX - w - 36f, b.lowerLeftY + 36f, w, h)
                }
            }
            doc.save(out)
        }
    }

    // ---------- security ----------

    fun protect(src: File, out: File, password: String) {
        PDDocument.load(src, MEM).use { doc ->
            val policy = StandardProtectionPolicy(password, password, AccessPermission())
            policy.encryptionKeyLength = 128
            doc.protect(policy)
            doc.save(out)
        }
    }

    fun unlock(src: File, out: File, password: String) {
        PDDocument.load(src, password, MEM).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(out)
        }
    }

    // ---------- convert ----------

    fun text(src: File): String = PDDocument.load(src, MEM).use { PDFTextStripper().getText(it) }

    /** pageSize 0 = same as photo, 1 = A4, 2 = US Letter. margin in points. */
    fun imagesToPdf(images: List<Bitmap>, out: File, pageSize: Int, margin: Float) {
        PDDocument().use { doc ->
            for (bmp in images) {
                val landscape = bmp.width > bmp.height
                val rect = when (pageSize) {
                    1 -> if (landscape) PDRectangle(842f, 595f) else PDRectangle(595f, 842f)
                    2 -> if (landscape) PDRectangle(792f, 612f) else PDRectangle(612f, 792f)
                    else -> {
                        val f = 842f / max(bmp.width, bmp.height)
                        PDRectangle(bmp.width * f + 2 * margin, bmp.height * f + 2 * margin)
                    }
                }
                val page = PDPage(rect)
                doc.addPage(page)
                val img = JPEGFactory.createFromImage(doc, flattenWhite(bmp), 0.88f)
                val aw = rect.width - 2 * margin
                val ah = rect.height - 2 * margin
                val s = min(aw / bmp.width, ah / bmp.height)
                val dw = bmp.width * s
                val dh = bmp.height * s
                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(img, (rect.width - dw) / 2f, (rect.height - dh) / 2f, dw, dh)
                }
            }
            doc.save(out)
        }
    }

    private fun flattenWhite(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(o)
        c.drawColor(Color.WHITE)
        c.drawBitmap(b, 0f, 0f, null)
        return o
    }

    /** Renders each page to a bitmap and hands it to [each]. Long side is capped at 4000 px. */
    fun renderPages(src: File, dpi: Int, each: (index: Int, count: Int, bmp: Bitmap) -> Unit) {
        ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                for (i in 0 until r.pageCount) {
                    r.openPage(i).use { p ->
                        var w = p.width * dpi / 72
                        var h = p.height * dpi / 72
                        val big = max(w, h)
                        if (big > 4000) {
                            w = w * 4000 / big
                            h = h * 4000 / big
                        }
                        val bmp = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        each(i, r.pageCount, bmp)
                    }
                }
            }
        }
    }

    /** Small page previews for the Organize screen. */
    fun thumbnails(src: File, width: Int): List<Bitmap> {
        val list = mutableListOf<Bitmap>()
        ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                for (i in 0 until r.pageCount) {
                    r.openPage(i).use { p ->
                        val h = max(1, p.height * width / max(1, p.width))
                        val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        list += bmp
                    }
                }
            }
        }
        return list
    }
}
