package ws.karmanov.mycashback.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ws.karmanov.mycashback.core.ocr.PixelSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max

/**
 * The text recogniser: the Cyrillic PP-OCRv5 mobile model on line crops, batched and prepared as
 * rapidocr 3.10.1's `TextRecognizer` does it.
 */
internal class PaddleRecognizer(
    private val environment: OrtEnvironment,
    private val session: OrtSession,
    private val decoder: CtcDecoder,
) {
    private val inputName: String = session.inputNames.first()

    /**
     * Recognises [crops], returning one result per crop in the same order. [beforeBatch] runs before
     * every batch (the engine checks for cancellation there), and [run] executes the model.
     */
    fun recognise(
        crops: List<ArgbPixels>,
        beforeBatch: () -> Unit,
        run: (OrtSession, Map<String, OnnxTensor>) -> OrtSession.Result,
    ): List<CtcResult> {
        val results = arrayOfNulls<CtcResult>(crops.size)
        for (batch in batches(crops.map { ratio(it) })) {
            beforeBatch()
            val maxRatio = max(BASE_WIDTH.toDouble() / HEIGHT, batch.maxOf { ratio(crops[it]) })
            val width = batchWidth(maxRatio)
            val plane = HEIGHT * width
            // allocateDirect zero-fills: the padding right of each crop is 0, as in the reference.
            val buffer = ByteBuffer.allocateDirect(batch.size * 3 * plane * Float.SIZE_BYTES)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
            batch.forEachIndexed { n, index ->
                val crop = crops[index]
                ImageResize.resizeNormalizedBgr(
                    source = crop,
                    left = 0,
                    top = 0,
                    srcWidth = crop.width,
                    srcHeight = crop.height,
                    dstWidth = resizedWidth(ratio(crop), width),
                    dstHeight = HEIGHT,
                    out = buffer,
                    target = TensorTarget(offset = n * 3 * plane, rowStride = width, planeStride = plane),
                )
            }
            val shape = longArrayOf(batch.size.toLong(), 3, HEIGHT.toLong(), width.toLong())
            OnnxTensor.createTensor(environment, buffer, shape).use { tensor ->
                run(session, mapOf(inputName to tensor)).use { result ->
                    val output = result.get(0) as OnnxTensor
                    val outputShape = (output.info as TensorInfo).shape
                    check(outputShape.size == 3 && outputShape[0] == batch.size.toLong() && outputShape[2] == decoder.classes.size.toLong()) {
                        "unexpected recogniser output shape ${outputShape.contentToString()} for ${decoder.classes.size} classes"
                    }
                    val steps = outputShape[1].toInt()
                    val values = output.floatBuffer
                    val probs = FloatArray(values.remaining()).also { values.get(it) }
                    batch.forEachIndexed { n, index ->
                        results[index] = decoder.decode(probs, n * steps * decoder.classes.size, steps)
                    }
                }
            }
        }
        return results.map { checkNotNull(it) }
    }

    companion object {
        /** The model input height (`rec_img_shape` 3 × 48 × 320). */
        const val HEIGHT = 48

        /** The narrowest batch width. */
        const val BASE_WIDTH = 320

        /** Crops per model run (`rec_batch_num`). */
        const val BATCH_SIZE = 6

        /** A crop at least this many times taller than wide is turned 90° (`get_rotate_crop_image`). */
        const val ROTATE_RATIO = 1.5

        /**
         * The crop of the line [rect] (whole pixels, right and bottom exclusive) of [pixels], turned
         * 90° counter-clockwise when it is at least [ROTATE_RATIO] times taller than wide, as the
         * reference turns it.
         */
        fun crop(pixels: PixelSource, left: Int, top: Int, width: Int, height: Int): ArgbPixels {
            val argb = IntArray(width * height)
            pixels.readArgb(left, top, width, height, argb)
            val crop = ArgbPixels(width, height, argb)
            return if (height.toDouble() / width >= ROTATE_RATIO) crop.rotated90CounterClockwise() else crop
        }

        /** The aspect ratio of [crop], width over height. */
        fun ratio(crop: PixelSource): Double = crop.width * 1.0 / crop.height

        /**
         * The batches of crops with these [ratios]: the crop indices sorted by ratio (stable), cut
         * into groups of [BATCH_SIZE].
         */
        fun batches(ratios: List<Double>): List<List<Int>> =
            ratios.indices.sortedBy { ratios[it] }.chunked(BATCH_SIZE)

        /** The tensor width of a batch whose widest crop has [maxRatio]: `int(48 × maxRatio)`. */
        fun batchWidth(maxRatio: Double): Int = (HEIGHT * maxRatio).toInt()

        /** The width a crop of [ratio] is resized to: `ceil(48 × ratio)`, at most [batchWidth]. */
        fun resizedWidth(ratio: Double, batchWidth: Int): Int {
            val width = ceil(HEIGHT * ratio)
            return if (width > batchWidth) batchWidth else width.toInt()
        }
    }
}
