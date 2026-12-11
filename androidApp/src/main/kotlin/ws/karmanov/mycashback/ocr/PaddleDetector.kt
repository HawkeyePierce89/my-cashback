package ws.karmanov.mycashback.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ws.karmanov.mycashback.core.ocr.PixelRect
import ws.karmanov.mycashback.core.ocr.PixelSource
import ws.karmanov.mycashback.core.ocr.Tile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** A width and a height in pixels. */
internal data class Size(val width: Int, val height: Int)

/**
 * The text detector: the PP-OCRv6 small DB model on one tile of a screenshot, prepared and
 * post-processed as rapidocr 3.10.1 does it for a whole image.
 */
internal class PaddleDetector(
    private val environment: OrtEnvironment,
    private val session: OrtSession,
) {
    private val inputName: String = session.inputNames.first()

    /**
     * Detects the lines of [tile] of [pixels]. The boxes are in pixels of the whole image (the
     * tile's offset added), every box the model finds in the tile, owned or not.
     *
     * [run] executes the model; the engine passes one that can be terminated on cancellation.
     */
    fun detect(pixels: PixelSource, tile: Tile, run: (OrtSession, Map<String, OnnxTensor>) -> OrtSession.Result): List<PixelRect> {
        val width = pixels.width
        val height = tile.height
        val prepared = preprocessedSize(width, height)
        val input = detectorInputSize(prepared.width, prepared.height) ?: return emptyList()
        val buffer = ByteBuffer.allocateDirect(3 * input.width * input.height * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        ImageResize.resizeNormalizedBgr(
            source = pixels,
            left = 0,
            top = tile.top,
            srcWidth = width,
            srcHeight = height,
            dstWidth = input.width,
            dstHeight = input.height,
            out = buffer,
            target = TensorTarget(offset = 0, rowStride = input.width, planeStride = input.width * input.height),
        )
        val shape = longArrayOf(1, 3, input.height.toLong(), input.width.toLong())
        val prob = OnnxTensor.createTensor(environment, buffer, shape).use { tensor ->
            run(session, mapOf(inputName to tensor)).use { result ->
                val output = result.get(0) as OnnxTensor
                // getFloatBuffer already copies the output into a heap buffer: use its array rather
                // than copying it again (a 1184 × 1920 input is 9 MB, on a heap that may be 48 MB).
                val values = output.floatBuffer
                if (values.hasArray() && values.arrayOffset() == 0 && values.array().size == values.remaining()) {
                    values.array()
                } else {
                    FloatArray(values.remaining()).also { values.get(it) }
                }
            }
        }
        check(prob.size == input.width * input.height) { "unexpected detector output size ${prob.size}" }
        // The boxes come back in the preprocessed image, then scale to the tile as the reference maps
        // them to the original (no rounding), clipped to it.
        val scaleX = width.toDouble() / prepared.width
        val scaleY = height.toDouble() / prepared.height
        return DbPostProcess.boxes(prob, input.width, input.height, prepared.width, prepared.height).map { box ->
            PixelRect(
                left = (box.left * scaleX).coerceIn(0.0, width.toDouble()),
                top = (box.top * scaleY).coerceIn(0.0, height.toDouble()) + tile.top,
                right = (box.right * scaleX).coerceIn(0.0, width.toDouble()),
                bottom = (box.bottom * scaleY).coerceIn(0.0, height.toDouble()) + tile.top,
            )
        }
    }

    companion object {
        /** rapidocr `Global.max_side_len`: a longer image is shrunk first. */
        const val MAX_SIDE = 2000

        /** rapidocr `Global.min_side_len`: a shorter image is enlarged first. */
        const val MIN_SIDE = 30

        /** rapidocr `Det.limit_side_len` with `limit_type: min`: the shorter side is enlarged to this. */
        const val LIMIT_SIDE = 736

        /** Detector input sides are multiples of this. */
        const val STRIDE = 32

        /**
         * The longest detector input side. A tile of a screenshot never reaches it: a tile is at
         * most about 4 of its heights wide (the last tile of a tall capture is taller than the
         * overlap, a quarter of the width), so its input is at most 2944 × 736. A wide image (a
         * panorama, a banner) would otherwise be enlarged without bound, 736 × its aspect ratio,
         * and run out of memory; PaddleOCR bounds it the same way (`max_side_limit`).
         */
        const val MAX_INPUT_SIDE = 3200

        /** Boxes whose tops are closer than this are on one line (`_BOX_SORT_Y_THRESHOLD`). */
        const val SAME_LINE_DY = 10

        /**
         * The size rapidocr's `resize_image_within_bounds` gives a `width × height` image: the
         * longest side shrunk to [MAX_SIDE] when longer, then the shortest side enlarged to
         * [MIN_SIDE] when shorter, each resize rounding both sides to a multiple of 32. Unchanged
         * when neither applies.
         */
        fun preprocessedSize(width: Int, height: Int): Size {
            var size = Size(width, height)
            if (max(size.width, size.height) > MAX_SIDE) {
                val ratio = MAX_SIDE.toDouble() / if (size.height > size.width) size.height else size.width
                size = scaledToStride(size, ratio)
            }
            if (min(size.width, size.height) < MIN_SIDE) {
                val ratio = MIN_SIDE.toDouble() / if (size.height < size.width) size.height else size.width
                size = scaledToStride(size, ratio)
            }
            return size
        }

        /**
         * The detector input size of a preprocessed `width × height` image (`DetPreProcess.resize`):
         * the shorter side enlarged to [LIMIT_SIDE] when shorter, then both sides rounded to a
         * multiple of 32, the longest side at most [MAX_INPUT_SIDE]. Null when a side rounds to 0.
         */
        fun detectorInputSize(width: Int, height: Int): Size? {
            var ratio = if (min(width, height) < LIMIT_SIDE) {
                LIMIT_SIDE.toDouble() / if (height < width) height else width
            } else {
                1.0
            }
            val longest = max(width, height)
            if (longest * ratio > MAX_INPUT_SIDE) ratio = MAX_INPUT_SIDE.toDouble() / longest
            val size = scaledToStride(Size(width, height), ratio)
            return if (size.width <= 0 || size.height <= 0) null else size
        }

        /** `int(round(int(side × ratio) / 32) × 32)` for both sides; Python rounds half to even. */
        private fun scaledToStride(size: Size, ratio: Double): Size = Size(
            width = (round((size.width * ratio).toInt() / STRIDE.toDouble()) * STRIDE).toInt(),
            height = (round((size.height * ratio).toInt() / STRIDE.toDouble()) * STRIDE).toInt(),
        )

        /**
         * The reading order of rapidocr's `sorted_boxes`: a stable sort by top; then consecutive boxes
         * whose tops differ by less than [SAME_LINE_DY] form one line, and each line is ordered left
         * to right.
         */
        fun sortedForReading(rects: List<PixelRect>): List<PixelRect> {
            if (rects.isEmpty()) return rects
            val byTop = rects.sortedBy { it.top }
            val lineIds = IntArray(byTop.size)
            for (i in 1 until byTop.size) {
                val dy = byTop[i].top - byTop[i - 1].top
                lineIds[i] = lineIds[i - 1] + if (dy >= SAME_LINE_DY) 1 else 0
            }
            return byTop.indices
                .sortedWith(compareBy<Int>({ lineIds[it] }, { byTop[it].left }))
                .map { byTop[it] }
        }
    }
}
