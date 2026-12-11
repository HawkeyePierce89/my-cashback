package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGImageCreateWithImageInRect
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGImageRetain
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Vision.VNImageRequestHandler
import platform.Vision.VNRecognizeTextRequest
import platform.Vision.VNRecognizeTextRequestRevision3
import platform.Vision.VNRecognizedText
import platform.Vision.VNRecognizedTextObservation
import platform.Vision.VNRequestTextRecognitionLevelAccurate
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import ws.karmanov.mycashback.core.ocr.EngineLine
import ws.karmanov.mycashback.core.ocr.OcrPageBuilder
import ws.karmanov.mycashback.core.ocr.PixelRect
import ws.karmanov.mycashback.core.ocr.Tile
import ws.karmanov.mycashback.core.ocr.VerticalTiling
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Recognises the text of a screenshot on the device with Apple Vision (`docs/ocr.md`):
 * `VNRecognizeTextRequest` revision 3, `.accurate`, `["ru-RU", "en-US"]`, language correction off.
 *
 * The screenshot is decoded by [ImageDecoding] and split by [VerticalTiling]; each tile is a cropped
 * `CGImage` that Vision reads on its own, and the lines a tile owns are mapped back to the original's
 * pixels. [OcrPageBuilder] then builds the page, with brightness measured on [CgImagePixels].
 *
 * @param usesLanguageCorrection Vision's language correction; off in the app, on only for the
 *   measurement that compares both.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class VisionRecognizer(private val usesLanguageCorrection: Boolean = false) {

    /**
     * Recognises [data]. Unreadable bytes give [ScreenshotFailure.IMAGE_UNREADABLE], a Vision error
     * gives [ScreenshotFailure.RECOGNITION_FAILED]. Cancelling the caller cancels the running request.
     */
    suspend fun recognise(data: NSData): RecognitionResult = withContext(Dispatchers.Default) {
        // The decoded image is created and released inside this one block. A withContext result handed
        // back to a cancelled caller is dropped, so a CGImage returned from here (Kotlin never frees it)
        // would leak; a dropped RecognitionResult holds nothing native. page() checks for cancellation
        // before each tile, inside the finally.
        val decoded = ImageDecoding.decode(data)
            ?: return@withContext RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        try {
            RecognitionResult.Page(page(decoded))
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnreadableImage) {
            RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        } catch (e: Throwable) {
            RecognitionResult.Failed(ScreenshotFailure.RECOGNITION_FAILED)
        } finally {
            decoded.release()
        }
    }

    private suspend fun page(decoded: DecodedImage): OcrPage {
        val width = decoded.width
        val height = decoded.height
        val scaleX = decoded.originalWidth.toDouble() / width
        val scaleY = decoded.originalHeight.toDouble() / height
        val lines = mutableListOf<EngineLine>()
        for (tile in VerticalTiling.plan(width, height)) {
            currentCoroutineContext().ensureActive()
            for (observation in perform(crop(decoded.image, tile, width, height))) {
                val r = observation.box
                // Vision's box is normalised to the tile, with a bottom-left origin.
                val rect = PixelRect(
                    left = r.minX * width,
                    top = tile.top + (1 - r.maxY) * tile.height,
                    right = r.maxX * width,
                    bottom = tile.top + (1 - r.minY) * tile.height,
                )
                if (!VerticalTiling.owns(tile, rect)) continue
                lines += EngineLine(
                    text = observation.text,
                    rect = PixelRect(rect.left * scaleX, rect.top * scaleY, rect.right * scaleX, rect.bottom * scaleY),
                    confidence = observation.confidence,
                )
            }
        }
        val pixels = CgImagePixels.draw(decoded.image) ?: throw UnreadableImage()
        return OcrPageBuilder.build(decoded.originalWidth, decoded.originalHeight, lines, pixels)
    }

    /** A new reference to the part of [image] that [tile] covers; the caller releases it. */
    private fun crop(image: CGImageRef, tile: Tile, width: Int, height: Int): CGImageRef {
        if (tile.top == 0 && tile.bottom == height) return CGImageRetain(image)!!
        // CGImageCreateWithImageInRect takes the rect in image pixels, first row on top.
        return CGImageCreateWithImageInRect(image, CGRectMake(0.0, tile.top.toDouble(), width.toDouble(), tile.height.toDouble()))
            ?: throw UnreadableImage()
    }

    /**
     * Runs the text request on [image] on a background queue and releases [image] when Vision is done
     * with it. Cancellation cancels the request; Vision then stops early and its result is dropped.
     */
    private suspend fun perform(image: CGImageRef): List<Observation> = suspendCancellableCoroutine { continuation ->
        val request = VNRecognizeTextRequest().apply {
            revision = VNRecognizeTextRequestRevision3
            recognitionLevel = VNRequestTextRecognitionLevelAccurate
            recognitionLanguages = LANGUAGES
            usesLanguageCorrection = this@VisionRecognizer.usesLanguageCorrection
        }
        continuation.invokeOnCancellation { request.cancel() }
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            val outcome = try {
                runCatching { performBlocking(request, image) }
            } finally {
                CGImageRelease(image)
            }
            if (!continuation.isActive) return@dispatch_async
            outcome.fold(continuation::resume, continuation::resumeWithException)
        }
    }

    private fun performBlocking(request: VNRecognizeTextRequest, image: CGImageRef): List<Observation> = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val handler = VNImageRequestHandler(cGImage = image, options = emptyMap<Any?, Any?>())
        if (!handler.performRequests(listOf(request), error.ptr)) {
            throw VisionFailure(error.value?.localizedDescription ?: "Vision failed")
        }
        request.results.orEmpty().mapNotNull { result ->
            val observation = result as? VNRecognizedTextObservation ?: return@mapNotNull null
            val candidate = observation.topCandidates(1u).firstOrNull() as? VNRecognizedText ?: return@mapNotNull null
            Observation(
                text = candidate.string,
                box = observation.boundingBox.useContents {
                    NormalisedRect(origin.x, origin.y, origin.x + size.width, origin.y + size.height)
                },
                confidence = candidate.confidence.toDouble(),
            )
        }
    }

    /** One Vision line, copied out of the Objective-C objects. */
    private class Observation(val text: String, val box: NormalisedRect, val confidence: Double)

    /** A rect normalised to `0..1`, bottom-left origin, as Vision reports it. */
    private class NormalisedRect(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double)

    private class VisionFailure(message: String) : Exception(message)

    private class UnreadableImage : Exception()

    private companion object {
        val LANGUAGES = listOf("ru-RU", "en-US")
    }
}
