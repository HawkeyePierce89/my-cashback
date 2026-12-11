package ws.karmanov.mycashback.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ws.karmanov.mycashback.core.ocr.EngineLine
import ws.karmanov.mycashback.core.ocr.OcrPageBuilder
import ws.karmanov.mycashback.core.ocr.PixelRect
import ws.karmanov.mycashback.core.ocr.VerticalTiling
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/** The bundled ONNX models, loaded on demand. */
interface OcrModelSource {
    /** The text detection model (PP-OCRv6 small). */
    fun detector(): ByteBuffer

    /** The text recognition model (Cyrillic PP-OCRv5 mobile), with its character list in its metadata. */
    fun recognizer(): ByteBuffer
}

/**
 * The models from the APK assets (`assets/ocr/`, listed in `androidApp/ocr-models.lock`). They are
 * stored uncompressed, so each is memory-mapped from the APK, not copied.
 */
class AssetOcrModels(private val assets: AssetManager) : OcrModelSource {
    override fun detector(): ByteBuffer = map("ocr/PP-OCRv6_det_small.onnx")

    override fun recognizer(): ByteBuffer = map("ocr/cyrillic_PP-OCRv5_rec_mobile.onnx")

    private fun map(path: String): ByteBuffer = assets.openFd(path).use { descriptor ->
        descriptor.createInputStream().use { stream ->
            stream.channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.declaredLength)
        }
    }
}

/**
 * On-device text recognition with the PaddleOCR models through ONNX Runtime, mirroring the
 * reference pipeline (rapidocr 3.10.1) that wrote the committed `paddle` fixtures:
 * 1. decode the screenshot upright ([ImageDecoding]);
 * 2. split it into [VerticalTiling] tiles and detect text boxes in each ([PaddleDetector]), keeping
 *    every box in the tile that owns it;
 * 3. put the boxes in reading order, top to bottom, then left to right;
 * 4. recognise the line crops in batches ([PaddleRecognizer]) and drop empty lines and lines under
 *    [TEXT_SCORE];
 * 5. build the page with [OcrPageBuilder], measuring brightness on the decoded pixels.
 *
 * The sessions are created on the first [recognise] and reused; [release] frees them. Recognitions
 * run one at a time.
 */
class PaddleOcrEngine(private val models: OcrModelSource) {
    private val environment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    /** Serialises recognitions, so at most one image and one set of tensors is in memory. */
    private val mutex = Mutex()

    /** Guards [sessions], [active] and [releaseRequested]. */
    private val stateLock = Any()
    private var sessions: Sessions? = null
    private var active = 0
    private var releaseRequested = false

    private val created = AtomicInteger()
    private val runs = AtomicInteger()

    /** How many times the sessions were created (for tests). */
    internal val sessionsCreated: Int get() = created.get()

    /** How many model runs started, detection and recognition (for tests). */
    internal val modelRuns: Int get() = runs.get()

    /** Whether the model sessions are loaded (read-only, for tests and diagnostics). */
    val isLoaded: Boolean get() = synchronized(stateLock) { sessions != null }

    /**
     * How many recognitions are running now, from decoding to the last model run: 0 or 1, as they
     * run one at a time. A recognition waiting for its turn is not counted. Read-only, for tests.
     */
    val activeRecognitions: Int get() = synchronized(stateLock) { active }

    /**
     * Recognises the screenshot that [open] streams (opened several times, see [ImageDecoding.decode]).
     *
     * Undecodable data gives [ScreenshotFailure.IMAGE_UNREADABLE]; a failure of the models (a model
     * that does not load, an ONNX Runtime error) gives [ScreenshotFailure.RECOGNITION_FAILED].
     * Cancellation stops the run between tiles and batches and terminates a model run in progress.
     */
    suspend fun recognise(open: () -> InputStream): RecognitionResult = withContext(Dispatchers.Default) {
        mutex.withLock {
            synchronized(stateLock) { active++ }
            try {
                recogniseImage(open)
            } finally {
                synchronized(stateLock) {
                    active--
                    // A release requested during the run frees the sessions now that nothing uses them.
                    if (active == 0 && releaseRequested) {
                        releaseRequested = false
                        closeSessions()
                    }
                }
            }
        }
    }

    /** Decodes and recognises one screenshot. Called under [mutex], counted in [active]. */
    private suspend fun recogniseImage(open: () -> InputStream): RecognitionResult {
        val image = try {
            ImageDecoding.decode(open)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The screenshot could not be read", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "The screenshot is too large to read", e)
            null
        } ?: return RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        return try {
            val page = OcrPageBuilder.build(
                imageWidth = image.originalWidth,
                imageHeight = image.originalHeight,
                lines = recogniseLines(loadedSessions(), image),
                pixels = BitmapPixels(image.bitmap),
            )
            RecognitionResult.Page(page)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A model run terminated by cancellation fails with an OrtException: report the
            // cancellation, not a failure.
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Text recognition failed", e)
            RecognitionResult.Failed(ScreenshotFailure.RECOGNITION_FAILED)
        } catch (e: OutOfMemoryError) {
            // An unusual image (a very long text line, say) can need more than the heap holds: the
            // buffers of the failed run are already unreachable, so report a failure, not a crash.
            Log.w(TAG, "Text recognition ran out of memory", e)
            RecognitionResult.Failed(ScreenshotFailure.RECOGNITION_FAILED)
        } finally {
            image.bitmap.recycle()
        }
    }

    /**
     * Frees the model sessions (under memory pressure). While a recognition runs, they are freed
     * when it ends, never under it. The next [recognise] creates them again. Safe from any thread.
     */
    fun release() {
        synchronized(stateLock) {
            if (active > 0) releaseRequested = true else closeSessions()
        }
    }

    /** Called with [stateLock] held. */
    private fun closeSessions() {
        sessions?.close()
        sessions = null
    }

    /** The sessions, created on first use. Called under [mutex], so never twice at once. */
    private fun loadedSessions(): Sessions {
        synchronized(stateLock) { sessions }?.let { return it }
        val loaded = Sessions.create(environment, models)
        created.incrementAndGet()
        synchronized(stateLock) { sessions = loaded }
        return loaded
    }

    /** The lines of [image] in pixels of the original oriented image, in reading order. */
    private suspend fun recogniseLines(sessions: Sessions, image: DecodedImage): List<EngineLine> {
        val pixels = BitmapPixels(image.bitmap)
        val context = currentCoroutineContext()
        val detected = mutableListOf<PixelRect>()
        for (tile in VerticalTiling.plan(pixels.width, pixels.height)) {
            context.ensureActive()
            val found = terminable { run -> sessions.detector.detect(pixels, tile, run) }
            detected += found.filter { VerticalTiling.owns(tile, it) }
        }
        val ordered = PaddleDetector.sortedForReading(detected)
        val crops = ordered.map { rect ->
            val left = rect.left.roundToInt().coerceIn(0, pixels.width - 1)
            val top = rect.top.roundToInt().coerceIn(0, pixels.height - 1)
            val right = rect.right.roundToInt().coerceIn(left + 1, pixels.width)
            val bottom = rect.bottom.roundToInt().coerceIn(top + 1, pixels.height)
            PaddleRecognizer.crop(pixels, left, top, right - left, bottom - top)
        }
        val texts = terminable { run ->
            sessions.recognizer.recognise(crops, beforeBatch = { context.ensureActive() }, run = run)
        }
        val scaleX = image.originalWidth.toDouble() / pixels.width
        val scaleY = image.originalHeight.toDouble() / pixels.height
        return ordered.zip(texts)
            .filter { (_, text) -> text.text.isNotBlank() && text.confidence >= TEXT_SCORE }
            .map { (rect, text) ->
                EngineLine(
                    text = text.text,
                    rect = PixelRect(
                        left = rect.left * scaleX,
                        top = rect.top * scaleY,
                        right = rect.right * scaleX,
                        bottom = rect.bottom * scaleY,
                    ),
                    confidence = text.confidence,
                )
            }
    }

    /**
     * Runs [block] with a model runner whose runs are terminated (`RunOptions.setTerminate`) when the
     * calling coroutine is cancelled, so a long model run does not outlive the import.
     */
    private suspend fun <T> terminable(
        block: ((OrtSession, Map<String, OnnxTensor>) -> OrtSession.Result) -> T,
    ): T = OrtSession.RunOptions().use { options ->
        coroutineScope {
            val terminator = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    options.setTerminate(true)
                }
            }
            try {
                block { session, inputs ->
                    runs.incrementAndGet()
                    session.run(inputs, options)
                }
            } finally {
                terminator.cancel()
            }
        }
    }

    /** The two model sessions and the decoder of the recogniser's character list. */
    private class Sessions(
        private val detectorSession: OrtSession,
        private val recognizerSession: OrtSession,
        val detector: PaddleDetector,
        val recognizer: PaddleRecognizer,
    ) : AutoCloseable {
        override fun close() {
            detectorSession.close()
            recognizerSession.close()
        }

        companion object {
            fun create(environment: OrtEnvironment, models: OcrModelSource): Sessions {
                val options = OrtSession.SessionOptions().apply {
                    // The input sizes change with every image; an arena would keep the largest.
                    setCPUArenaAllocator(false)
                }
                return options.use {
                    val detectorSession = environment.createSession(models.detector(), options)
                    try {
                        val recognizerSession = environment.createSession(models.recognizer(), options)
                        try {
                            val metadata = recognizerSession.metadata.customMetadata[CHARACTER_KEY]
                                ?: error("the recognition model has no '$CHARACTER_KEY' metadata")
                            val decoder = CtcDecoder(CtcDecoder.parseCharacters(metadata))
                            Sessions(
                                detectorSession = detectorSession,
                                recognizerSession = recognizerSession,
                                detector = PaddleDetector(environment, detectorSession),
                                recognizer = PaddleRecognizer(environment, recognizerSession, decoder),
                            )
                        } catch (e: Exception) {
                            recognizerSession.close()
                            throw e
                        }
                    } catch (e: Exception) {
                        detectorSession.close()
                        throw e
                    }
                }
            }
        }
    }

    companion object {
        /** Lines whose recognition confidence is under this are dropped (rapidocr `text_score`). */
        const val TEXT_SCORE = 0.5

        private const val CHARACTER_KEY = "character"
        private const val TAG = "PaddleOcrEngine"
    }
}
