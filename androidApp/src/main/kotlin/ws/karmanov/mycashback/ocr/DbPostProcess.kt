package ws.karmanov.mycashback.ocr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * One text box found by the detector, in whole pixels of the image the detector was given, ends
 * inclusive as the reference reports them (the right and bottom edges are the last pixel's
 * coordinate).
 *
 * @property score the mean text probability inside the box, before unclipping.
 */
internal data class DetBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val score: Double,
)

/**
 * The post-processing of the DB (Differentiable Binarization) text detector, in pure Kotlin. It
 * mirrors `DBPostProcess` of rapidocr 3.10.1 with its configuration (`thresh` 0.3, `box_thresh`
 * 0.5, `unclip_ratio` 1.6, `use_dilation`, `score_mode: fast`, `max_candidates` 1000), with one
 * simplification: every region becomes an axis-aligned box (screenshot text is upright), where the
 * reference fits a minimum-area rotated rectangle to each contour.
 */
internal object DbPostProcess {
    /** A pixel is text when its probability is above this. */
    const val THRESH = 0.3f

    /** A box is kept when its mean probability is at least this. */
    const val BOX_THRESH = 0.5

    /** At most this many regions are considered. */
    const val MAX_CANDIDATES = 1000

    /** How far a box is grown: `distance = area × ratio / perimeter`. */
    const val UNCLIP_RATIO = 1.6

    /** The shorter side of a region must be at least this, and this + 2 after unclipping. */
    const val MIN_SIZE = 3

    /**
     * The boxes of the probability map [prob] (`width × height`, row-major), scaled to a
     * `destWidth × destHeight` image, in region discovery order (raster order of each region's
     * first pixel):
     * 1. the map is thresholded at [THRESH] and dilated with a 2×2 kernel;
     * 2. each 8-connected region gives its bounding box; a box whose shorter side (in pixel
     *    centres, `max − min`) is under [MIN_SIZE] is dropped;
     * 3. the score is the mean probability inside the box; a box under [BOX_THRESH] is dropped;
     * 4. the box is grown on every side by `area × [UNCLIP_RATIO] / perimeter`, and dropped when its
     *    shorter side is then under `MIN_SIZE + 2`;
     * 5. it is scaled to the destination (rounded half to even, as numpy rounds), clipped to
     *    `[0, size − 1]`, and dropped unless both sides are longer than 3 pixels.
     */
    fun boxes(prob: FloatArray, width: Int, height: Int, destWidth: Int, destHeight: Int): List<DetBox> {
        require(width > 0 && height > 0 && prob.size >= width * height) { "bad probability map" }
        val mask = dilatedMask(prob, width, height)
        val result = mutableListOf<DetBox>()
        var candidates = 0
        val stack = IntStack()
        for (start in 0 until width * height) {
            if (mask[start] != FOREGROUND) continue
            if (candidates == MAX_CANDIDATES) break
            candidates++
            val region = flood(mask, width, height, start, stack)
            boxOf(region, prob, width, height, destWidth, destHeight)?.let(result::add)
        }
        return result
    }

    private const val BACKGROUND: Byte = 0
    private const val FOREGROUND: Byte = 1
    private const val VISITED: Byte = 2

    /**
     * `prob > THRESH`, dilated as `cv2.dilate` dilates with a 2×2 kernel (anchor at its centre, 1, 1):
     * a pixel is set when it, its left, upper or upper-left neighbour is above the threshold.
     */
    internal fun dilatedMask(prob: FloatArray, width: Int, height: Int): ByteArray {
        val mask = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                val set = prob[i] > THRESH ||
                    (x > 0 && prob[i - 1] > THRESH) ||
                    (y > 0 && prob[i - width] > THRESH) ||
                    (x > 0 && y > 0 && prob[i - width - 1] > THRESH)
                if (set) mask[i] = FOREGROUND
            }
        }
        return mask
    }

    /** The inclusive pixel bounds of one region. */
    private class Region(var minX: Int, var minY: Int, var maxX: Int, var maxY: Int)

    /** Marks the 8-connected region of [start] visited and returns its bounds. */
    private fun flood(mask: ByteArray, width: Int, height: Int, start: Int, stack: IntStack): Region {
        val region = Region(start % width, start / width, start % width, start / width)
        mask[start] = VISITED
        stack.push(start)
        while (stack.isNotEmpty()) {
            val i = stack.pop()
            val x = i % width
            val y = i / width
            region.minX = min(region.minX, x)
            region.maxX = max(region.maxX, x)
            region.minY = min(region.minY, y)
            region.maxY = max(region.maxY, y)
            for (ny in max(0, y - 1)..min(height - 1, y + 1)) {
                for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                    val n = ny * width + nx
                    if (mask[n] == FOREGROUND) {
                        mask[n] = VISITED
                        stack.push(n)
                    }
                }
            }
        }
        return region
    }

    private fun boxOf(region: Region, prob: FloatArray, width: Int, height: Int, destWidth: Int, destHeight: Int): DetBox? {
        val w = (region.maxX - region.minX).toDouble()
        val h = (region.maxY - region.minY).toDouble()
        if (min(w, h) < MIN_SIZE) return null
        val score = meanScore(prob, width, region)
        if (score < BOX_THRESH) return null
        val distance = unclipDistance(w, h)
        if (min(w, h) + 2 * distance < MIN_SIZE + 2) return null
        val left = scale(region.minX - distance, width, destWidth)
        val right = scale(region.maxX + distance, width, destWidth)
        val top = scale(region.minY - distance, height, destHeight)
        val bottom = scale(region.maxY + distance, height, destHeight)
        if (right - left <= 3 || bottom - top <= 3) return null
        return DetBox(left, top, right, bottom, score)
    }

    /** The mean of [prob] over the region's bounding box, ends inclusive (`box_score_fast`). */
    private fun meanScore(prob: FloatArray, width: Int, region: Region): Double {
        var sum = 0.0
        for (y in region.minY..region.maxY) {
            val row = y * width
            for (x in region.minX..region.maxX) sum += prob[row + x]
        }
        return sum / ((region.maxX - region.minX + 1) * (region.maxY - region.minY + 1))
    }

    /** The unclip offset of a `w × h` rectangle: `area × ratio / perimeter`. */
    internal fun unclipDistance(w: Double, h: Double): Double = w * h * UNCLIP_RATIO / (2 * (w + h))

    /** A map coordinate scaled to the destination, rounded half to even, clipped to `[0, size − 1]`. */
    private fun scale(value: Double, size: Int, destSize: Int): Int {
        val scaled = round(value / size * destSize).coerceIn(0.0, destSize.toDouble())
        return min(scaled.toInt(), destSize - 1)
    }

    /** A growable stack of ints for the flood fill. */
    private class IntStack {
        private var items = IntArray(256)
        private var size = 0

        fun push(value: Int) {
            if (size == items.size) items = items.copyOf(size * 2)
            items[size++] = value
        }

        fun pop(): Int = items[--size]

        fun isNotEmpty(): Boolean = size > 0
    }
}
