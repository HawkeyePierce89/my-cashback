package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberSInt64Type
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.CGImageSourceGetCount
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCacheImmediately
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One decoded screenshot: [image] upright (its orientation applied), at most [ImageDecoding.MAX_PIXELS]
 * pixels, and the size of the upright original, which may be larger when the image was scaled down.
 * The caller owns [image] and frees it with [release].
 */
@OptIn(ExperimentalForeignApi::class)
internal class DecodedImage(
    val image: CGImageRef,
    val originalWidth: Int,
    val originalHeight: Int,
) {
    val width: Int get() = CGImageGetWidth(image).toInt()
    val height: Int get() = CGImageGetHeight(image).toInt()

    fun release() = CGImageRelease(image)
}

/** Decodes screenshot bytes with ImageIO, in memory, the same way for recognition and brightness. */
@OptIn(ExperimentalForeignApi::class)
internal object ImageDecoding {

    /** The largest decoded image, in pixels, as on Android: a 1300 × 6000 capture decodes at full size. */
    const val MAX_PIXELS = 8_400_000L

    /**
     * Decodes [data]: `CGImageSourceCreateThumbnailAtIndex` from the full image (never an embedded
     * thumbnail), with the orientation applied and the longest side limited by [maxPixelSize]. Null
     * when the data is not a readable image.
     */
    fun decode(data: NSData): DecodedImage? {
        if (data.length.toLong() == 0L) return null
        @Suppress("UNCHECKED_CAST")
        val cfData = CFBridgingRetain(data) as platform.CoreFoundation.CFDataRef? ?: return null
        try {
            val source = CGImageSourceCreateWithData(cfData, null) ?: return null
            try {
                if (CGImageSourceGetCount(source).toLong() < 1L) return null
                val size = orientedSize(source) ?: return null
                val maxSide = maxPixelSize(size.first, size.second)
                val image = thumbnail(source, maxSide) ?: return null
                // Unscaled, the decoded image is the upright original itself; scaled, the original
                // size comes from the properties.
                val original = if (maxSide == max(size.first, size.second)) {
                    CGImageGetWidth(image).toInt() to CGImageGetHeight(image).toInt()
                } else {
                    size
                }
                return DecodedImage(image, original.first, original.second)
            } finally {
                CFRelease(source)
            }
        } finally {
            CFRelease(cfData)
        }
    }

    /**
     * The `kCGImageSourceThumbnailMaxPixelSize` for an upright `width × height` image: its longest
     * side, scaled down just enough that the decoded image has at most [maxPixels] pixels, with the
     * short side rounded up. The pixel count grows with the side, so the largest side within the
     * limit is found by a binary search, below the unrounded estimate (an extremely narrow image
     * would otherwise take millions of one-pixel steps).
     */
    fun maxPixelSize(width: Int, height: Int, maxPixels: Long = MAX_PIXELS): Int {
        val longest = max(width, height)
        val shortest = min(width, height)
        if (longest <= 0) return 0
        if (longest.toLong() * shortest <= maxPixels) return longest
        fun fits(side: Int): Boolean {
            val scaledShort = (shortest.toLong() * side + longest - 1) / longest
            return side.toLong() * scaledShort <= maxPixels
        }
        var low = 1
        // The unrounded side, plus one against floating-point error, bounds the answer from above.
        var high = (floor(longest * sqrt(maxPixels.toDouble() / (longest.toLong() * shortest))).toLong() + 1)
            .coerceIn(1L, longest.toLong()).toInt()
        // The answer is in [low, high]: low always fits (a 1-pixel side is within any limit).
        while (low < high) {
            val middle = low + (high - low + 1) / 2
            if (fits(middle)) low = middle else high = middle - 1
        }
        return low
    }

    /** Whether an EXIF orientation (1–8) turns the image by 90°, swapping its width and height. */
    fun swapsSides(orientation: Int): Boolean = orientation in 5..8

    /** The upright size of the first image of [source], from its properties; null when unknown. */
    private fun orientedSize(source: platform.ImageIO.CGImageSourceRef): Pair<Int, Int>? {
        val properties = CGImageSourceCopyPropertiesAtIndex(source, 0u, null) ?: return null
        try {
            val width = intProperty(properties, kCGImagePropertyPixelWidth) ?: return null
            val height = intProperty(properties, kCGImagePropertyPixelHeight) ?: return null
            if (width <= 0 || height <= 0) return null
            val orientation = intProperty(properties, kCGImagePropertyOrientation) ?: 1
            return if (swapsSides(orientation)) height to width else width to height
        } finally {
            CFRelease(properties)
        }
    }

    private fun intProperty(properties: CFDictionaryRef, key: CFStringRef?): Int? = memScoped {
        val number: CFTypeRef = CFDictionaryGetValue(properties, key) ?: return null
        val value = alloc<platform.posix.int64_tVar>()
        @Suppress("UNCHECKED_CAST")
        if (!CFNumberGetValue(number as CFNumberRef, kCFNumberSInt64Type, value.ptr)) return null
        value.value.toInt()
    }

    private fun thumbnail(source: platform.ImageIO.CGImageSourceRef, maxSide: Int): CGImageRef? = memScoped {
        val options = CFDictionaryCreateMutable(null, 4, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
            ?: return null
        val side = alloc<platform.posix.int64_tVar>().apply { value = maxSide.toLong() }
        val sideNumber = CFNumberCreate(null, kCFNumberSInt64Type, side.ptr)
        try {
            CFDictionarySetValue(options, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
            CFDictionarySetValue(options, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
            CFDictionarySetValue(options, kCGImageSourceShouldCacheImmediately, kCFBooleanTrue)
            CFDictionarySetValue(options, kCGImageSourceThumbnailMaxPixelSize, sideNumber)
            CGImageSourceCreateThumbnailAtIndex(source, 0u.convert(), options)
        } finally {
            if (sideNumber != null) CFRelease(sideNumber)
            CFRelease(options)
        }
    }
}
