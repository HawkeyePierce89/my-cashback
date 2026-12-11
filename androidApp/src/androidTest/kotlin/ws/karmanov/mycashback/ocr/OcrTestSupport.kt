package ws.karmanov.mycashback.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ws.karmanov.mycashback.core.importing.ImportedEntry
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrLine
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertIs
import kotlin.test.fail

// The real screenshots of core/fixtures/real, synced into the test APK's assets under real/
// (:androidApp:syncOcrTestFixtures), and the helpers the OCR device tests share.

internal const val OCR_TAG = "OcrDeviceTest"

/** The real screenshots, as in `core/fixtures/real`. */
internal val REAL_SHOTS = listOf("rows-dark", "rows-selectable", "tiles-2col")

private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

/** A file of the test APK's assets (the synced fixtures). */
internal fun testAsset(path: String): ByteArray = instrumentation.context.assets.open(path).use { it.readBytes() }

/** A JSON fixture of the test APK's assets. */
internal fun testJson(path: String): JsonObject = Json.parseToJsonElement(testAsset(path).decodeToString()).jsonObject

/** The bytes of the real screenshot [shot]. */
internal fun realScreenshot(shot: String): ByteArray = testAsset("real/$shot.jpg")

/** An engine on the models bundled in the app under test. */
internal fun bundledEngine(): PaddleOcrEngine = PaddleOcrEngine(AssetOcrModels(instrumentation.targetContext.assets))

/** A file in the test's cache directory, deleted first. */
internal fun cacheFile(name: String): File = File(instrumentation.targetContext.cacheDir, name).also { it.delete() }

/** Recognises [bytes] and returns the page, failing on a failure. */
internal suspend fun PaddleOcrEngine.page(bytes: ByteArray): OcrPage =
    assertIs<RecognitionResult.Page>(recognise { ByteArrayInputStream(bytes) }).page

/** Recognises [file] and returns the page, failing on a failure. */
internal suspend fun PaddleOcrEngine.page(file: File): OcrPage =
    assertIs<RecognitionResult.Page>(recognise { FileInputStream(file) }).page

/** The raw lines of [page], one per line, for logs and failure messages. */
internal fun describe(page: OcrPage): String = page.lines.joinToString("\n") { line ->
    // The text goes outside the format string: it holds "%".
    "  \"" + line.text + "\" " + "box=(%.4f, %.4f, %.4f, %.4f) confidence=%.4f brightness=%s".format(
        line.box.left, line.box.top, line.box.right, line.box.bottom, line.confidence,
        line.brightness?.let { "%.4f".format(it) },
    )
}

/**
 * [jpeg] with an EXIF segment holding only the orientation tag, inserted right after the start of
 * image. Written by hand: the platform `ExifInterface.saveAttributes` of API 26 rejects some
 * `Bitmap.compress` output.
 */
internal fun withExifOrientation(jpeg: ByteArray, orientation: Int): ByteArray {
    require(jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) { "not a JPEG" }
    val payload = byteArrayOf(
        'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
        // TIFF header, big-endian, first IFD at offset 8.
        0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
        // One entry: Orientation (0x0112), SHORT, count 1, the value, padding.
        0x00, 0x01,
        0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, orientation.toByte(), 0x00, 0x00,
        // No next IFD.
        0x00, 0x00, 0x00, 0x00,
    )
    val length = payload.size + 2
    val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
    // A comment segment keeps the file over the 5000 bytes ExifInterface of API 26 needs to see the
    // format (see FullReadInputStream).
    val padding = ByteArray(PADDING) { ' '.code.toByte() }
    val comment = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), ((PADDING + 2) shr 8).toByte(), (PADDING + 2).toByte()) + padding
    return jpeg.copyOfRange(0, 2) + segment + comment + jpeg.copyOfRange(2, jpeg.size)
}

private const val PADDING = 6000

/** [bitmap] as a JPEG at quality 100 tagged with the EXIF [orientation], written to the cache dir. */
internal fun orientedJpeg(bitmap: Bitmap, orientation: Int, name: String): File {
    val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()
    return cacheFile(name).also { it.writeBytes(withExifOrientation(jpeg, orientation)) }
}

/** One expected entry of `<shot>.import.json`, in the shape of [ImportedEntry.toExpected]. */
internal data class ExpectedEntry(
    val categoryId: String?,
    val key: String?,
    val percent: String,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
    val match: String,
)

/** The expected entries of the real screenshot [shot]. */
internal fun expectedEntries(shot: String): List<ExpectedEntry> =
    testJson("real/$shot.import.json")["entries"]!!.jsonArray.map { element ->
        val entry = element.jsonObject
        fun text(name: String): String? = entry[name]!!.jsonPrimitive.let { if (it.isString) it.content else null }
        ExpectedEntry(
            categoryId = text("categoryId"),
            key = text("key"),
            percent = text("percent")!!,
            upTo = entry["upTo"]!!.jsonPrimitive.boolean,
            selected = entry["selected"]!!.jsonPrimitive.boolean,
            baseRate = entry["baseRate"]!!.jsonPrimitive.boolean,
            match = text("match")!!,
        )
    }

/** A known category by its id, an unknown one by its comparison key, as `RealImportTest` compares. */
internal fun ImportedEntry.toExpected(): ExpectedEntry = ExpectedEntry(
    categoryId = categoryId,
    key = if (categoryId == null) key else null,
    percent = percent.value,
    upTo = upTo,
    selected = selected,
    baseRate = baseRate,
    match = match.name,
)

/**
 * Fails unless [entries] are exactly the expected entries of [shot], in order. The message lists
 * the missing and extra entries and the raw lines of [page], so a miss can be recorded as is.
 */
internal fun assertMatchesExpected(shot: String, entries: List<ImportedEntry>, page: OcrPage, where: String = shot) {
    val expected = expectedEntries(shot)
    val actual = entries.map { it.toExpected() }
    if (actual == expected) return
    fail(
        buildString {
            append("$where: the imported entries differ from real/$shot.import.json")
            append("\nmissing: ").append(expected.filter { it !in actual }.joinToString())
            append("\nextra: ").append(actual.filter { it !in expected }.joinToString())
            append("\nexpected:\n").append(expected.joinToString("\n") { "  $it" })
            append("\nactual:\n").append(actual.joinToString("\n") { "  $it" })
            append("\nraw Android lines:\n").append(describe(page))
        },
    )
}

/** The committed lines of `<shot>.<engine>.json`. */
internal fun fixtureLines(shot: String, engine: String): List<OcrLine> =
    testJson("real/$shot.$engine.json")["lines"]!!.jsonArray.map { element ->
        val line = element.jsonObject
        val box = line["box"]!!.jsonObject
        OcrLine(
            text = line["text"]!!.jsonPrimitive.content,
            box = Box(
                left = box["left"]!!.jsonPrimitive.double,
                top = box["top"]!!.jsonPrimitive.double,
                right = box["right"]!!.jsonPrimitive.double,
                bottom = box["bottom"]!!.jsonPrimitive.double,
            ),
            confidence = line["confidence"]!!.jsonPrimitive.double,
            brightness = line["brightness"]?.jsonPrimitive?.double,
        )
    }

/** The intersection over union of two boxes in the same units. */
internal fun iou(a: Box, b: Box): Double {
    val w = min(a.right, b.right) - max(a.left, b.left)
    val h = min(a.bottom, b.bottom) - max(a.top, b.top)
    if (w <= 0 || h <= 0) return 0.0
    val intersection = w * h
    val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - intersection
    return intersection / union
}

/** [shot] drawn [copies] times one below the other, written losslessly as PNG to the cache dir. */
internal fun stackedScreenshot(shot: String, copies: Int): File {
    val single = BitmapFactory.decodeByteArray(realScreenshot(shot), 0, realScreenshot(shot).size)
    val stacked = Bitmap.createBitmap(single.width, single.height * copies, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(stacked)
    for (k in 0 until copies) canvas.drawBitmap(single, 0f, (k * single.height).toFloat(), null)
    val file = cacheFile("$shot-x$copies.png")
    file.outputStream().use { stacked.compress(Bitmap.CompressFormat.PNG, 100, it) }
    single.recycle()
    stacked.recycle()
    return file
}

/** [shot] scaled up [factor] times (filtered), written losslessly as PNG to the cache dir. */
internal fun scaledScreenshot(shot: String, factor: Int): File {
    val bytes = realScreenshot(shot)
    val single = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    val scaled = Bitmap.createScaledBitmap(single, single.width * factor, single.height * factor, true)
    val file = cacheFile("$shot-scaled$factor.png")
    file.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
    single.recycle()
    scaled.recycle()
    return file
}

/** Runs [block] and logs how long it took. */
internal inline fun <T> timed(label: String, block: () -> T): T {
    val start = System.nanoTime()
    val result = block()
    Log.i(OCR_TAG, "$label: ${(System.nanoTime() - start) / 1_000_000} ms")
    return result
}

/** The value of an int field. */
internal fun JsonObject.int(name: String): Int = this[name]!!.jsonPrimitive.int

/**
 * The content URI of the real screenshot [shot], served by [TestScreenshotProvider] from the test
 * APK's assets; each open of it waits [delayMs] first.
 */
internal fun screenshotUri(shot: String, delayMs: Long = 0): Uri =
    Uri.Builder()
        .scheme("content")
        .authority(TestScreenshotProvider.AUTHORITY)
        .path("real/$shot.jpg")
        .apply { if (delayMs > 0) appendQueryParameter(TestScreenshotProvider.DELAY, delayMs.toString()) }
        .build()
