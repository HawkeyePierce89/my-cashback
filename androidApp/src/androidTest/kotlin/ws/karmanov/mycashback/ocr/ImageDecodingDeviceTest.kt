package ws.karmanov.mycashback.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** [ImageDecoding] on the device: every EXIF orientation turns the stored pixels upright. */
@RunWith(AndroidJUnit4::class)
class ImageDecodingDeviceTest {

    /** The colours of the four quadrants of the stored image: top-left, top-right, bottom-left, bottom-right. */
    private val quadrants = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)

    @Test
    fun everyOrientationIsAppliedAsItsTransformMapsPoints() {
        val width = 64
        val height = 32
        val stored = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stored)
        val paint = Paint()
        quadrants.forEachIndexed { i, color ->
            paint.color = color
            val left = (i % 2) * width / 2f
            val top = (i / 2) * height / 2f
            canvas.drawRect(left, top, left + width / 2f, top + height / 2f, paint)
        }
        for (orientation in 1..8) {
            val file = orientedJpeg(stored, orientation, "orientation-$orientation.jpg")
            assertEquals(orientation, ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
            val image = assertNotNull(ImageDecoding.decode { FileInputStream(file) })
            val transform = ExifTransform.of(orientation)
            val (orientedWidth, orientedHeight) = transform.orientedSize(width, height)
            assertEquals(orientedWidth to orientedHeight, image.originalWidth to image.originalHeight, "orientation $orientation")
            assertEquals(orientedWidth to orientedHeight, image.bitmap.width to image.bitmap.height)
            assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), image.bitmap.colorSpace)
            quadrants.forEachIndexed { i, color ->
                // The centre of quadrant i of the stored image, wherever the orientation puts it.
                val x = (i % 2) * width / 2.0 + width / 4.0
                val y = (i / 2) * height / 2.0 + height / 4.0
                val (ox, oy) = transform.mapPoint(x, y, width, height)
                val actual = image.bitmap.getPixel(ox.toInt(), oy.toInt())
                assertTrue(close(color, actual), "orientation $orientation, quadrant $i: %08x, expected %08x".format(actual, color))
            }
            image.bitmap.recycle()
        }
        stored.recycle()
    }

    @Test
    fun aLargeImageIsSampledButReportsItsOriginalSize() {
        // 4000 × 3000 (12 MP) decodes at half size.
        val big = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        big.eraseColor(Color.WHITE)
        val file = cacheFile("big.jpg")
        file.outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        big.recycle()
        val image = assertNotNull(ImageDecoding.decode { FileInputStream(file) })
        assertEquals(2000 to 1500, image.bitmap.width to image.bitmap.height)
        assertEquals(4000 to 3000, image.originalWidth to image.originalHeight)
        image.bitmap.recycle()
    }

    private fun close(expected: Int, actual: Int): Boolean =
        abs(Color.red(expected) - Color.red(actual)) <= 40 &&
            abs(Color.green(expected) - Color.green(actual)) <= 40 &&
            abs(Color.blue(expected) - Color.blue(actual)) <= 40
}
