package ws.karmanov.mycashback.core.parser

/**
 * An axis-aligned text box, normalised to `[0, 1]` relative to the image width and height.
 *
 * The origin is the top-left corner of the image; x grows to the right and y grows down, so a
 * valid box has `left < right` and `top < bottom`.
 *
 * Converting from the OCR engines (see `docs/parser-input.md`):
 * - Apple Vision returns a normalised rectangle with a bottom-left origin: `left = minX`,
 *   `right = maxX`, `top = 1 - maxY`, `bottom = 1 - minY`.
 * - PaddleOCR returns a pixel quadrilateral: take its bounding rectangle and divide x by the image
 *   width and y by the image height.
 */
data class Box(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
)

/**
 * One line of OCR output.
 *
 * @property text the recognised text as the engine returned it.
 * @property box the line's bounding box, normalised (see [Box]).
 * @property confidence the engine's recognition confidence in `[0, 1]`.
 * @property brightness the contrast of the text against its own box background, in `[0, 1]`, or
 *   `null` when unknown. It is computed as follows:
 *   1. compute the luminance `Y = 0.2126 R + 0.7152 G + 0.0722 B` (channels on `0..1`) for every
 *      pixel in the box;
 *   2. the background is the median `Y` of the box;
 *   3. the text pixels are the 20% of pixels whose `|Y - background|` is largest;
 *   4. brightness is the mean `|Y - background|` over those text pixels.
 *
 *   Higher means more prominent, so dimmed (unselected) rows form the low group on dark themes
 *   (grey on black) and on light themes (pale on white) alike.
 */
data class OcrLine(
    val text: String,
    val box: Box,
    val confidence: Double,
    val brightness: Double?,
)

/**
 * One OCR pass over one screenshot.
 *
 * @property imageWidth the screenshot width in pixels.
 * @property imageHeight the screenshot height in pixels.
 * @property lines the recognised lines in engine output order.
 */
data class OcrPage(
    val imageWidth: Int,
    val imageHeight: Int,
    val lines: List<OcrLine>,
)
