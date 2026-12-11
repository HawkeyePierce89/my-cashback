package ws.karmanov.mycashback.core.ocr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VerticalTilingTest {

    private fun line(top: Double, height: Double = 60.0) = PixelRect(100.0, top, 600.0, top + height)

    @Test
    fun aNormalScreenshotIsOneTile() {
        val tiles = VerticalTiling.plan(1179, 2556)
        assertEquals(1, tiles.size)
        assertEquals(0, tiles.single().top)
        assertEquals(2556, tiles.single().bottom)
        assertTrue(VerticalTiling.owns(tiles.single(), line(0.0)))
        assertTrue(VerticalTiling.owns(tiles.single(), line(2496.0)))
    }

    @Test
    fun theSingleTileLimitIsTwoAndAHalfWidths() {
        assertEquals(1, VerticalTiling.plan(1000, 2500).size)
        assertEquals(2, VerticalTiling.plan(1000, 2501).size)
        assertEquals(1, VerticalTiling.plan(1000, 300).size, "a wide image")
    }

    @Test
    fun anEmptyImageHasNoTiles() {
        assertEquals(emptyList(), VerticalTiling.plan(0, 100))
        assertEquals(emptyList(), VerticalTiling.plan(100, 0))
        assertEquals(emptyList(), VerticalTiling.plan(-1, -1))
    }

    @Test
    fun aTallScreenshotIsCoveredByOverlappingTiles() {
        val tiles = VerticalTiling.plan(1300, 6000)
        // 2600-row tiles, a 325-row overlap, so a 2275-row step; the last tile ends at the bottom.
        assertEquals(listOf(0 to 2600, 2275 to 4875, 4550 to 6000), tiles.map { it.top to it.bottom })
        assertEquals(0, tiles.first().top)
        assertEquals(6000, tiles.last().bottom)
        tiles.zipWithNext().forEach { (upper, lower) ->
            assertTrue(lower.top < upper.bottom, "tiles $upper and $lower do not overlap")
            assertEquals(upper.ownedBottom, lower.ownedTop, "owned bands meet")
            assertEquals((lower.top + upper.bottom) / 2.0, upper.ownedBottom, "owned band ends mid-overlap")
        }
        tiles.forEach { assertTrue(it.height <= 2600, "tile $it is too high") }
    }

    @Test
    fun aVeryTallScreenshotKeepsFullTilesExceptTheLast() {
        val tiles = VerticalTiling.plan(1000, 20_000)
        tiles.dropLast(1).forEach { assertEquals(2000, it.height) }
        tiles.zipWithNext().forEach { (upper, lower) -> assertEquals(250, upper.bottom - lower.top) }
        assertEquals(20_000, tiles.last().bottom)
        assertTrue(tiles.last().height > 250, "the last tile reaches below the overlap")
    }

    @Test
    fun aLineInAnOverlapIsReportedOnce() {
        val (upper, lower) = VerticalTiling.plan(1300, 6000)
        // Overlap 2275..2600, middle 2437.5.
        val aboveMiddle = line(2380.0) // centre 2410
        assertTrue(VerticalTiling.owns(upper, aboveMiddle))
        assertFalse(VerticalTiling.owns(lower, aboveMiddle))
        val belowMiddle = line(2420.0) // centre 2450
        assertFalse(VerticalTiling.owns(upper, belowMiddle))
        assertTrue(VerticalTiling.owns(lower, belowMiddle))
        val onMiddle = line(2407.5) // centre 2437.5 belongs to the lower tile
        assertFalse(VerticalTiling.owns(upper, onMiddle))
        assertTrue(VerticalTiling.owns(lower, onMiddle))
    }

    @Test
    fun aLineCutByATileEdgeIsTakenFromTheTileThatHoldsItWhole() {
        val (upper, lower) = VerticalTiling.plan(1300, 6000)
        val acrossUpperBottom = line(2570.0) // 2570..2630, cut by the upper tile's bottom at 2600
        assertFalse(VerticalTiling.owns(upper, acrossUpperBottom))
        assertTrue(VerticalTiling.owns(lower, acrossUpperBottom))
        val acrossLowerTop = line(2250.0) // 2250..2310, cut by the lower tile's top at 2275
        assertTrue(VerticalTiling.owns(upper, acrossLowerTop))
        assertFalse(VerticalTiling.owns(lower, acrossLowerTop))
    }

    @Test
    fun everyLineShorterThanTheOverlapHasExactlyOneOwnerThatHoldsItWhole() {
        val width = 1300
        val height = 6000
        val tiles = VerticalTiling.plan(width, height)
        val overlap = width / 4
        for (lineHeight in listOf(20.0, 60.0, 150.0, overlap - 1.0)) {
            var top = 0.0
            while (top + lineHeight <= height) {
                val rect = line(top, lineHeight)
                val owners = tiles.filter { VerticalTiling.owns(it, rect) }
                assertEquals(1, owners.size, "line at $top, height $lineHeight: owners $owners")
                val owner = owners.single()
                assertTrue(rect.top >= owner.top && rect.bottom <= owner.bottom, "line at $top, height $lineHeight is cut in $owner")
                top += 7.0
            }
        }
    }

    @Test
    fun linesOutsideTheImageStillHaveAnOwner() {
        val tiles = VerticalTiling.plan(1300, 6000)
        assertEquals(listOf(tiles.first()), tiles.filter { VerticalTiling.owns(it, line(-40.0)) })
        assertEquals(listOf(tiles.last()), tiles.filter { VerticalTiling.owns(it, line(5990.0)) })
    }

    @Test
    fun anImplausiblyNarrowImageHasABoundedNumberOfTiles() {
        for ((width, height) in listOf(1 to 8_400_000, 3 to 2_800_000, 100 to 84_000, 1 to 3)) {
            val tiles = VerticalTiling.plan(width, height)
            assertTrue(tiles.size <= VerticalTiling.MAX_TILES, "$width × $height: ${tiles.size} tiles")
            assertEquals(0, tiles.first().top, "$width × $height")
            assertEquals(height, tiles.last().bottom, "$width × $height")
            tiles.zipWithNext().forEach { (upper, lower) ->
                assertTrue(lower.top <= upper.bottom, "$width × $height: a gap between $upper and $lower")
                assertEquals(upper.ownedBottom, lower.ownedTop, "$width × $height: owned bands meet")
            }
        }
        // 8,400,000 / 32 = 262,500: the tiles are as for an image that wide.
        assertEquals(525_000, VerticalTiling.plan(1, 8_400_000).first().height)
    }
}
