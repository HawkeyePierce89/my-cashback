package ws.karmanov.mycashback.ocr

import android.media.ExifInterface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImageDecodingTest {

    @Test
    fun aScreenshotWithinTheLimitDecodesAtFullSize() {
        assertEquals(1, ImageDecoding.sampleSize(1300, 6000)) // 7.8 MP
        assertEquals(1, ImageDecoding.sampleSize(797, 6400))
        assertEquals(1, ImageDecoding.sampleSize(2800, 3000)) // exactly 8.4 MP
    }

    @Test
    fun aLargerImageIsSampledByThePowerOfTwoThatFits() {
        assertEquals(2, ImageDecoding.sampleSize(2900, 2900)) // 8.41 MP
        assertEquals(2, ImageDecoding.sampleSize(4000, 3000))
        assertEquals(4, ImageDecoding.sampleSize(8000, 6000)) // 48 MP → 3 MP
        assertEquals(8, ImageDecoding.sampleSize(20000, 20000)) // 400 MP → 6.25 MP
    }

    @Test
    fun theSampledSidesAreRoundedUp() {
        // 4097 × 4097 at 2: 2049² = 4.198 MP over a 4.198 MP limit only when rounded up.
        assertEquals(4, ImageDecoding.sampleSize(4097, 4097, maxPixels = 2049L * 2049 - 1))
        assertEquals(2, ImageDecoding.sampleSize(4097, 4097, maxPixels = 2049L * 2049))
    }

    @Test
    fun everyExifOrientationHasItsTransform() {
        val expected = mapOf(
            ExifInterface.ORIENTATION_NORMAL to ExifTransform(0, false),
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL to ExifTransform(0, true),
            ExifInterface.ORIENTATION_ROTATE_180 to ExifTransform(180, false),
            ExifInterface.ORIENTATION_FLIP_VERTICAL to ExifTransform(180, true),
            ExifInterface.ORIENTATION_TRANSPOSE to ExifTransform(90, true),
            ExifInterface.ORIENTATION_ROTATE_90 to ExifTransform(90, false),
            ExifInterface.ORIENTATION_TRANSVERSE to ExifTransform(270, true),
            ExifInterface.ORIENTATION_ROTATE_270 to ExifTransform(270, false),
            ExifInterface.ORIENTATION_UNDEFINED to ExifTransform.IDENTITY,
            42 to ExifTransform.IDENTITY,
        )
        for ((orientation, transform) in expected) assertEquals(transform, ExifTransform.of(orientation), "orientation $orientation")
        assertTrue(ExifTransform.of(ExifInterface.ORIENTATION_NORMAL).isIdentity)
    }

    @Test
    fun aQuarterTurnSwapsTheSides() {
        assertEquals(400 to 300, ExifTransform(0, true).orientedSize(400, 300))
        assertEquals(300 to 400, ExifTransform(90, false).orientedSize(400, 300))
        assertEquals(400 to 300, ExifTransform(180, true).orientedSize(400, 300))
        assertEquals(300 to 400, ExifTransform(270, true).orientedSize(400, 300))
    }

    /** Where the stored top-left corner and the point (1, 0) right of it land, for a 400 × 300 image. */
    private fun ExifTransform.corner() = mapPoint(0.0, 0.0, 400, 300) to mapPoint(1.0, 0.0, 400, 300)

    @Test
    fun pointsMapAsTheOrientationDescribes() {
        val w = 400.0
        val h = 300.0
        // Rotate 90° clockwise: the stored top-left goes to the top-right, the top row runs down.
        assertEquals((h to 0.0) to (h to 1.0), ExifTransform.of(ExifInterface.ORIENTATION_ROTATE_90).corner())
        // Rotate 180°: to the bottom-right.
        assertEquals((w to h) to (w - 1 to h), ExifTransform.of(ExifInterface.ORIENTATION_ROTATE_180).corner())
        // Rotate 270° clockwise: to the bottom-left, the top row runs up.
        assertEquals((0.0 to w) to (0.0 to w - 1), ExifTransform.of(ExifInterface.ORIENTATION_ROTATE_270).corner())
        // Mirror: to the top-right, the top row runs left.
        assertEquals((w to 0.0) to (w - 1 to 0.0), ExifTransform.of(ExifInterface.ORIENTATION_FLIP_HORIZONTAL).corner())
        // Vertical flip: to the bottom-left, the top row still runs right.
        assertEquals((0.0 to h) to (1.0 to h), ExifTransform.of(ExifInterface.ORIENTATION_FLIP_VERTICAL).corner())
        // Transpose (x, y) → (y, x).
        val transpose = ExifTransform.of(ExifInterface.ORIENTATION_TRANSPOSE)
        assertEquals(30.0 to 20.0, transpose.mapPoint(20.0, 30.0, 400, 300))
        // Transverse (x, y) → (h − y, w − x).
        val transverse = ExifTransform.of(ExifInterface.ORIENTATION_TRANSVERSE)
        assertEquals((h - 30) to (w - 20), transverse.mapPoint(20.0, 30.0, 400, 300))
    }

    @Test
    fun everyTransformMapsTheImageOntoItsOrientedRect() {
        for (orientation in 1..8) {
            val transform = ExifTransform.of(orientation)
            val (ow, oh) = transform.orientedSize(400, 300)
            val corners = listOf(0.0 to 0.0, 400.0 to 0.0, 0.0 to 300.0, 400.0 to 300.0)
                .map { (x, y) -> transform.mapPoint(x, y, 400, 300) }
                .toSet()
            val oriented = setOf(0.0 to 0.0, ow.toDouble() to 0.0, 0.0 to oh.toDouble(), ow.toDouble() to oh.toDouble())
            assertEquals(oriented, corners, "orientation $orientation")
        }
    }

    @Test
    fun theExifStreamReadsFullyUntilTheEnd() {
        // A source that hands out at most 3 bytes per read, like a pipe.
        val data = ByteArray(10) { it.toByte() }
        val trickle = object : java.io.InputStream() {
            private var position = 0

            override fun read(): Int = if (position < data.size) data[position++].toInt() else -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (position >= data.size) return -1
                val count = minOf(3, len, data.size - position)
                System.arraycopy(data, position, b, off, count)
                position += count
                return count
            }
        }
        val stream = FullReadInputStream(trickle)
        val buffer = ByteArray(8)
        assertEquals(8, stream.read(buffer, 0, 8))
        assertEquals((0 until 8).map { it.toByte() }, buffer.toList())
        assertEquals(2, stream.read(buffer, 0, 8), "short only at the end")
        assertEquals(-1, stream.read(buffer, 0, 8))
    }
}
