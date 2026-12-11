package ws.karmanov.mycashback.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * A decoded, upright screenshot.
 *
 * @property bitmap the pixels, `ARGB_8888` in sRGB, with the EXIF orientation applied; possibly
 *   sampled down from the original (see [ImageDecoding.MAX_PIXELS]).
 * @property originalWidth the width of the original image once oriented, the space OCR boxes are
 *   reported in.
 * @property originalHeight its height.
 */
class DecodedImage(
    val bitmap: Bitmap,
    val originalWidth: Int,
    val originalHeight: Int,
)

/**
 * How an EXIF orientation turns the stored pixels upright: a clockwise [rotation] (0, 90, 180 or
 * 270 degrees), then, when [mirror] is set, a horizontal flip of the rotated image.
 */
internal data class ExifTransform(val rotation: Int, val mirror: Boolean) {

    /** Whether the stored pixels are already upright. */
    val isIdentity: Boolean get() = rotation == 0 && !mirror

    /** The size of a `width × height` image once transformed. */
    fun orientedSize(width: Int, height: Int): Pair<Int, Int> =
        if (rotation % 180 == 0) width to height else height to width

    /**
     * Where the point `(x, y)` of a `width × height` image (continuous coordinates, top-left origin,
     * so a corner is `(width, height)`) lands in the oriented image.
     */
    fun mapPoint(x: Double, y: Double, width: Int, height: Int): Pair<Double, Double> {
        val (rx, ry) = when (rotation) {
            0 -> x to y
            90 -> (height - y) to x
            180 -> (width - x) to (height - y)
            270 -> y to (width - x)
            else -> error("rotation $rotation")
        }
        val orientedWidth = orientedSize(width, height).first
        return if (mirror) (orientedWidth - rx) to ry else rx to ry
    }

    /** The same transform as an Android [Matrix], for `Bitmap.createBitmap`. */
    fun toMatrix(): Matrix = Matrix().apply {
        postRotate(rotation.toFloat())
        if (mirror) postScale(-1f, 1f)
    }

    companion object {
        /** No change. */
        val IDENTITY = ExifTransform(0, false)

        /**
         * The transform of an EXIF orientation tag value (1–8); an unknown value is treated as 1.
         * The flips are expressed as rotation then mirror: 2 mirrors, 4 (vertical flip) is 180 then
         * mirror, 5 (transpose) is 90 then mirror, 7 (transverse) is 270 then mirror.
         */
        fun of(orientation: Int): ExifTransform = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifTransform(0, true)
            ExifInterface.ORIENTATION_ROTATE_180 -> ExifTransform(180, false)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifTransform(180, true)
            ExifInterface.ORIENTATION_TRANSPOSE -> ExifTransform(90, true)
            ExifInterface.ORIENTATION_ROTATE_90 -> ExifTransform(90, false)
            ExifInterface.ORIENTATION_TRANSVERSE -> ExifTransform(270, true)
            ExifInterface.ORIENTATION_ROTATE_270 -> ExifTransform(270, false)
            else -> IDENTITY
        }
    }
}

/** Decodes a screenshot stream into an upright sRGB bitmap of bounded size. */
object ImageDecoding {

    /** The decoded image holds at most this many pixels; a larger one is sampled down. */
    const val MAX_PIXELS = 8_400_000L

    /**
     * The `inSampleSize` for a `width × height` image: the smallest power of two that keeps the
     * decoded image (each side divided and rounded up, as the decoder does) within [maxPixels].
     * A 1300 × 6000 screenshot (7.8 MP) decodes at full size.
     */
    fun sampleSize(width: Int, height: Int, maxPixels: Long = MAX_PIXELS): Int {
        require(width > 0 && height > 0 && maxPixels > 0) { "empty image" }
        var sample = 1
        while (ceilDiv(width, sample) * ceilDiv(height, sample) > maxPixels) sample *= 2
        return sample
    }

    private fun ceilDiv(value: Int, divisor: Int): Long = ((value + divisor - 1L) / divisor)

    /**
     * Decodes the image that [open] streams, opening it up to three times: the EXIF orientation
     * (the platform `android.media.ExifInterface`, through [FullReadInputStream]), the bounds, then
     * the pixels. Nothing is copied to
     * app storage. The pixels are decoded as `ARGB_8888` in sRGB, sampled down by [sampleSize], and
     * turned upright.
     *
     * Returns null when the data is not a decodable image. An exception from [open] propagates.
     */
    fun decode(open: () -> InputStream): DecodedImage? {
        val orientation = try {
            open().use { ExifInterface(FullReadInputStream(it)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Not an image with EXIF data; the decoder decides whether it is an image at all.
            ExifInterface.ORIENTATION_NORMAL
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }
        val stored = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val transform = ExifTransform.of(orientation)
        val upright = if (transform.isIdentity) {
            stored
        } else {
            Bitmap.createBitmap(stored, 0, 0, stored.width, stored.height, transform.toMatrix(), false)
                .also { if (it !== stored) stored.recycle() }
        }
        val (originalWidth, originalHeight) = transform.orientedSize(bounds.outWidth, bounds.outHeight)
        return DecodedImage(upright, originalWidth, originalHeight)
    }
}

/**
 * A stream whose `read(buffer, offset, length)` returns fewer than `length` bytes only at the end of
 * the data. The platform `ExifInterface` of API 26 checks the format on one 5000-byte read and
 * ignores the EXIF data when that read comes back short, which a content provider's stream (a pipe)
 * may do. An image shorter than 5000 bytes still has its orientation ignored there; no screenshot is
 * that small.
 */
internal class FullReadInputStream(input: InputStream) : FilterInputStream(input) {
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        var total = 0
        while (total < length) {
            val count = super.read(buffer, offset + total, length - total)
            if (count < 0) return if (total == 0) -1 else total
            total += count
        }
        return total
    }
}
