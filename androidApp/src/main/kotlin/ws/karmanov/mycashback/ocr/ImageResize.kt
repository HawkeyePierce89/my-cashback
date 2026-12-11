package ws.karmanov.mycashback.ocr

import ws.karmanov.mycashback.core.ocr.PixelSource
import java.nio.FloatBuffer
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.round

/**
 * Pixels held in an `0xAARRGGBB` array, row-major: small images such as one line's crop, and test
 * input. [argb] holds at least `width * height` values.
 */
internal class ArgbPixels(
    override val width: Int,
    override val height: Int,
    val argb: IntArray,
) : PixelSource {
    init {
        require(width >= 0 && height >= 0 && argb.size >= width * height) { "bad pixel array" }
    }

    override fun readArgb(left: Int, top: Int, width: Int, height: Int, into: IntArray) {
        for (y in 0 until height) {
            System.arraycopy(argb, (top + y) * this.width + left, into, y * width, width)
        }
    }

    /**
     * The image turned 90° counter-clockwise, as `numpy.rot90` turns it: the result is [height]
     * wide and [width] high, and its pixel `(x, y)` is this image's `(width - 1 - y, x)`.
     */
    fun rotated90CounterClockwise(): ArgbPixels {
        val out = IntArray(width * height)
        val outWidth = height
        for (y in 0 until width) {
            for (x in 0 until outWidth) {
                out[y * outWidth + x] = argb[x * width + (width - 1 - y)]
            }
        }
        return ArgbPixels(outWidth, width, out)
    }
}

/**
 * The source positions of one axis of `cv2.resize` with `INTER_LINEAR`, the resize the reference
 * pipeline (rapidocr) uses: pixel centres are aligned (`src = (dst + 0.5) × scale − 0.5`), and a
 * position outside the source is clamped to its edge with weight 0.
 */
internal class LinearAxis(srcSize: Int, dstSize: Int) {
    /** The first source index of each destination index. */
    val index0 = IntArray(dstSize)

    /** The second source index (the next one, or the same at the edge). */
    val index1 = IntArray(dstSize)

    /** The weight of [index1]; [index0] has `1 − weight1`. */
    val weight1 = DoubleArray(dstSize)

    init {
        require(srcSize > 0 && dstSize > 0) { "empty resize" }
        val scale = srcSize.toDouble() / dstSize
        for (d in 0 until dstSize) {
            var position = (d + 0.5) * scale - 0.5
            var s = floor(position).toInt()
            position -= s
            if (s < 0) {
                position = 0.0
                s = 0
            }
            if (s >= srcSize - 1) {
                position = 0.0
                s = srcSize - 1
            }
            index0[d] = s
            index1[d] = min(s + 1, srcSize - 1)
            weight1[d] = position
        }
    }
}

/** Where [ImageResize.resizeNormalizedBgr] writes in an NCHW float tensor. */
internal data class TensorTarget(
    /** The index of the first value (channel 0, row 0, column 0) of this image. */
    val offset: Int,
    /** The distance between two rows of one channel: the tensor width. */
    val rowStride: Int,
    /** The distance between two channel planes: tensor width × height. */
    val planeStride: Int,
)

/** Resizing into the models' input tensors, the way the reference pipeline prepares them. */
internal object ImageResize {

    /**
     * Resizes the rect `(left, top, srcWidth, srcHeight)` of [source] to `dstWidth × dstHeight` like
     * `cv2.resize(…, INTER_LINEAR)` on 8-bit pixels (each value rounded back to `0..255`), and writes
     * it into [out] as three planes in BGR order, normalised as `(v / 255 − 0.5) / 0.5`.
     *
     * The source is read one row at a time and at most two rows are held, so memory is bounded by
     * the output, not by the source.
     */
    fun resizeNormalizedBgr(
        source: PixelSource,
        left: Int,
        top: Int,
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
        out: FloatBuffer,
        target: TensorTarget,
    ) {
        val xs = LinearAxis(srcWidth, dstWidth)
        val ys = LinearAxis(srcHeight, dstHeight)
        val rows = RowCache(source, left, top, srcWidth)
        for (dy in 0 until dstHeight) {
            val row0 = rows.row(ys.index0[dy])
            val row1 = rows.row(ys.index1[dy])
            val wy = ys.weight1[dy]
            val rowBase = target.offset + dy * target.rowStride
            for (dx in 0 until dstWidth) {
                val x0 = xs.index0[dx]
                val x1 = xs.index1[dx]
                val wx = xs.weight1[dx]
                val p00 = row0[x0]
                val p01 = row0[x1]
                val p10 = row1[x0]
                val p11 = row1[x1]
                // Shifts 0, 8, 16 are blue, green, red: plane 0 is blue.
                for (plane in 0 until 3) {
                    val shift = plane * 8
                    val top0 = channel(p00, shift) * (1 - wx) + channel(p01, shift) * wx
                    val bottom0 = channel(p10, shift) * (1 - wx) + channel(p11, shift) * wx
                    val value = round(top0 * (1 - wy) + bottom0 * wy).coerceIn(0.0, 255.0)
                    out.put(rowBase + plane * target.planeStride + dx, normalise(value))
                }
            }
        }
    }

    /** `(v / 255 − 0.5) / 0.5` in single precision, as the reference computes it. */
    fun normalise(value: Double): Float = (value.toFloat() / 255f - 0.5f) / 0.5f

    private fun channel(argb: Int, shift: Int): Double = ((argb shr shift) and 0xFF).toDouble()

    /** Serves source rows in any order, holding the last two read. */
    private class RowCache(
        private val source: PixelSource,
        private val left: Int,
        private val top: Int,
        private val width: Int,
    ) {
        private var firstIndex = -1
        private var first = IntArray(width)
        private var secondIndex = -1
        private var second = IntArray(width)

        fun row(y: Int): IntArray {
            if (y == firstIndex) return first
            if (y == secondIndex) return second
            // Evict the older row: rows are requested in increasing order, two at a time.
            val swap = first
            first = second
            firstIndex = secondIndex
            second = swap
            source.readArgb(left, top + y, width, 1, second)
            secondIndex = y
            return second
        }
    }
}
