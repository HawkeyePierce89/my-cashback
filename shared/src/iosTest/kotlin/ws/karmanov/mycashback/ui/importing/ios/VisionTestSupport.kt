package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDataRef
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFNumberSInt32Type
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextRotateCTM
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.kCGInterpolationHigh
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSMutableData
import platform.Foundation.dataWithBytes
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.kCGImagePropertyOrientation
import platform.posix.int32_tVar
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.test.fail
import kotlin.time.TimeSource

/** [this] bytes as `NSData`, copied. */
@OptIn(ExperimentalForeignApi::class)
fun ByteArray.toNSData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.dataWithBytes(it.addressOf(0), size.convert()) }

/** The page of a recognition that must succeed. */
fun RecognitionResult.page(): OcrPage = (this as? RecognitionResult.Page)?.page ?: fail("recognition failed: $this")

/** Runs [block] and prints how long it took, labelled [what]. */
inline fun <T> timed(what: String, block: () -> T): T {
    val mark = TimeSource.Monotonic.markNow()
    val result = block()
    println("vision: $what took ${mark.elapsedNow().inWholeMilliseconds} ms")
    return result
}

/** The lines of [page], one per line, for the log. */
fun describe(page: OcrPage): String = page.lines.joinToString("\n") { line ->
    val b = line.box
    "  \"${line.text}\" [${round4(b.left)}, ${round4(b.top)}, ${round4(b.right)}, ${round4(b.bottom)}] " +
        "confidence ${round4(line.confidence)}, brightness ${line.brightness?.let(::round4)}"
}

/** [value] with four decimals. */
fun round4(value: Double): String {
    val scaled = kotlin.math.round(value * 10_000).toLong()
    val sign = if (scaled < 0) "-" else ""
    val abs = kotlin.math.abs(scaled)
    return "$sign${abs / 10_000}.${(abs % 10_000).toString().padStart(4, '0')}"
}

/** Intersection over union of two normalised boxes. */
fun iou(a: Box, b: Box): Double {
    val w = min(a.right, b.right) - max(a.left, b.left)
    val h = min(a.bottom, b.bottom) - max(a.top, b.top)
    if (w <= 0 || h <= 0) return 0.0
    val intersection = w * h
    val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - intersection
    return intersection / union
}

/** Decodes [bytes] with the app's decoding; the caller releases the image. */
internal fun decodeForTest(bytes: ByteArray): DecodedImage = ImageDecoding.decode(bytes.toNSData()) ?: fail("cannot decode the test image")

/**
 * Draws into a new `width × height` sRGB RGBA8 bitmap with [draw] and returns its image; the caller
 * releases it.
 */
@OptIn(ExperimentalForeignApi::class)
fun drawImage(width: Int, height: Int, draw: (CGContextRef) -> Unit): CGImageRef {
    val space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
    val context = CGBitmapContextCreate(
        null, width.convert(), height.convert(), 8u, 0u, space,
        CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value or kCGBitmapByteOrder32Big,
    ) ?: fail("cannot create a $width × $height bitmap")
    try {
        draw(context)
        return CGBitmapContextCreateImage(context) ?: fail("cannot snapshot the bitmap")
    } finally {
        CGContextRelease(context)
        CGColorSpaceRelease(space)
    }
}

/**
 * Encodes [image] as [type] ("public.jpeg" or "public.png") with ImageIO, tagged with the EXIF
 * [orientation] when given.
 */
@OptIn(ExperimentalForeignApi::class)
fun encode(image: CGImageRef, type: String, orientation: Int? = null): NSData = memScoped {
    val out = NSMutableData()
    @Suppress("UNCHECKED_CAST")
    val cfOut = CFBridgingRetain(out) as CFMutableDataRef
    val cfType = CFStringCreateWithCString(null, type, kCFStringEncodingUTF8)
    val destination = CGImageDestinationCreateWithData(cfOut, cfType, 1u, null) ?: fail("cannot encode $type")
    val properties = CFDictionaryCreateMutable(null, 1, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    val value = alloc<int32_tVar>().apply { this.value = orientation ?: 1 }
    val number = CFNumberCreate(null, kCFNumberSInt32Type, value.ptr)
    if (orientation != null) CFDictionarySetValue(properties, kCGImagePropertyOrientation, number)
    CGImageDestinationAddImage(destination, image, properties)
    val finished = CGImageDestinationFinalize(destination)
    CFRelease(number)
    CFRelease(properties)
    CFRelease(destination)
    CFRelease(cfType)
    CFRelease(cfOut)
    if (!finished) fail("cannot finish the $type")
    out
}

/**
 * The screenshot [bytes] stored turned 90° clockwise and tagged EXIF orientation 8 ("turn 90°
 * counter-clockwise to view"), as JPEG: the decoder must turn it back upright.
 */
@OptIn(ExperimentalForeignApi::class)
fun rotatedJpeg(bytes: ByteArray): NSData {
    val upright = decodeForTest(bytes)
    val w = upright.width
    val h = upright.height
    val stored = drawImage(h, w) { context ->
        CGContextTranslateCTM(context, 0.0, w.toDouble())
        CGContextRotateCTM(context, -PI / 2)
        CGContextDrawImage(context, CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble()), upright.image)
    }
    upright.release()
    try {
        return encode(stored, "public.jpeg", orientation = 8)
    } finally {
        CGImageRelease(stored)
    }
}

/** The screenshot [bytes] stacked [copies] times, top to bottom, as a lossless PNG. */
@OptIn(ExperimentalForeignApi::class)
fun stackedPng(bytes: ByteArray, copies: Int): NSData {
    val single = decodeForTest(bytes)
    val w = single.width
    val h = single.height
    val stacked = drawImage(w, h * copies) { context ->
        repeat(copies) { k -> CGContextDrawImage(context, CGRectMake(0.0, (k * h).toDouble(), w.toDouble(), h.toDouble()), single.image) }
    }
    single.release()
    try {
        return encode(stacked, "public.png")
    } finally {
        CGImageRelease(stacked)
    }
}

/** The screenshot [bytes] scaled [factor] times on each side, as a lossless PNG. */
@OptIn(ExperimentalForeignApi::class)
fun scaledPng(bytes: ByteArray, factor: Int): NSData {
    val single = decodeForTest(bytes)
    val w = single.width * factor
    val h = single.height * factor
    val scaled = drawImage(w, h) { context ->
        CGContextSetInterpolationQuality(context, kCGInterpolationHigh)
        CGContextDrawImage(context, CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble()), single.image)
    }
    single.release()
    try {
        return encode(scaled, "public.png")
    } finally {
        CGImageRelease(scaled)
    }
}
