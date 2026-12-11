package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.ExperimentalForeignApi
import ws.karmanov.mycashback.core.ocr.LineBrightness
import ws.karmanov.mycashback.ui.testing.REAL_ENGINES
import ws.karmanov.mycashback.ui.testing.REAL_SHOTS
import ws.karmanov.mycashback.ui.testing.realPages
import ws.karmanov.mycashback.ui.testing.realScreenshot
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The iOS decoding check: brightness measured on the app's own decoding ([ImageDecoding]) and
 * [CgImagePixels] matches the committed fixture values of both engines within [TOLERANCE]. The
 * formula itself is checked on identical pixels by `LineBrightnessFixtureTest` in `:core`.
 */
@OptIn(ExperimentalForeignApi::class)
class VisionBrightnessTest {

    @Test
    fun appDecodingMatchesTheCommittedBrightness() {
        var maxDeviation = 0.0
        var measured = 0
        val problems = mutableListOf<String>()
        for (shot in REAL_SHOTS) {
            val decoded = decodeForTest(realScreenshot(shot))
            val pixels = try {
                assertNotNull(CgImagePixels.draw(decoded.image), "$shot: no pixels")
            } finally {
                decoded.release()
            }
            for (engine in REAL_ENGINES) {
                val page = realPages(shot, engine).single()
                assertEquals(page.imageWidth to page.imageHeight, pixels.width to pixels.height, "$shot: the decoded size")
                page.lines.forEachIndexed { index, line ->
                    val expected = line.brightness ?: return@forEachIndexed
                    val actual = assertNotNull(LineBrightness.measure(pixels, line.box), "$shot.$engine line $index: no brightness")
                    val deviation = abs(actual - expected)
                    maxDeviation = maxOf(maxDeviation, deviation)
                    measured++
                    if (deviation > TOLERANCE) problems += "$shot.$engine line $index \"${line.text}\": $actual, committed $expected"
                }
            }
        }
        println("vision: brightness on the app's decoding, $measured lines, maximum deviation ${maxDeviation}")
        assertTrue(measured > 0)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private companion object {
        const val TOLERANCE = 0.001
    }
}
