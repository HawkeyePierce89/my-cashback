package ws.karmanov.mycashback.ocr

import ws.karmanov.mycashback.core.ocr.PixelRect
import java.nio.FloatBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

/** The input preparation of the detector and the recogniser, against the reference's arithmetic. */
class PaddlePreprocessingTest {

    @Test
    fun theRealScreenshotsKeepTheirSizeAndRoundToTheStride() {
        assertEquals(Size(797, 1280), PaddleDetector.preprocessedSize(797, 1280))
        assertEquals(Size(800, 1280), PaddleDetector.detectorInputSize(797, 1280))
        assertEquals(Size(1280, 928), PaddleDetector.detectorInputSize(1280, 930))
        assertEquals(Size(864, 1280), PaddleDetector.detectorInputSize(874, 1280))
    }

    @Test
    fun aLongImageIsShrunkAndRoundedHalfToEven() {
        // 2000 / 2600 × 1300 = 1000 → 31.25 strides → 992; 2000 → 62.5 strides → 62 (half to even).
        assertEquals(Size(992, 1984), PaddleDetector.preprocessedSize(1300, 2600))
        assertEquals(Size(992, 1984), PaddleDetector.detectorInputSize(992, 1984))
    }

    @Test
    fun aSmallImageIsEnlargedToTheDetectorLimit() {
        assertEquals(Size(1472, 736), PaddleDetector.detectorInputSize(400, 200))
        // Under 30 px, the preprocessing enlarges it first.
        assertEquals(Size(448, 32), PaddleDetector.preprocessedSize(300, 20))
    }

    @Test
    fun aWideImageIsBoundedByTheLongestInputSide() {
        // 1080 × 40 would be enlarged to 19872 × 736; the longest side stops at 3200.
        assertEquals(Size(3200, 128), PaddleDetector.detectorInputSize(1080, 40))
        // The shortest last tile of a tall 1080-wide capture (271 rows) is not affected.
        assertEquals(Size(2944, 736), PaddleDetector.detectorInputSize(1080, 271))
    }

    @Test
    fun boxesAreReadTopToBottomThenLeftToRightWithinALine() {
        val boxes = listOf(
            PixelRect(100.0, 50.0, 150.0, 60.0),
            PixelRect(10.0, 55.0, 60.0, 65.0), // 5 px lower: the same line, further left
            PixelRect(10.0, 10.0, 60.0, 20.0),
            PixelRect(5.0, 70.0, 60.0, 80.0), // 15 px lower: the next line
        )
        val ordered = PaddleDetector.sortedForReading(boxes)
        assertEquals(listOf(boxes[2], boxes[1], boxes[0], boxes[3]), ordered)
    }

    @Test
    fun cropsAreBatchedBySortedRatio() {
        val ratios = listOf(5.0, 1.0, 3.0, 2.0, 8.0, 4.0, 7.0, 6.0)
        assertEquals(listOf(listOf(1, 3, 2, 5, 0, 7), listOf(6, 4)), PaddleRecognizer.batches(ratios))
    }

    @Test
    fun theBatchWidthFollowsItsWidestCrop() {
        assertEquals(320, PaddleRecognizer.batchWidth(320.0 / 48))
        assertEquals(480, PaddleRecognizer.batchWidth(10.0))
        assertEquals(96, PaddleRecognizer.resizedWidth(2.0, 320))
        assertEquals(97, PaddleRecognizer.resizedWidth(2.01, 320)) // ceil(96.48)
        assertEquals(320, PaddleRecognizer.resizedWidth(9.0, 320))
    }

    @Test
    fun aTallCropIsTurnedCounterClockwise() {
        // 2 wide, 3 high (ratio 1.5): pixel values are their index.
        val tall = ArgbPixels(2, 3, IntArray(6) { it })
        val crop = PaddleRecognizer.crop(tall, 0, 0, 2, 3)
        assertEquals(3, crop.width)
        assertEquals(2, crop.height)
        // numpy.rot90: the right column becomes the top row.
        assertEquals(listOf(1, 3, 5, 0, 2, 4), crop.argb.toList())
        // A wide crop is kept as is.
        val wide = PaddleRecognizer.crop(ArgbPixels(3, 2, IntArray(6) { it }), 1, 0, 2, 2)
        assertEquals(listOf(1, 2, 4, 5), wide.argb.toList())
    }

    @Test
    fun theLinearAxisAlignsPixelCentres() {
        val same = LinearAxis(4, 4)
        assertEquals(listOf(0, 1, 2, 3), same.index0.toList())
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0), same.weight1.toList())
        // Halving averages pixel pairs.
        val half = LinearAxis(4, 2)
        assertEquals(listOf(0, 2), half.index0.toList())
        assertEquals(listOf(0.5, 0.5), half.weight1.toList())
        // Doubling clamps at the edges.
        val double = LinearAxis(2, 4)
        assertEquals(listOf(0, 0, 0, 1), double.index0.toList())
        assertEquals(listOf(0.0, 0.25, 0.75, 0.0), double.weight1.toList())
    }

    @Test
    fun pixelsAreWrittenAsNormalisedBgrPlanes() {
        val red = 0xFFFF0000.toInt()
        val blue = 0xFF0000FF.toInt()
        val source = ArgbPixels(2, 1, intArrayOf(red, blue))
        val out = FloatBuffer.allocate(2 * 3 * 3) // 3 wide, padded by one column
        ImageResize.resizeNormalizedBgr(source, 0, 0, 2, 1, 2, 1, out, TensorTarget(offset = 3, rowStride = 3, planeStride = 1 * 3 * 2))
        // Plane 0 (blue) at offset 3, plane 1 (green) at 9, plane 2 (red) at 15.
        assertEquals(listOf(-1f, 1f, 0f), listOf(out[3], out[4], out[5]))
        assertEquals(listOf(-1f, -1f, 0f), listOf(out[9], out[10], out[11]))
        assertEquals(listOf(1f, -1f, 0f), listOf(out[15], out[16], out[17]))
    }

    @Test
    fun resizedValuesAreRoundedTo8Bits() {
        val source = ArgbPixels(2, 1, intArrayOf(0xFF000000.toInt(), 0xFF010101.toInt()))
        val out = FloatBuffer.allocate(3)
        ImageResize.resizeNormalizedBgr(source, 0, 0, 2, 1, 1, 1, out, TensorTarget(0, 1, 1))
        // The mean of 0 and 1 is 0.5, rounded half to even: 0.
        assertEquals(ImageResize.normalise(0.0), out[0])
    }
}
