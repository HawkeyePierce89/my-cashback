package ws.karmanov.mycashback.core.ocr

import ws.karmanov.mycashback.core.ocr.ArrayPixels.Companion.grey
import ws.karmanov.mycashback.core.parser.Box
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OcrPageBuilderTest {

    private fun line(text: String, left: Double, top: Double, right: Double, bottom: Double, confidence: Double = 0.9) =
        EngineLine(text, PixelRect(left, top, right, bottom), confidence)

    private fun assertBox(expected: Box, actual: Box) {
        assertEquals(expected.left, actual.left, 1e-12, "left")
        assertEquals(expected.top, actual.top, 1e-12, "top")
        assertEquals(expected.right, actual.right, 1e-12, "right")
        assertEquals(expected.bottom, actual.bottom, 1e-12, "bottom")
    }

    @Test
    fun aQuadBecomesItsBoundingRectangle() {
        assertEquals(PixelRect(8.0, 18.0, 112.0, 42.0), PixelRect.boundingQuad(10.0, 20.0, 110.0, 18.0, 112.0, 40.0, 8.0, 42.0))
        assertEquals(PixelRect(5.0, 6.0, 5.0, 6.0), PixelRect.boundingQuad(5.0, 6.0))
        assertNull(PixelRect.boundingQuad())
        assertNull(PixelRect.boundingQuad(1.0, 2.0, 3.0))
    }

    @Test
    fun offsetMovesARectDown() {
        assertEquals(PixelRect(1.0, 102.0, 3.0, 104.0), PixelRect(1.0, 2.0, 3.0, 4.0).offsetY(100.0))
    }

    @Test
    fun boxesAreNormalisedByTheImageSize() {
        val page = OcrPageBuilder.build(1000, 2000, listOf(line("5% Такси", 100.0, 200.0, 500.0, 260.0)), null)
        assertEquals(1000, page.imageWidth)
        assertEquals(2000, page.imageHeight)
        assertEquals("5% Такси", page.lines.single().text)
        assertBox(Box(0.1, 0.1, 0.5, 0.13), page.lines.single().box)
    }

    @Test
    fun boxesAreClampedToTheImage() {
        val page = OcrPageBuilder.build(1000, 2000, listOf(line("a", -10.0, -5.0, 1010.0, 30.0)), null)
        assertBox(Box(0.0, 0.0, 1.0, 0.015), page.lines.single().box)
    }

    @Test
    fun invalidBoxesAreDropped() {
        val lines = listOf(
            line("zero width", 100.0, 10.0, 100.0, 30.0),
            line("inverted", 200.0, 30.0, 100.0, 10.0),
            line("right of the image", 1100.0, 10.0, 1200.0, 30.0),
            line("below the image", 10.0, 2100.0, 200.0, 2130.0),
            line("not a number", Double.NaN, 10.0, 100.0, 30.0),
            line("infinite", 10.0, 10.0, Double.POSITIVE_INFINITY, 30.0),
            line("kept", 10.0, 10.0, 100.0, 30.0),
        )
        assertEquals(listOf("kept"), OcrPageBuilder.build(1000, 2000, lines, null).lines.map { it.text })
    }

    @Test
    fun linesKeepTheEngineOrder() {
        val lines = listOf(
            line("second row", 10.0, 300.0, 100.0, 330.0),
            line("first row", 10.0, 100.0, 100.0, 130.0),
        )
        assertEquals(listOf("second row", "first row"), OcrPageBuilder.build(1000, 2000, lines, null).lines.map { it.text })
    }

    @Test
    fun confidenceIsClamped() {
        val lines = listOf(
            line("high", 10.0, 10.0, 100.0, 30.0, confidence = 1.3),
            line("low", 10.0, 10.0, 100.0, 30.0, confidence = -0.2),
            line("unknown", 10.0, 10.0, 100.0, 30.0, confidence = Double.NaN),
            line("normal", 10.0, 10.0, 100.0, 30.0, confidence = 0.75),
        )
        assertEquals(listOf(1.0, 0.0, 0.0, 0.75), OcrPageBuilder.build(1000, 2000, lines, null).lines.map { it.confidence })
    }

    @Test
    fun brightnessIsMeasuredOnThePixels() {
        // Text pixels at (2..3, 1) on black in a 10 × 4 image; the line box covers x 0..5, y 1..2.
        val pixels = ArrayPixels.of(10, 4, grey(0)) { x, y -> if (y == 1 && x in 2..3) grey(255) else null }
        val page = OcrPageBuilder.build(10, 4, listOf(line("a", 0.0, 1.0, 5.0, 2.0)), pixels)
        // n = 5, k = 1: the brightest pixel is 1.0 away from the black background.
        assertEquals(1.0, assertNotNull(page.lines.single().brightness), 1e-12)
        assertEquals(listOf(listOf(0, 1, 5, 1)), pixels.reads)
    }

    @Test
    fun brightnessIsMeasuredOnAScaledImageAtTheNormalisedBox() {
        // The engine saw a 20 × 8 original; the pixels are a 10 × 4 copy.
        val pixels = ArrayPixels.of(10, 4, grey(0)) { x, y -> if (y == 1 && x in 2..3) grey(255) else null }
        val page = OcrPageBuilder.build(20, 8, listOf(line("a", 0.0, 2.0, 10.0, 4.0)), pixels)
        assertEquals(1.0, assertNotNull(page.lines.single().brightness), 1e-12)
        assertEquals(listOf(listOf(0, 1, 5, 1)), pixels.reads)
    }

    @Test
    fun withoutPixelsBrightnessIsUnknown() {
        val page = OcrPageBuilder.build(1000, 2000, listOf(line("a", 10.0, 10.0, 100.0, 30.0)), null)
        assertNull(page.lines.single().brightness)
    }

    @Test
    fun anEmptyImageGivesNoLines() {
        val page = OcrPageBuilder.build(0, 2000, listOf(line("a", 10.0, 10.0, 100.0, 30.0)), null)
        assertTrue(page.lines.isEmpty())
        assertEquals(0, page.imageWidth)
        assertTrue(OcrPageBuilder.build(1000, 2000, emptyList(), null).lines.isEmpty())
    }
}
