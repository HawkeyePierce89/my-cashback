package ws.karmanov.mycashback.ocr

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.core.ocr.LineBrightness
import ws.karmanov.mycashback.core.parser.Box
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Brightness on Android pixels. The decoding check compares [LineBrightness] on `BitmapFactory`
 * pixels with the committed values (written from Core Graphics pixels, another JPEG decoder); the
 * plumbing check feeds the exact fixture pixels through [BitmapPixels], so a difference in the first
 * is attributed to decoding, not to the pixel path.
 */
@RunWith(AndroidJUnit4::class)
class PaddleBrightnessTest {

    @Test
    fun decodedPixelsGiveTheFixtureBrightness() {
        var maxDeviation = 0.0
        var measured = 0
        for (shot in REAL_SHOTS) {
            val image = assertNotNull(ImageDecoding.decode { ByteArrayInputStream(realScreenshot(shot)) })
            val pixels = BitmapPixels(image.bitmap)
            for (engine in listOf("paddle", "vision")) {
                for (line in fixtureLines(shot, engine)) {
                    val expected = line.brightness ?: continue
                    val actual = assertNotNull(LineBrightness.measure(pixels, line.box), "$shot $engine \"${line.text}\"")
                    val deviation = abs(actual - expected)
                    maxDeviation = maxOf(maxDeviation, deviation)
                    measured++
                    assertTrue(deviation <= DECODING_TOLERANCE, "$shot $engine \"${line.text}\": $actual, fixture $expected")
                }
            }
            image.bitmap.recycle()
        }
        Log.i(OCR_TAG, "brightness on BitmapFactory pixels: $measured lines, maximum deviation %.5f".format(maxDeviation))
        assertTrue(measured > 0)
    }

    @Test
    fun theFixturePixelsThroughBitmapPixelsGiveTheFixtureBrightness() {
        var maxDeviation = 0.0
        var measured = 0
        for (shot in REAL_SHOTS) {
            val references = mapOf("paddle" to fixtureLines(shot, "paddle"), "vision" to fixtureLines(shot, "vision"))
            for (element in testJson("real/$shot.pixels.json")["samples"]!!.jsonArray) {
                val sample = element.jsonObject
                val engine = sample["engine"]!!.jsonPrimitive.content
                val line = references.getValue(engine)[sample["line"]!!.jsonPrimitive.int]
                val image = sample["image"]!!.jsonObject
                val crop = sample["crop"]!!.jsonObject
                val box = sample["box"]!!.jsonObject.let {
                    Box(it["left"]!!.jsonPrimitive.double, it["top"]!!.jsonPrimitive.double, it["right"]!!.jsonPrimitive.double, it["bottom"]!!.jsonPrimitive.double)
                }
                assertEquals(line.box, box, "$shot $engine line ${sample["line"]}: the sample's box")
                val rgb = Base64.decode(sample["rgb"]!!.jsonPrimitive.content, Base64.DEFAULT)
                val width = crop.int("width")
                val height = crop.int("height")
                assertEquals(3 * width * height, rgb.size)
                val argb = IntArray(width * height) { i ->
                    val r = rgb[3 * i].toInt() and 0xFF
                    val g = rgb[3 * i + 1].toInt() and 0xFF
                    val b = rgb[3 * i + 2].toInt() and 0xFF
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                // The crop at its origin in an image of the original size; the rest stays black.
                val bitmap = Bitmap.createBitmap(image.int("width"), image.int("height"), Bitmap.Config.ARGB_8888)
                bitmap.setPixels(argb, 0, width, crop.int("left"), crop.int("top"), width, height)
                val actual = assertNotNull(LineBrightness.measure(BitmapPixels(bitmap), box))
                bitmap.recycle()
                val expected = assertNotNull(line.brightness)
                val deviation = abs(actual - expected)
                maxDeviation = maxOf(maxDeviation, deviation)
                measured++
                assertTrue(deviation <= SAME_PIXEL_TOLERANCE, "$shot $engine \"${line.text}\": $actual, fixture $expected")
            }
        }
        Log.i(OCR_TAG, "brightness on the fixture pixels through BitmapPixels: $measured samples, maximum deviation %.6f".format(maxDeviation))
        assertEquals(16, measured, "every committed sample")
    }

    private companion object {
        /** A different JPEG decoder from the fixture tool's. */
        const val DECODING_TOLERANCE = 0.02

        /** The same pixels: only the fixtures' 4-decimal rounding (Task 5's tolerance). */
        const val SAME_PIXEL_TOLERANCE = 0.0001
    }
}
