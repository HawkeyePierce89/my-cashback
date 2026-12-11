package ws.karmanov.mycashback.ocr

import android.graphics.Bitmap
import ws.karmanov.mycashback.core.ocr.PixelSource

/**
 * The pixels of an `ARGB_8888` sRGB [Bitmap] for the shared OCR code ([ws.karmanov.mycashback.core.ocr.LineBrightness])
 * and the model input. Reads go straight to the bitmap, region by region, so nothing holds a copy
 * of the whole image.
 */
class BitmapPixels(private val bitmap: Bitmap) : PixelSource {
    override val width: Int get() = bitmap.width

    override val height: Int get() = bitmap.height

    override fun readArgb(left: Int, top: Int, width: Int, height: Int, into: IntArray) {
        bitmap.getPixels(into, 0, width, left, top, width, height)
    }
}
