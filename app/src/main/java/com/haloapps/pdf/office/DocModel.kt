package com.haloapps.pdf.office

/**
 * One in-between model for every document format. Readers turn Word / PowerPoint / Excel /
 * PDF / text into this; writers turn it back into any format. So every format converts to
 * every other format through the same path.
 *
 * Pure Kotlin + JDK only (java.util.zip, javax.xml) so it is unit-testable off the phone.
 */
data class Run(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val sizePt: Float? = null,
    val color: String? = null,   // RRGGBB
    val font: String? = null
)

enum class Align { LEFT, CENTER, RIGHT, JUSTIFY }

sealed class Block

data class Para(
    val runs: List<Run>,
    val heading: Int = 0,        // 0 = body text, 1..3 = heading level
    val align: Align = Align.LEFT,
    val bullet: Boolean = false
) : Block() {
    val text: String get() = runs.joinToString("") { it.text }
}

data class Cell(val paras: List<Para>, val fill: String? = null, val bold: Boolean = false) {
    val text: String get() = paras.joinToString("\n") { it.text }

    companion object {
        fun of(text: String, bold: Boolean = false) = Cell(listOf(Para(listOf(Run(text, bold = bold)))), bold = bold)
    }
}

data class Table(val rows: List<List<Cell>>, val colWidths: List<Float>? = null) : Block() {
    val cols: Int get() = rows.maxOfOrNull { it.size } ?: 0
}

class Picture(val bytes: ByteArray, val ext: String, val widthPx: Int, val heightPx: Int) : Block() {
    val mime: String get() = if (ext == "png") "image/png" else "image/jpeg"
}

object PageBreak : Block()

/** A positioned box on a slide; x/y/w/h are fractions of the slide (0..1). */
data class Shape(
    val x: Float, val y: Float, val w: Float, val h: Float,
    val paras: List<Para> = emptyList(),
    val picture: Picture? = null,
    val table: Table? = null,
    val fill: String? = null,
    val isTitle: Boolean = false
)

enum class SectionKind { PAGE, SLIDE, SHEET }

data class Section(
    val kind: SectionKind,
    val name: String,
    val blocks: List<Block>,
    val shapes: List<Shape> = emptyList(),
    val background: String? = null
)

data class Doc(
    val sections: List<Section>,
    val title: String = "",
    // Page geometry in inches (Word / PDF) …
    val pageW: Float = 8.5f,
    val pageH: Float = 11f,
    val margin: Float = 1f,
    // … and slide size in inches (PowerPoint).
    val slideW: Float = 13.333f,
    val slideH: Float = 7.5f
) {
    val allBlocks: List<Block> get() = sections.flatMap { it.blocks }
}

/** Reads width/height from PNG, JPEG or GIF bytes without decoding the picture. */
object ImageInfo {
    fun size(b: ByteArray): Pair<Int, Int> {
        try {
            if (b.size > 24 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()) {
                return int32(b, 16) to int32(b, 20)
            }
            if (b.size > 10 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte()) {
                return ((b[6].toInt() and 255) or ((b[7].toInt() and 255) shl 8)) to
                    ((b[8].toInt() and 255) or ((b[9].toInt() and 255) shl 8))
            }
            if (b.size > 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) {
                var i = 2
                while (i + 9 < b.size) {
                    if (b[i] != 0xFF.toByte()) { i++; continue }
                    val marker = b[i + 1].toInt() and 255
                    val len = ((b[i + 2].toInt() and 255) shl 8) or (b[i + 3].toInt() and 255)
                    if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                        val h = ((b[i + 5].toInt() and 255) shl 8) or (b[i + 6].toInt() and 255)
                        val w = ((b[i + 7].toInt() and 255) shl 8) or (b[i + 8].toInt() and 255)
                        return w to h
                    }
                    i += 2 + len
                }
            }
        } catch (_: Exception) {
        }
        return 0 to 0
    }

    fun ext(b: ByteArray): String = when {
        b.size > 3 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png"
        b.size > 3 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() -> "gif"
        else -> "jpeg"
    }

    private fun int32(b: ByteArray, o: Int) =
        ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or
            ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)

    fun picture(bytes: ByteArray): Picture {
        val (w, h) = size(bytes)
        return Picture(bytes, ext(bytes), w, h)
    }
}
