package ws.karmanov.mycashback.core.ocr

import ws.karmanov.mycashback.core.parser.Box
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The brightness of an OCR line: the contrast of its text against its own box background, exactly
 * as `docs/parser-input.md` defines it and as `tools/fixtures/fixturegen.swift` measured the
 * committed fixtures.
 */
object LineBrightness {

    /**
     * Measures [box] (normalised, top-left origin) on [pixels]:
     * 1. the pixel rect runs from `floor(left × width)` to `ceil(right × width)` and from
     *    `floor(top × height)` to `ceil(bottom × height)`, ends exclusive, clipped to the image;
     * 2. every pixel's luminance is `Y = 0.2126 R + 0.7152 G + 0.0722 B` with channels on `0..1`;
     * 3. the background is the median `Y`, the mean of the two middle values for an even count;
     * 4. the text pixels are the `max(1, n / 5)` pixels farthest from the background, and the result
     *    is the mean of their distance to it.
     *
     * Only the box region is read, so memory is bounded by the box, not by the image. Returns null
     * when the rect is empty or the box is not finite.
     */
    fun measure(pixels: PixelSource, box: Box): Double? {
        val rect = pixelRect(box, pixels.width, pixels.height) ?: return null
        val w = rect.right - rect.left
        val h = rect.bottom - rect.top
        val n = w * h
        val argb = IntArray(n)
        pixels.readArgb(rect.left, rect.top, w, h, argb)
        val ys = DoubleArray(n) { luminance(argb[it]) }
        val sorted = ys.sortedArray()
        val background = if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2
        val deviations = DoubleArray(n) { abs(ys[it] - background) }
        deviations.sort()
        val k = max(1, n / 5)
        // Sum from the largest deviation down, in the order the fixture tool sums.
        var sum = 0.0
        for (i in n - 1 downTo n - k) sum += deviations[i]
        return sum / k
    }

    /** Relative luminance of one `0xAARRGGBB` pixel, on `0..1`, without linearisation. */
    internal fun luminance(argb: Int): Double {
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** The whole-pixel rect of [box] on a `width × height` image, ends exclusive; null when empty. */
    internal fun pixelRect(box: Box, width: Int, height: Int): IntRect? {
        if (width <= 0 || height <= 0) return null
        if (!box.left.isFinite() || !box.top.isFinite() || !box.right.isFinite() || !box.bottom.isFinite()) return null
        val left = max(0.0, floor(box.left * width))
        val right = min(width.toDouble(), ceil(box.right * width))
        val top = max(0.0, floor(box.top * height))
        val bottom = min(height.toDouble(), ceil(box.bottom * height))
        if (right <= left || bottom <= top) return null
        return IntRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
    }

    /** A whole-pixel rect, ends exclusive. */
    internal data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
}
