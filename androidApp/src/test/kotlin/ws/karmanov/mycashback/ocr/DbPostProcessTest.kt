package ws.karmanov.mycashback.ocr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DbPostProcessTest {

    /** A `width × height` probability map, 0 everywhere except the filled rects. */
    private class Map(val width: Int, val height: Int) {
        val prob = FloatArray(width * height)

        /** Sets `[left, right] × [top, bottom]` (inclusive) to [value]. */
        fun fill(left: Int, top: Int, right: Int, bottom: Int, value: Float): Map {
            for (y in top..bottom) for (x in left..right) prob[y * width + x] = value
            return this
        }

        fun boxes(destWidth: Int = width, destHeight: Int = height) =
            DbPostProcess.boxes(prob, width, height, destWidth, destHeight)
    }

    @Test
    fun oneLineIsDilatedScoredAndUnclipped() {
        val boxes = Map(100, 40).fill(10, 5, 49, 14, 0.9f).boxes()
        // The 2×2 dilation grows the region one pixel right and down: x 10..50, y 5..15, so the box
        // is 40 × 10 in pixel centres. Its score is the mean over the 41 × 11 bounds, and the unclip
        // distance is 400 × 1.6 / 100 = 6.4.
        assertEquals(1, boxes.size)
        val box = boxes.single()
        assertEquals(0.9 * 400 / 451, box.score, 1e-6)
        assertEquals(4, box.left) // round(10 − 6.4)
        assertEquals(0, box.top) // round(5 − 6.4) = −1, clipped
        assertEquals(56, box.right) // round(50 + 6.4)
        assertEquals(21, box.bottom) // round(15 + 6.4)
    }

    @Test
    fun theThresholdIsExclusive() {
        assertTrue(Map(60, 30).fill(10, 5, 49, 14, DbPostProcess.THRESH).boxes().isEmpty())
        assertEquals(1, Map(60, 30).fill(10, 5, 49, 14, 0.95f).boxes().size)
    }

    @Test
    fun aRegionUnderTheBoxThresholdIsDropped() {
        // Above the pixel threshold, but the mean over the box is under 0.5.
        assertTrue(Map(60, 30).fill(10, 5, 49, 14, 0.45f).boxes().isEmpty())
        // A strong core keeps a weak halo's region.
        val map = Map(60, 30).fill(10, 5, 49, 14, 0.4f).fill(10, 6, 49, 13, 0.7f)
        assertEquals(1, map.boxes().size)
    }

    @Test
    fun aRegionShorterThanTheMinimumSizeIsDropped() {
        // One row of text dilates to two rows: 1 in pixel centres, under 3.
        assertTrue(Map(60, 30).fill(10, 5, 49, 5, 0.9f).boxes().isEmpty())
        // Two rows dilate to three: 2, still under 3.
        assertTrue(Map(60, 30).fill(10, 5, 49, 6, 0.9f).boxes().isEmpty())
        // Three rows dilate to four: 3, kept.
        assertEquals(1, Map(60, 30).fill(10, 5, 49, 7, 0.9f).boxes().size)
        // The same for a narrow column.
        assertTrue(Map(60, 30).fill(10, 5, 11, 25, 0.9f).boxes().isEmpty())
    }

    @Test
    fun theUnclipDistanceIsAreaTimesRatioOverPerimeter() {
        assertEquals(6.4, DbPostProcess.unclipDistance(40.0, 10.0), 1e-9)
        assertEquals(1.2, DbPostProcess.unclipDistance(3.0, 3.0), 1e-9)
    }

    @Test
    fun boxesAreScaledToTheDestinationAndClipped() {
        val boxes = Map(100, 40).fill(10, 5, 49, 14, 0.9f).boxes(destWidth = 200, destHeight = 80)
        val box = boxes.single()
        assertEquals(7, box.left) // round(3.6 × 2)
        assertEquals(0, box.top)
        assertEquals(113, box.right) // round(56.4 × 2) = 112.8
        assertEquals(43, box.bottom) // round(21.4 × 2) = 42.8
        // A box touching the far edges is clipped to the last pixel.
        val edge = Map(40, 20).fill(5, 5, 39, 19, 0.9f).boxes().single()
        assertEquals(39, edge.right)
        assertEquals(19, edge.bottom)
    }

    @Test
    fun aBoxThatShrinksToThreePixelsIsDropped() {
        // 100 × 40 scaled to 10 × 4: the box is 6 × 2 there, too low.
        assertTrue(Map(100, 40).fill(10, 5, 49, 14, 0.9f).boxes(destWidth = 10, destHeight = 4).isEmpty())
    }

    @Test
    fun separateRegionsGiveSeparateBoxesAndDiagonalNeighboursJoin() {
        val map = Map(100, 60)
            .fill(10, 5, 49, 14, 0.9f)
            .fill(10, 35, 49, 44, 0.9f)
        val boxes = map.boxes()
        assertEquals(2, boxes.size)
        assertTrue(boxes[0].top < boxes[1].top, "raster order")
        // Two blocks whose dilated corners touch only diagonally form one 8-connected region. A
        // background under the pixel threshold keeps the mean over the joint box above 0.5.
        val diagonal = Map(100, 60)
            .fill(10, 5, 91, 26, 0.25f)
            .fill(10, 5, 49, 14, 1f)
            .fill(51, 16, 90, 25, 1f)
            .boxes()
        assertEquals(1, diagonal.size)
        assertTrue(diagonal.single().left < 10 && diagonal.single().right > 90, "one box over both blocks")
    }

    @Test
    fun theDilationSetsAPixelFromItsLeftUpperAndUpperLeftNeighbours() {
        val prob = FloatArray(9)
        prob[4] = 0.9f // the centre of a 3 × 3 map
        val mask = DbPostProcess.dilatedMask(prob, 3, 3)
        // Set: the centre, its right, lower and lower-right neighbours.
        assertEquals(listOf(0, 0, 0, 0, 1, 1, 0, 1, 1), mask.map { it.toInt() })
    }
}
