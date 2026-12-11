package ws.karmanov.mycashback.core.ocr

import kotlin.test.assertTrue

/**
 * An in-memory [PixelSource] over `0xAARRGGBB` pixels, row-major. It records every read and fails
 * one that leaves the image, so tests can check which region was read.
 */
class ArrayPixels(override val width: Int, override val height: Int, private val argb: IntArray) : PixelSource {
    val reads = mutableListOf<List<Int>>()

    override fun readArgb(left: Int, top: Int, width: Int, height: Int, into: IntArray) {
        reads += listOf(left, top, width, height)
        assertTrue(left >= 0 && top >= 0 && width > 0 && height > 0, "read $left,$top ${width}x$height")
        assertTrue(left + width <= this.width && top + height <= this.height, "read outside the image")
        for (y in 0 until height) {
            for (x in 0 until width) into[y * width + x] = argb[(top + y) * this.width + left + x]
        }
    }

    companion object {
        /** An image filled with [background], with [paint] applied per pixel. */
        fun of(width: Int, height: Int, background: Int, paint: (x: Int, y: Int) -> Int? = { _, _ -> null }) =
            ArrayPixels(width, height, IntArray(width * height) { paint(it % width, it / width) ?: background })

        /** One row of grey pixels with the given 0..255 levels. */
        fun greyRow(vararg levels: Int) = ArrayPixels(levels.size, 1, IntArray(levels.size) { grey(levels[it]) })

        fun grey(level: Int): Int = rgb(level, level, level)

        fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
