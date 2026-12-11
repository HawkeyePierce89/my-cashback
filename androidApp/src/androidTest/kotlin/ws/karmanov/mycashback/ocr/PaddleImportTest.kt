package ws.karmanov.mycashback.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The real screenshots through the real engine on the device, against the same expected entries
 * as `RealImportTest` (`core/fixtures/real/<shot>.import.json`).
 */
@RunWith(AndroidJUnit4::class)
class PaddleImportTest {

    @Test
    fun realScreenshotsGiveTheExpectedEntries() = runBlocking {
        val engine = bundledEngine()
        val failures = mutableListOf<String>()
        for (shot in REAL_SHOTS) {
            val page = timed("recognise $shot${if (shot == REAL_SHOTS.first()) " (with session creation)" else ""}") {
                engine.page(realScreenshot(shot))
            }
            Log.i(OCR_TAG, "$shot raw lines:\n${describe(page)}")
            val reference = fixtureLines(shot, "paddle")
            val image = testJson("real/$shot.paddle.json")["image"]!!.jsonObject
            assertEquals(image.int("width") to image.int("height"), page.imageWidth to page.imageHeight)
            Log.i(OCR_TAG, "$shot: ${page.lines.size} lines on Android, ${reference.size} in the reference")
            try {
                assertMatchesExpected(shot, CashbackImport.entries(listOf(page)), page)
            } catch (e: AssertionError) {
                failures += e.message.orEmpty()
            }
        }
        // A second pass reuses the sessions: the steady-state time per screenshot.
        for (shot in REAL_SHOTS) timed("recognise $shot (warm)") { engine.page(realScreenshot(shot)) }
        engine.release()
        if (failures.isNotEmpty()) fail(failures.joinToString("\n\n"))
    }

    @Test
    fun anExifRotatedCopyGivesTheSameEntries() = runBlocking {
        val shot = "rows-selectable"
        // Store the pixels turned 90° clockwise and tag the file "rotate 270° to view": the decoder
        // must turn it back upright.
        val upright = BitmapFactory.decodeByteArray(realScreenshot(shot), 0, realScreenshot(shot).size)
        val stored = Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, Matrix().apply { postRotate(90f) }, false)
        val file = orientedJpeg(stored, ExifInterface.ORIENTATION_ROTATE_270, "$shot-rotated.jpg")
        assertEquals(upright.height, stored.width)
        upright.recycle()
        stored.recycle()

        val engine = bundledEngine()
        val page = timed("recognise $shot, EXIF-rotated") { engine.page(file) }
        engine.release()
        assertEquals(797 to 1280, page.imageWidth to page.imageHeight, "the oriented original size")
        assertMatchesExpected(shot, CashbackImport.entries(listOf(page)), page, where = "$shot rotated")
    }

    @Test
    fun aStackedScreenshotGivesEachLineOncePerCopy() = runBlocking {
        val shot = "rows-selectable"
        val copies = 5
        val engine = bundledEngine()
        val single = engine.page(realScreenshot(shot))
        val file = stackedScreenshot(shot, copies)
        // 797 × 6400: four tiles, decoded at full size.
        val stacked = timed("recognise $shot × $copies (797 × 6400)") { engine.page(file) }
        engine.release()
        assertEquals(797 to 1280 * copies, stacked.imageWidth to stacked.imageHeight)
        Log.i(OCR_TAG, "$shot × $copies raw lines:\n${describe(stacked)}")

        // Every line of the single run, moved into copy k, against the stacked lines (normalised to
        // the single screenshot's height).
        val stackedBoxes = stacked.lines.map { line ->
            line to Box(line.box.left, line.box.top * copies, line.box.right, line.box.bottom * copies)
        }
        val problems = mutableListOf<String>()
        var minIou = 1.0
        var caseChanges = 0
        for (line in single.lines) {
            for (k in 0 until copies) {
                val expected = Box(line.box.left, line.box.top + k, line.box.right, line.box.bottom + k)
                val matches = stackedBoxes.filter { (_, box) -> iou(box, expected) >= MIN_IOU }
                when {
                    matches.isEmpty() -> problems += "\"${line.text}\" copy $k: no box with IoU ≥ $MIN_IOU"
                    matches.size > 1 -> problems += "\"${line.text}\" copy $k: ${matches.size} boxes"
                    else -> {
                        minIou = minOf(minIou, iou(matches.single().second, expected))
                        // Each tile gives the detector other context, so a box can move by a pixel
                        // and the recogniser may change the case of a letter, which the parser
                        // ignores. Anything else is a difference.
                        val text = matches.single().first.text
                        if (!text.equals(line.text, ignoreCase = true)) problems += "\"${line.text}\" copy $k: read as \"$text\""
                        if (text != line.text) caseChanges++
                    }
                }
            }
        }
        Log.i(OCR_TAG, "$shot × $copies: ${stacked.lines.size} lines for ${single.lines.size} × $copies, minimum IoU %.3f, $caseChanges case changes".format(minIou))
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        assertEquals(single.lines.size * copies, stacked.lines.size, "no extra lines")
        // The copies repeat the same categories, so the import is the single screenshot's.
        assertMatchesExpected(shot, CashbackImport.entries(listOf(stacked)), stacked, where = "$shot × $copies")
    }

    @Test
    fun aScreenshotOverThePixelLimitIsSampledAndMappedBack() = runBlocking {
        val shot = "rows-selectable"
        val engine = bundledEngine()
        val single = engine.page(realScreenshot(shot))
        // 2391 × 3840 = 9.2 MP, over ImageDecoding.MAX_PIXELS: decoded at half size (1196 × 1920).
        val file = scaledScreenshot(shot, 3)
        val large = timed("recognise $shot × 3 in size (2391 × 3840)") { engine.page(file) }
        engine.release()
        assertEquals(797 * 3 to 1280 * 3, large.imageWidth to large.imageHeight, "the original size")
        Log.i(OCR_TAG, "$shot × 3 in size raw lines:\n${describe(large)}")

        // The boxes, normalised to the page, are where the single run has them.
        val problems = single.lines.mapNotNull { line ->
            val matches = large.lines.count { iou(it.box, line.box) >= MIN_IOU }
            if (matches == 1) null else "\"${line.text}\": $matches boxes with IoU ≥ $MIN_IOU"
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        assertMatchesExpected(shot, CashbackImport.entries(listOf(large)), large, where = "$shot × 3 in size")
    }

    @Test
    fun randomBytesAreUnreadable() = runBlocking {
        val engine = bundledEngine()
        val bytes = Random(42).nextBytes(4096)
        assertEquals(RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE), engine.recognise { ByteArrayInputStream(bytes) })
        assertEquals(RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE), engine.recognise { ByteArrayInputStream(ByteArray(0)) })
        // A stream that cannot be opened is unreadable too.
        assertEquals(RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE), engine.recognise { throw FileNotFoundException("gone") })
        assertEquals(0, engine.sessionsCreated, "nothing to recognise, so no model was loaded")
    }

    @Test
    fun aCorruptModelFailsTheRecognition() = runBlocking {
        val bundled = AssetOcrModels(InstrumentationRegistry.getInstrumentation().targetContext.assets)
        val garbage = Random(7).nextBytes(64 * 1024)
        val corrupt = object : OcrModelSource {
            override fun detector(): ByteBuffer = ByteBuffer.allocateDirect(garbage.size).put(garbage).also { it.flip() }

            override fun recognizer(): ByteBuffer = bundled.recognizer()
        }
        val engine = PaddleOcrEngine(corrupt)
        assertEquals(RecognitionResult.Failed(ScreenshotFailure.RECOGNITION_FAILED), engine.recogniseBytes(realScreenshot("rows-dark")))
        assertEquals(0, engine.sessionsCreated)
        assertTrue(!engine.isLoaded)
    }

    @Test
    fun aCorruptOrUnlabelledRecognizerFailsTheRecognition() = runBlocking {
        val bundled = AssetOcrModels(InstrumentationRegistry.getInstrumentation().targetContext.assets)
        val garbage = Random(11).nextBytes(64 * 1024)
        val recognizers = mapOf<String, () -> ByteBuffer>(
            "a corrupt recognizer" to { ByteBuffer.allocateDirect(garbage.size).put(garbage).also { it.flip() } },
            // A valid model without the character list in its metadata.
            "a recognizer without characters" to { bundled.detector() },
        )
        for ((label, recognizer) in recognizers) {
            val engine = PaddleOcrEngine(
                object : OcrModelSource {
                    override fun detector(): ByteBuffer = bundled.detector()

                    override fun recognizer(): ByteBuffer = recognizer()
                },
            )
            assertEquals(RecognitionResult.Failed(ScreenshotFailure.RECOGNITION_FAILED), engine.recogniseBytes(realScreenshot("rows-dark")), label)
            assertEquals(0, engine.sessionsCreated, label)
            assertTrue(!engine.isLoaded, label)
        }
    }

    private suspend fun PaddleOcrEngine.recogniseBytes(bytes: ByteArray) = recognise { ByteArrayInputStream(bytes) }

    private companion object {
        const val MIN_IOU = 0.7
    }
}
