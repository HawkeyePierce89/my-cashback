package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSItemProvider
import platform.Foundation.NSString
import platform.Foundation.create
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.Screenshot
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import ws.karmanov.mycashback.ui.importing.ScreenshotInbox
import ws.karmanov.mycashback.ui.testing.REAL_SHOTS
import ws.karmanov.mycashback.ui.testing.assertMatchesRealImport
import ws.karmanov.mycashback.ui.testing.realImportExpected
import ws.karmanov.mycashback.ui.testing.realPages
import ws.karmanov.mycashback.ui.testing.realScreenshot
import ws.karmanov.mycashback.ui.testing.toExpected
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.TimeSource

/**
 * The real screenshots through the real Vision pipeline on the simulator, against the same expected
 * entries as `RealImportTest` (`core/fixtures/real/<shot>.import.json`).
 */
@OptIn(BetaInteropApi::class)
class VisionImportTest {

    private val recognizer = VisionRecognizer()

    @Test
    fun realScreenshotsGiveTheExpectedEntries() = runBlocking {
        val failures = mutableListOf<String>()
        for (shot in REAL_SHOTS) {
            val page = timed("recognise $shot") { recognizer.recognise(realScreenshot(shot).toNSData()).page() }
            println("vision: $shot, ${page.lines.size} lines on the device, ${realPages(shot, "vision").single().lines.size} in the fixture:\n${describe(page)}")
            val fixture = realPages(shot, "vision").single()
            assertEquals(fixture.imageWidth to fixture.imageHeight, page.imageWidth to page.imageHeight, "$shot: the original size")
            try {
                assertMatchesRealImport(shot, CashbackImport.entries(listOf(page)))
            } catch (e: AssertionError) {
                failures += e.message.orEmpty()
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n\n"))
    }

    @Test
    fun anOrientationTaggedCopyGivesTheSameEntries() = runBlocking {
        val shot = "rows-selectable"
        val data = rotatedJpeg(realScreenshot(shot))
        val page = timed("recognise $shot, stored turned and tagged orientation 8") { recognizer.recognise(data).page() }
        assertEquals(797 to 1280, page.imageWidth to page.imageHeight, "the upright original size")
        assertMatchesRealImport(shot, CashbackImport.entries(listOf(page)), "$shot rotated")
    }

    @Test
    fun aStackedScreenshotGivesEachLineOncePerCopy() = runBlocking {
        val shot = "rows-selectable"
        val copies = 5
        val single = recognizer.recognise(realScreenshot(shot).toNSData()).page()
        // 797 × 6400: four tiles.
        val stacked = timed("recognise $shot × $copies (797 × 6400)") { recognizer.recognise(stackedPng(realScreenshot(shot), copies)).page() }
        assertEquals(797 to 1280 * copies, stacked.imageWidth to stacked.imageHeight)
        println("vision: $shot × $copies, ${stacked.lines.size} lines for ${single.lines.size} × $copies:\n${describe(stacked)}")

        // Every line of the single run, moved into copy k, against the stacked lines (normalised to
        // the single screenshot's height).
        val stackedBoxes = stacked.lines.map { line ->
            line to Box(line.box.left, line.box.top * copies, line.box.right, line.box.bottom * copies)
        }
        val problems = mutableListOf<String>()
        val readings = mutableListOf<String>()
        var minIou = 1.0
        for (line in single.lines) {
            for (k in 0 until copies) {
                val expected = Box(line.box.left, line.box.top + k, line.box.right, line.box.bottom + k)
                val matches = stackedBoxes.filter { (_, box) -> iou(box, expected) >= MIN_IOU }
                when {
                    matches.isEmpty() -> problems += "\"${line.text}\" copy $k: no box with IoU ≥ $MIN_IOU"
                    matches.size > 1 -> problems += "\"${line.text}\" copy $k: ${matches.size} boxes"
                    else -> {
                        minIou = minOf(minIou, iou(matches.single().second, expected))
                        // Each tile gives Vision other context, so a decoration ("premium", the
                        // logo) may be read with other letters. The category lines, the ones with a
                        // percent, must read the same apart from case, as the parser ignores case.
                        val text = matches.single().first.text
                        if ('%' in line.text && !text.equals(line.text, ignoreCase = true)) problems += "\"${line.text}\" copy $k: read as \"$text\""
                        if (text != line.text) readings += "\"${line.text}\" copy $k as \"$text\""
                    }
                }
            }
        }
        println("vision: $shot × $copies, minimum IoU ${round4(minIou)}, ${readings.size} lines read differently:\n  " + readings.joinToString("\n  "))
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        assertEquals(single.lines.size * copies, stacked.lines.size, "no extra lines")
        // The copies repeat the same categories, so the import is the single screenshot's.
        assertMatchesRealImport(shot, CashbackImport.entries(listOf(stacked)), "$shot × $copies")
    }

    @Test
    fun garbageBytesAreUnreadable() = runBlocking {
        val unreadable = RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        assertEquals(unreadable, recognizer.recognise(Random(42).nextBytes(4096).toNSData()))
        assertEquals(unreadable, recognizer.recognise(ByteArray(0).toNSData()))
        // A JPEG start marker followed by noise.
        assertEquals(unreadable, recognizer.recognise((byteArrayOf(-1, -40, -1) + Random(7).nextBytes(4096)).toNSData()))
    }

    @Test
    fun aScreenshotOverThePixelLimitIsRecognisedAtTheOriginalScale() = runBlocking {
        val shot = "rows-selectable"
        val factor = 3
        val single = recognizer.recognise(realScreenshot(shot).toNSData()).page()
        // 2391 × 3840 = 9.18 MP: decoded smaller than the original, so the boxes are scaled back.
        val large = timed("recognise $shot × $factor scale (2391 × 3840)") { recognizer.recognise(scaledPng(realScreenshot(shot), factor)).page() }
        assertEquals(797 * factor to 1280 * factor, large.imageWidth to large.imageHeight, "the original size")
        println("vision: $shot scaled × $factor, ${large.lines.size} lines for ${single.lines.size}:\n${describe(large)}")

        // Boxes are normalised to the image, so each line of the single run lies in the same place.
        val problems = single.lines.mapNotNull { line ->
            val best = large.lines.maxOfOrNull { iou(it.box, line.box) } ?: 0.0
            if (best < MIN_IOU) "\"${line.text}\": best IoU ${round4(best)}" else null
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        assertMatchesRealImport(shot, CashbackImport.entries(listOf(large)), "$shot scaled × $factor")
    }

    @Test
    fun cancellingStopsTheRecognition() = runBlocking {
        val data = stackedPng(realScreenshot("rows-selectable"), 5)
        val fullMark = TimeSource.Monotonic.markNow()
        recognizer.recognise(data).page()
        val full = fullMark.elapsedNow()

        val mark = TimeSource.Monotonic.markNow()
        val run = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { recognizer.recognise(data) }
        delay(300)
        run.cancelAndJoin()
        val elapsed = mark.elapsedNow()
        println("vision: a full run took ${full.inWholeMilliseconds} ms; cancelled after 300 ms, stopped after ${elapsed.inWholeMilliseconds} ms")
        assertTrue(run.isCancelled)
        // A cancelled run stops at the next tile (or Vision drops the running request): well before
        // a full run of the four tiles would end.
        assertTrue(elapsed < full / 2, "cancelling took $elapsed, a full run $full")
    }

    @Test
    fun theSourceRecognisesAnItemProviderInMemory() = runBlocking {
        val source = IosScreenshotSource(PhotoPicker(), recognizer, ScreenshotInbox())
        val shot = "rows-dark"
        val provider = NSItemProvider(item = realScreenshot(shot).toNSData(), typeIdentifier = "public.jpeg")
        val page = source.recognise(ItemProviderScreenshot(provider)).page()
        assertMatchesRealImport(shot, CashbackImport.entries(listOf(page)), "$shot through the source")

        val unreadable = RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        val text = NSItemProvider(item = NSString.create(string = "not an image"), typeIdentifier = "public.plain-text")
        assertEquals(unreadable, source.recognise(ItemProviderScreenshot(text)), "a provider without an image")
        assertEquals(unreadable, source.recognise(object : Screenshot {}), "a screenshot from another source")
    }

    /**
     * Language correction off (the app) and on (the fixture tool), measured on every real
     * screenshot. Only the app's setting must reach the expected entries; the other is reported.
     */
    @Test
    fun languageCorrectionOffAndOn() = runBlocking {
        val report = StringBuilder()
        for ((label, corrected) in listOf("off" to false, "on" to true)) {
            val vision = VisionRecognizer(usesLanguageCorrection = corrected)
            for (shot in REAL_SHOTS) {
                val mark = TimeSource.Monotonic.markNow()
                val page = vision.recognise(realScreenshot(shot).toNSData()).page()
                val ms = mark.elapsedNow().inWholeMilliseconds
                val actual = CashbackImport.entries(listOf(page)).map { it.toExpected() }
                val expected = realImportExpected(shot)
                val missing = expected.filter { it !in actual }
                val extra = actual.filter { it !in expected }
                val verdict = if (actual == expected) "all ${expected.size} expected entries" else "missing $missing, extra $extra"
                report.append("correction $label, $shot: ${page.lines.size} lines, $ms ms, $verdict\n")
                if (!corrected) assertEquals(expected, actual, "$shot with correction off")
            }
        }
        println("vision: language correction\n$report")
    }

    private companion object {
        const val MIN_IOU = 0.7
    }
}
