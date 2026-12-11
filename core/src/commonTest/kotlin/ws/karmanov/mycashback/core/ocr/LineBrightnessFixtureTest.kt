package ws.karmanov.mycashback.core.ocr

import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.fixtures.Fixtures
import ws.karmanov.mycashback.core.parser.fixtures.PixelSample
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The common [LineBrightness] reproduces the committed fixture brightness on the same pixels: every
 * sample of `real/<shot>.pixels.json` is the crop that `fixturegen annotate` measured. The fixture
 * values are rounded to four decimals, so any larger difference is a formula error.
 */
class LineBrightnessFixtureTest {

    /** Serves the sample's crop at its origin inside an image of the original size, and nothing else. */
    private class CropPixels(sample: PixelSample) : PixelSource {
        override val width = sample.image.width
        override val height = sample.image.height
        private val crop = sample.crop
        private val rgb = Base64.decode(sample.rgb)

        override fun readArgb(left: Int, top: Int, width: Int, height: Int, into: IntArray) {
            assertTrue(
                left >= crop.left && top >= crop.top &&
                    left + width <= crop.left + crop.width && top + height <= crop.top + crop.height,
                "read $left,$top ${width}x$height outside the crop $crop",
            )
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val i = 3 * ((top - crop.top + y) * crop.width + (left - crop.left + x))
                    val r = rgb[i].toInt() and 0xFF
                    val g = rgb[i + 1].toInt() and 0xFF
                    val b = rgb[i + 2].toInt() and 0xFF
                    into[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    @Test
    fun brightnessMatchesTheCommittedFixturesOnTheSamePixels() {
        var maxDeviation = 0.0
        var count = 0
        var dimmest = 1.0
        for (shot in Fixtures.REAL_SHOTS) {
            for (sample in Fixtures.realPixels(shot).samples) {
                val at = "$shot.${sample.engine} line ${sample.line} (${sample.text})"
                val committed = assertNotNull(Fixtures.realInput(shot, sample.engine).lines[sample.line].brightness, at)
                val box = Box(sample.box.left, sample.box.top, sample.box.right, sample.box.bottom)
                val measured = assertNotNull(LineBrightness.measure(CropPixels(sample), box), at)
                val deviation = abs(measured - committed)
                assertTrue(deviation <= TOLERANCE, "$at: measured $measured, committed $committed")
                maxDeviation = maxOf(maxDeviation, deviation)
                dimmest = minOf(dimmest, committed)
                count++
            }
        }
        println("LineBrightnessFixtureTest: $count samples, maximum deviation $maxDeviation")
        assertEquals(16, count, "sample count")
        assertTrue(dimmest < 0.2, "the samples include a dimmed row, the dimmest is $dimmest")
    }

    private companion object {
        const val TOLERANCE = 0.0001
    }
}
