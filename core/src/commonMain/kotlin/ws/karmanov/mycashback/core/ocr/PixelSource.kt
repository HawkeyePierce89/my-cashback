package ws.karmanov.mycashback.core.ocr

/**
 * Read access to the pixels of one decoded, upright screenshot. The platforms only supply pixels;
 * everything measured on them ([LineBrightness]) is common code.
 *
 * Pixels are 8-bit sRGB: an image tagged with another profile is colour-converted to sRGB when it is
 * decoded, and an untagged one is read as sRGB (see `docs/parser-input.md`).
 */
interface PixelSource {
    /** The image width in pixels. */
    val width: Int

    /** The image height in pixels. */
    val height: Int

    /**
     * Copies the rect `[left, left + width) × [top, top + height)` into [into], row-major, top row
     * first: the pixel at `(left + x, top + y)` goes to `into[y * width + x]` as `0xAARRGGBB`. Alpha is
     * ignored. The rect lies inside the image, and [into] holds at least `width * height` values.
     */
    fun readArgb(left: Int, top: Int, width: Int, height: Int, into: IntArray)
}

/**
 * A rect in image pixels, top-left origin, `left < right` and `top < bottom` when valid. Engines
 * report lines in these units before [OcrPageBuilder] normalises them.
 */
data class PixelRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    /** Moves the rect down by [dy] pixels, e.g. from a tile's coordinates to the whole image's. */
    fun offsetY(dy: Double): PixelRect = PixelRect(left, top + dy, right, bottom + dy)

    companion object {
        /**
         * The bounding rectangle of a quadrilateral (or any polygon) given as `x0, y0, x1, y1, …`, as
         * PaddleOCR reports its boxes. Null for no points or an odd number of values.
         */
        fun boundingQuad(vararg xy: Double): PixelRect? {
            if (xy.isEmpty() || xy.size % 2 != 0) return null
            var left = Double.POSITIVE_INFINITY
            var top = Double.POSITIVE_INFINITY
            var right = Double.NEGATIVE_INFINITY
            var bottom = Double.NEGATIVE_INFINITY
            for (i in xy.indices step 2) {
                left = minOf(left, xy[i])
                right = maxOf(right, xy[i])
                top = minOf(top, xy[i + 1])
                bottom = maxOf(bottom, xy[i + 1])
            }
            return PixelRect(left, top, right, bottom)
        }
    }
}
