import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OcrModelLockTest {
    private val dir: File = Files.createTempDirectory("ocr-model-lock").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private val modelBytes = "not really a model".toByteArray()
    private val modelSha = "a".repeat(64)

    private fun lock(
        name: String = "det.onnx",
        url: String? = "https://example.invalid/det.onnx",
        sha256: String? = modelSha,
        size: String? = "18",
        license: String? = "Apache-2.0",
    ): String = buildString {
        appendLine("# a comment")
        appendLine()
        appendLine("[$name]")
        url?.let { appendLine("url = $it") }
        sha256?.let { appendLine("sha256 = $it") }
        size?.let { appendLine("size = $it") }
        license?.let { appendLine("license = $it") }
    }

    private fun writeModel(name: String = "det.onnx", bytes: ByteArray = modelBytes): File =
        File(dir, name).apply { writeBytes(bytes) }

    @Test
    fun parsesAValidLock() {
        val text = lock() + "\n[rec.onnx]\nurl=https://example.invalid/rec.onnx\nsha256=${"b".repeat(64)}\nsize=7\nlicense=MIT\n"
        val models = OcrModelLock.parse(text)
        assertEquals(
            listOf(
                OcrModel("det.onnx", "https://example.invalid/det.onnx", modelSha, 18, "Apache-2.0"),
                OcrModel("rec.onnx", "https://example.invalid/rec.onnx", "b".repeat(64), 7, "MIT"),
            ),
            models,
        )
    }

    @Test
    fun parsesTheCommittedLock() {
        val committed = File("../androidApp/ocr-models.lock")
        val models = OcrModelLock.parse(committed.readText())
        assertEquals(listOf("PP-OCRv6_det_small.onnx", "cyrillic_PP-OCRv5_rec_mobile.onnx"), models.map { it.name })
        assertTrue(models.all { it.license == "Apache-2.0" && it.url.startsWith("https://") })
    }

    @Test
    fun rejectsAMissingField() {
        for (field in OcrModelLock.FIELDS) {
            val text = when (field) {
                "url" -> lock(url = null)
                "sha256" -> lock(sha256 = null)
                "size" -> lock(size = null)
                else -> lock(license = null)
            }
            val error = assertFailsWith<IllegalArgumentException> { OcrModelLock.parse(text) }
            assertEquals("det.onnx: missing field '$field'", error.message)
        }
    }

    @Test
    fun rejectsABadChecksumFormat() {
        for (bad in listOf("a".repeat(63), "A".repeat(64), "g".repeat(64), "sha256:" + "a".repeat(64))) {
            val error = assertFailsWith<IllegalArgumentException> { OcrModelLock.parse(lock(sha256 = bad)) }
            assertTrue(error.message!!.startsWith("det.onnx: sha256 must be 64 lowercase hex digits"), error.message)
        }
    }

    @Test
    fun rejectsMalformedLines() {
        val cases = mapOf(
            "url = x\n" to "line 1: 'url = x' is outside a [file name] section",
            "[det.onnx]\nchecksum = x\n" to "line 2: unknown key 'checksum'",
            "[det.onnx]\nurl x\n" to "line 2: expected 'key = value', got 'url x'",
            "[det.onnx]\nurl = a\nurl = b\n" to "line 3: 'url' is set twice",
            "[det.onnx]\nurl =\n" to "line 2: 'url' is empty",
            lock() + lock() to "line 10: 'det.onnx' is listed twice",
            "[../det.onnx]\n" to "line 1: bad file name '../det.onnx'",
            "# nothing\n" to "the lock lists no models",
            lock(size = "0") to "det.onnx: size must be a positive byte count, got '0'",
        )
        for ((text, message) in cases) {
            val error = assertFailsWith<IllegalArgumentException> { OcrModelLock.parse(text) }
            assertEquals(message, error.message)
        }
    }

    @Test
    fun acceptsAMatchingFile() {
        val file = writeModel()
        val models = OcrModelLock.parse(lock(sha256 = OcrModelLock.sha256(file)))
        assertEquals(emptyList(), OcrModelLock.verify(dir, models))
    }

    @Test
    fun reportsASizeMismatch() {
        val file = writeModel()
        val models = OcrModelLock.parse(lock(sha256 = OcrModelLock.sha256(file), size = "19"))
        assertEquals(listOf("det.onnx: 18 bytes, the lock expects 19"), OcrModelLock.verify(dir, models))
    }

    @Test
    fun reportsAChecksumMismatch() {
        val file = writeModel()
        val actual = OcrModelLock.sha256(file)
        val models = OcrModelLock.parse(lock())
        assertEquals(listOf("det.onnx: sha256 $actual, the lock expects $modelSha"), OcrModelLock.verify(dir, models))
    }

    @Test
    fun reportsAMissingFileAndAnUnlistedModel() {
        writeModel(name = "extra.onnx")
        File(dir, "notes.txt").writeText("ignored")
        val models = OcrModelLock.parse(lock())
        assertEquals(
            listOf("det.onnx: missing (run tools/models/fetch-paddle-models.sh)", "extra.onnx: not listed in the lock"),
            OcrModelLock.verify(dir, models),
        )
    }

    @Test
    fun hashesLikeSha256sum() {
        // `printf abc | shasum -a 256`
        val file = writeModel(bytes = "abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", OcrModelLock.sha256(file))
    }
}
