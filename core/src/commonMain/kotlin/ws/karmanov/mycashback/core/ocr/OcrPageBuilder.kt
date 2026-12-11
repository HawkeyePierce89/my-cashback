package ws.karmanov.mycashback.core.ocr

import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrLine
import ws.karmanov.mycashback.core.parser.OcrPage

/**
 * One line as an OCR engine reports it, before normalisation.
 *
 * @property text the recognised text.
 * @property rect the line's box in pixels of the oriented original image (for a quadrilateral, its
 *   bounding rectangle, see [PixelRect.boundingQuad]).
 * @property confidence the engine's confidence, any range; it is clamped to `[0, 1]`.
 */
data class EngineLine(
    val text: String,
    val rect: PixelRect,
    val confidence: Double,
)

/** Turns engine output into the parser's [OcrPage], the same way on every platform. */
object OcrPageBuilder {

    /**
     * Builds the page of one screenshot.
     *
     * @param imageWidth the width of the oriented original image, the space of every [EngineLine.rect].
     * @param imageHeight its height.
     * @param lines the engine's lines, kept in this order.
     * @param pixels the decoded image for [LineBrightness]; it may be a scaled copy of the original,
     *   because brightness is measured on the normalised box. Null leaves every brightness unknown.
     *
     * Each box is divided by the image size and clamped to `[0, 1]`; a line whose box is not finite
     * or has no area after clamping is dropped. A non-finite confidence becomes 0.
     */
    fun build(imageWidth: Int, imageHeight: Int, lines: List<EngineLine>, pixels: PixelSource?): OcrPage {
        if (imageWidth <= 0 || imageHeight <= 0) return OcrPage(imageWidth, imageHeight, emptyList())
        val w = imageWidth.toDouble()
        val h = imageHeight.toDouble()
        val result = lines.mapNotNull { line ->
            val r = line.rect
            if (!r.left.isFinite() || !r.top.isFinite() || !r.right.isFinite() || !r.bottom.isFinite()) return@mapNotNull null
            val box = Box(
                left = clamp01(r.left / w),
                top = clamp01(r.top / h),
                right = clamp01(r.right / w),
                bottom = clamp01(r.bottom / h),
            )
            if (box.left >= box.right || box.top >= box.bottom) return@mapNotNull null
            OcrLine(
                text = line.text,
                box = box,
                confidence = if (line.confidence.isFinite()) clamp01(line.confidence) else 0.0,
                brightness = pixels?.let { LineBrightness.measure(it, box) }?.let(::clamp01),
            )
        }
        return OcrPage(imageWidth, imageHeight, result)
    }

    private fun clamp01(value: Double): Double = value.coerceIn(0.0, 1.0)
}
