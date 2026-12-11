package ws.karmanov.mycashback.core.ocr

import ws.karmanov.mycashback.core.ocr.ArrayPixels.Companion.grey
import ws.karmanov.mycashback.core.ocr.ArrayPixels.Companion.greyRow
import ws.karmanov.mycashback.core.ocr.ArrayPixels.Companion.rgb
import ws.karmanov.mycashback.core.parser.Box
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LineBrightnessTest {

    private val whole = Box(0.0, 0.0, 1.0, 1.0)

    private fun assertNear(expected: Double, actual: Double?, message: String? = null) {
        assertNotNull(actual, message)
        assertEquals(expected, actual, 1e-12, message)
    }

    @Test
    fun luminanceUsesSrgbWeightsWithoutLinearisation() {
        assertNear(0.2126, LineBrightness.luminance(rgb(255, 0, 0)))
        assertNear(0.7152, LineBrightness.luminance(rgb(0, 255, 0)))
        assertNear(0.0722, LineBrightness.luminance(rgb(0, 0, 255)))
        assertNear(128 / 255.0, LineBrightness.luminance(grey(128)))
        // Alpha is ignored.
        assertNear(1.0, LineBrightness.luminance(0x00FFFFFF))
    }

    @Test
    fun oddCountTakesTheMiddleValueAsBackground() {
        // Background 0.2 (51); n = 5, k = 1: the largest deviation is |255 - 51| / 255 = 0.8.
        assertNear(0.8, LineBrightness.measure(greyRow(0, 51, 51, 51, 255), whole))
    }

    @Test
    fun evenCountAveragesTheTwoMiddleValues() {
        // Sorted 0, 51, 102, 255: background (0.2 + 0.4) / 2 = 0.3; k = 1: |1 - 0.3| = 0.7.
        assertNear(0.7, LineBrightness.measure(greyRow(255, 102, 0, 51), whole))
    }

    @Test
    fun textPixelCountIsAFifthRoundedDownButAtLeastOne() {
        // n = 4 and n = 9: k = 1, only the farthest pixel counts.
        assertNear(1.0, LineBrightness.measure(greyRow(0, 0, 0, 255), whole))
        assertNear(1.0, LineBrightness.measure(greyRow(0, 0, 0, 0, 0, 0, 0, 255, 102), whole))
        // n = 10: k = 2, the mean of the two farthest pixels.
        assertNear((1.0 + 0.4) / 2, LineBrightness.measure(greyRow(0, 0, 0, 0, 0, 0, 0, 0, 255, 102), whole))
        // n = 15: k = 3.
        val fifteen = greyRow(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 255, 102, 51)
        assertNear((1.0 + 0.4 + 0.2) / 3, LineBrightness.measure(fifteen, whole))
    }

    @Test
    fun deviationsCountInBothDirections() {
        // Background 0.6 (153); the darkest pixel is 0.6 away, the brightest 0.4.
        assertNear(0.6, LineBrightness.measure(greyRow(0, 153, 153, 153, 255), whole))
    }

    @Test
    fun boxIsRoundedOutwardToWholePixels() {
        val pixels = ArrayPixels.of(10, 10, grey(0))
        LineBrightness.measure(pixels, Box(0.15, 0.05, 0.31, 0.11))
        // x from floor(1.5) = 1 to ceil(3.1) = 4, y from floor(0.5) = 0 to ceil(1.1) = 2.
        assertEquals(listOf(listOf(1, 0, 3, 2)), pixels.reads)
    }

    @Test
    fun boxOnPixelEdgesIsNotWidened() {
        val pixels = ArrayPixels.of(10, 10, grey(0))
        LineBrightness.measure(pixels, Box(0.2, 0.3, 0.5, 0.4))
        assertEquals(listOf(listOf(2, 3, 3, 1)), pixels.reads)
    }

    @Test
    fun boxIsClippedToTheImage() {
        val pixels = ArrayPixels.of(10, 4, grey(0))
        LineBrightness.measure(pixels, Box(-0.3, 0.5, 1.4, 1.2))
        assertEquals(listOf(listOf(0, 2, 10, 2)), pixels.reads)
    }

    @Test
    fun onlyTheBoxRegionIsMeasured() {
        // A bright pixel outside the box does not count.
        val pixels = ArrayPixels.of(10, 10, grey(0)) { x, y -> if (x == 9 && y == 9) grey(255) else null }
        assertNear(0.0, LineBrightness.measure(pixels, Box(0.0, 0.0, 0.5, 0.5)))
        // n = 25, k = 5: one text pixel at distance 1 among the five farthest.
        assertNear(0.2, LineBrightness.measure(pixels, Box(0.5, 0.5, 1.0, 1.0)))
    }

    @Test
    fun emptyBoxGivesNull() {
        val pixels = ArrayPixels.of(10, 10, grey(0))
        assertNull(LineBrightness.measure(pixels, Box(0.5, 0.1, 0.5, 0.5)), "zero width on a pixel edge")
        assertNull(LineBrightness.measure(pixels, Box(0.1, 0.5, 0.4, 0.5)), "zero height on a pixel edge")
        assertNull(LineBrightness.measure(pixels, Box(0.5, 0.1, 0.4, 0.5)), "inverted")
        assertNull(LineBrightness.measure(pixels, Box(1.2, 0.1, 1.5, 0.5)), "right of the image")
        assertNull(LineBrightness.measure(pixels, Box(0.1, -0.5, 0.4, -0.1)), "above the image")
        assertNull(LineBrightness.measure(pixels, Box(Double.NaN, 0.1, 0.4, 0.5)), "not a number")
        assertNull(LineBrightness.measure(pixels, Box(0.1, 0.1, Double.POSITIVE_INFINITY, 0.5)), "infinite")
        assertNull(LineBrightness.measure(ArrayPixels(0, 0, IntArray(0)), whole), "empty image")
        assertTrue(pixels.reads.isEmpty(), "an empty box reads nothing")
    }

    @Test
    fun aBoxInsideOnePixelMeasuresThatPixel() {
        val pixels = ArrayPixels.of(10, 10, grey(0))
        assertNear(0.0, LineBrightness.measure(pixels, Box(0.31, 0.31, 0.32, 0.32)))
        assertEquals(listOf(listOf(3, 3, 1, 1)), pixels.reads)
    }

    /** A 40 × 10 line: a text stroke covering a quarter of the box, on a plain background. */
    private fun line(background: Int, text: Int) =
        ArrayPixels.of(40, 10, background) { x, y -> if (y in 3..6 && x % 4 < 3 && x < 34) text else null }

    @Test
    fun selectedRowsAreBrighterThanDimmedRowsOnTheDarkTheme() {
        val selected = assertNotNull(LineBrightness.measure(line(rgb(0, 0, 0), rgb(235, 235, 240)), whole))
        val dimmed = assertNotNull(LineBrightness.measure(line(rgb(0, 0, 0), rgb(60, 60, 64)), whole))
        assertTrue(selected > 0.8, "selected $selected")
        assertTrue(dimmed < 0.3, "dimmed $dimmed")
    }

    @Test
    fun selectedRowsAreBrighterThanDimmedRowsOnTheLightTheme() {
        val selected = assertNotNull(LineBrightness.measure(line(rgb(255, 255, 255), rgb(20, 20, 24)), whole))
        val dimmed = assertNotNull(LineBrightness.measure(line(rgb(255, 255, 255), rgb(200, 200, 205)), whole))
        assertTrue(selected > 0.8, "selected $selected")
        assertTrue(dimmed < 0.3, "dimmed $dimmed")
    }
}
