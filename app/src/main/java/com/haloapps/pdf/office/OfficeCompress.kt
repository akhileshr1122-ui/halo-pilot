package com.haloapps.pdf.office

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max

/**
 * Makes Word / PowerPoint / Excel files smaller by shrinking the pictures inside them.
 * Pictures keep their size on the page (that is stored separately), only their pixels shrink.
 * File names and types stay the same, so Office opens the result normally.
 */
object OfficeCompress {

    /** level 0 = light, 1 = recommended, 2 = strong. Returns (before, after) sizes. */
    fun compress(src: File, out: File, level: Int, onStep: (String) -> Unit = {}): Pair<Long, Long> {
        val maxDim = intArrayOf(2400, 1600, 1000)[level.coerceIn(0, 2)]
        val quality = intArrayOf(80, 68, 52)[level.coerceIn(0, 2)]
        val pkg = Pkg.read(src)
        val media = pkg.entries.keys.filter { k ->
            val l = k.lowercase(Locale.US)
            (l.startsWith("word/media/") || l.startsWith("ppt/media/") || l.startsWith("xl/media/")) &&
                (l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png"))
        }
        var n = 0
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.setLevel(Deflater.BEST_COMPRESSION)
            for ((name, data) in pkg.entries) {
                var bytes = data
                if (name in media) {
                    n++
                    onStep("Picture $n of ${media.size}…")
                    bytes = shrink(name, data, maxDim, quality) ?: data
                }
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        if (out.length() >= src.length()) src.copyTo(out, overwrite = true)
        return src.length() to out.length()
    }

    private fun shrink(name: String, data: ByteArray, maxDim: Int, quality: Int): ByteArray? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            if (opts.outWidth <= 0) return null
            var sample = 1
            while (max(opts.outWidth, opts.outHeight) / (sample * 2) >= maxDim) sample *= 2
            var bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val big = max(bmp.width, bmp.height)
            if (big > maxDim) bmp = Bitmap.createScaledBitmap(bmp, max(1, bmp.width * maxDim / big), max(1, bmp.height * maxDim / big), true)
            val bos = ByteArrayOutputStream()
            val png = name.lowercase(Locale.US).endsWith(".png")
            // PNG stays PNG (it may have transparency); JPEG is re-encoded at a lower quality.
            bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, if (png) 100 else quality, bos)
            val outBytes = bos.toByteArray()
            if (outBytes.size < data.size) outBytes else null
        } catch (_: Throwable) {
            null
        }
    }
}
