package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import ws.karmanov.mycashback.ui.testing.REAL_SHOTS
import ws.karmanov.mycashback.ui.testing.realPages
import ws.karmanov.mycashback.ui.testing.realScreenshot
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The iOS decoding: the size limit, the orientation and the original size. */
@OptIn(ExperimentalForeignApi::class)
class ImageDecodingTest {

    @Test
    fun imagesWithinTheLimitKeepTheirSize() {
        assertEquals(6000, ImageDecoding.maxPixelSize(1300, 6000))
        assertEquals(1280, ImageDecoding.maxPixelSize(797, 1280))
        assertEquals(3000, ImageDecoding.maxPixelSize(3000, 2800))
    }

    @Test
    fun largerImagesAreScaledToAtMostTheLimit() {
        val sizes = listOf(
            4000 to 3000, 3024 to 4032, 2000 to 9000, 12000 to 12000,
            // Extremely narrow images: the short side rounds up to one pixel.
            1 to 100_000_000, 100_000_000 to 1, 1 to Int.MAX_VALUE, 3 to 50_000_000,
        )
        for ((width, height) in sizes) {
            val side = ImageDecoding.maxPixelSize(width, height)
            val longest = maxOf(width, height)
            val shortest = minOf(width, height)
            val scaledShort = ceil(shortest.toDouble() * side / longest).toLong()
            assertTrue(side < longest, "$width × $height is scaled")
            assertTrue(side.toLong() * scaledShort <= ImageDecoding.MAX_PIXELS, "$width × $height: $side × $scaledShort")
            // One pixel more would go over the limit: the scale is as large as allowed.
            val next = side + 1
            assertTrue(next.toLong() * ceil(shortest.toDouble() * next / longest).toLong() > ImageDecoding.MAX_PIXELS || next >= longest)
        }
    }

    @Test
    fun onlyTheQuarterTurnsSwapTheSides() {
        assertFalse((1..4).any(ImageDecoding::swapsSides))
        assertTrue((5..8).all(ImageDecoding::swapsSides))
    }

    @Test
    fun realScreenshotsDecodeAtFullSize() {
        for (shot in REAL_SHOTS) {
            val decoded = decodeForTest(realScreenshot(shot))
            val fixture = realPages(shot, "vision").single()
            assertEquals(fixture.imageWidth to fixture.imageHeight, decoded.width to decoded.height, shot)
            assertEquals(fixture.imageWidth to fixture.imageHeight, decoded.originalWidth to decoded.originalHeight, shot)
            decoded.release()
        }
    }

    @Test
    fun aLargeImageIsDecodedSmallerButKeepsItsOriginalSize() {
        val image = drawImage(4000, 3000) { context ->
            CGContextSetRGBFillColor(context, 1.0, 1.0, 1.0, 1.0)
            CGContextFillRect(context, CGRectMake(0.0, 0.0, 4000.0, 3000.0))
        }
        val png = encode(image, "public.png", orientation = 6)
        CGImageRelease(image)
        val decoded = ImageDecoding.decode(png) ?: error("not decoded")
        try {
            // Orientation 6 turns the stored 4000 × 3000 upright to 3000 × 4000.
            assertEquals(3000 to 4000, decoded.originalWidth to decoded.originalHeight)
            assertTrue(decoded.height > decoded.width, "the decoded image is upright")
            assertTrue(decoded.width.toLong() * decoded.height <= ImageDecoding.MAX_PIXELS, "${decoded.width} × ${decoded.height}")
            assertEquals(ImageDecoding.maxPixelSize(3000, 4000), decoded.height)
        } finally {
            decoded.release()
        }
    }

    @Test
    fun bytesThatAreNoImageDecodeToNothing() {
        assertNull(ImageDecoding.decode(ByteArray(0).toNSData()))
        assertNull(ImageDecoding.decode("not an image".encodeToByteArray().toNSData()))
    }
}
