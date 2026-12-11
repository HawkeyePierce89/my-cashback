package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.CoreGraphics.kCGInterpolationNone
import ws.karmanov.mycashback.core.ocr.PixelSource

/**
 * The pixels of a decoded screenshot as 8-bit sRGB, for [ws.karmanov.mycashback.core.ocr.LineBrightness].
 *
 * The image is drawn into an sRGB RGBA8 bitmap exactly as `tools/fixtures/fixturegen.swift` draws it
 * for the committed brightness values: no alpha (`noneSkipLast`), big-endian byte order, no
 * interpolation, first row on top. An image in another colour space is converted to sRGB by the draw.
 */
@OptIn(ExperimentalForeignApi::class)
internal class CgImagePixels private constructor(
    override val width: Int,
    override val height: Int,
    private val rgba: ByteArray,
) : PixelSource {

    override fun readArgb(left: Int, top: Int, width: Int, height: Int, into: IntArray) {
        for (y in 0 until height) {
            var source = ((top + y) * this.width + left) * 4
            var target = y * width
            repeat(width) {
                val r = rgba[source].toInt() and 0xFF
                val g = rgba[source + 1].toInt() and 0xFF
                val b = rgba[source + 2].toInt() and 0xFF
                into[target++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                source += 4
            }
        }
    }

    companion object {
        /** Draws [image] into a new sRGB RGBA8 bitmap; null when the bitmap context cannot be made. */
        fun draw(image: CGImageRef): CgImagePixels? {
            val width = CGImageGetWidth(image).toInt()
            val height = CGImageGetHeight(image).toInt()
            if (width <= 0 || height <= 0) return null
            val bytesPerRow = width * 4
            val rgba = ByteArray(bytesPerRow * height)
            val space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB) ?: return null
            try {
                // The context writes through the pinned address while drawing, so it is created,
                // drawn into and released while the array stays pinned.
                val drawn = rgba.usePinned { pinned ->
                    val context = CGBitmapContextCreate(
                        data = pinned.addressOf(0),
                        width = width.convert(),
                        height = height.convert(),
                        bitsPerComponent = 8u,
                        bytesPerRow = bytesPerRow.convert(),
                        space = space,
                        bitmapInfo = CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value or kCGBitmapByteOrder32Big,
                    ) ?: return@usePinned false
                    try {
                        CGContextSetInterpolationQuality(context, kCGInterpolationNone)
                        CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), image)
                    } finally {
                        CGContextRelease(context)
                    }
                    true
                }
                return if (drawn) CgImagePixels(width, height, rgba) else null
            } finally {
                CGColorSpaceRelease(space)
            }
        }
    }
}
