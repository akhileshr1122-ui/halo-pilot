package com.haloapps.pdf.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object EditUtil {

    fun renderPage(f: File, index: Int, widthPx: Int): Bitmap =
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                r.openPage(index).use { p ->
                    val h = max(1, p.height * widthPx / max(1, p.width))
                    val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }

    /** Median colour of the pixels just outside a box — the paper / background colour. */
    fun background(b: Bitmap, l: Int, t: Int, r: Int, btm: Int): Int {
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        fun take(x: Int, y: Int) {
            if (x < 0 || y < 0 || x >= b.width || y >= b.height) return
            val c = b.getPixel(x, y)
            rs += Color.red(c); gs += Color.green(c); bs += Color.blue(c)
        }
        val pad = 2
        val stepX = max(1, (r - l) / 40)
        val stepY = max(1, (btm - t) / 12)
        var x = l - pad
        while (x <= r + pad) { take(x, t - pad); take(x, btm + pad); x += stepX }
        var y = t - pad
        while (y <= btm + pad) { take(l - pad, y); take(r + pad, y); y += stepY }
        if (rs.isEmpty()) return Color.WHITE
        rs.sort(); gs.sort(); bs.sort()
        return Color.rgb(rs[rs.size / 2], gs[gs.size / 2], bs[bs.size / 2])
    }

    /** The ink colour inside a box: the average of the pixels least like the background. */
    fun inkColor(b: Bitmap, l: Int, t: Int, r: Int, btm: Int, bg: Int): Int {
        val ll = l.coerceIn(0, b.width - 1); val rr = r.coerceIn(0, b.width - 1)
        val tt = t.coerceIn(0, b.height - 1); val bb = btm.coerceIn(0, b.height - 1)
        if (rr <= ll || bb <= tt) return Color.BLACK
        data class P(val c: Int, val d: Double)
        val list = ArrayList<P>()
        val step = max(1, ((rr - ll) * (bb - tt) / 6000.0).let { sqrt(it) }.roundToInt())
        var y = tt
        while (y <= bb) {
            var x = ll
            while (x <= rr) {
                val c = b.getPixel(x, y)
                val dr = Color.red(c) - Color.red(bg); val dg = Color.green(c) - Color.green(bg); val db = Color.blue(c) - Color.blue(bg)
                list += P(c, sqrt((dr * dr + dg * dg + db * db).toDouble()))
                x += step
            }
            y += step
        }
        if (list.isEmpty()) return Color.BLACK
        list.sortByDescending { it.d }
        val top = list.take(max(1, list.size / 7)).filter { it.d > 60 }
        if (top.isEmpty()) return Color.BLACK
        return Color.rgb(top.map { Color.red(it.c) }.average().roundToInt(), top.map { Color.green(it.c) }.average().roundToInt(), top.map { Color.blue(it.c) }.average().roundToInt())
    }

    fun parseHex(s: String): Int? {
        val h = s.trim().removePrefix("#")
        if (h.length != 6) return null
        return h.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() }
    }

    fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)

    @Suppress("unused")
    fun clampRect(v: Int, lo: Int, hi: Int) = min(hi, max(lo, v))
}
