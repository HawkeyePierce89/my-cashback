package ws.karmanov.mycashback.core.parser.fixtures

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrLine
import ws.karmanov.mycashback.core.parser.OcrPage

// Test DTOs for the fixture JSON format documented in docs/parser-input.md.

@Serializable
data class FixtureImage(val width: Int, val height: Int)

@Serializable
data class FixtureBox(val left: Double, val top: Double, val right: Double, val bottom: Double)

@Serializable
data class FixtureLine(
    val text: String,
    val box: FixtureBox,
    val confidence: Double,
    val brightness: Double?,
)

@Serializable
data class ExpectedEntry(
    val name: String,
    val percent: String,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
)

/**
 * An OCR input fixture. Real fixtures (`real/<shot>.<engine>.json`) carry no [entries]; synthetic
 * fixtures (`synthetic/<case>.json`) carry the input and the expected [entries] in one object.
 */
@Serializable
data class FixtureInput(
    val engine: String,
    val image: FixtureImage,
    val lines: List<FixtureLine>,
    val description: String? = null,
    val entries: List<ExpectedEntry>? = null,
)

/** An expected entry of an import fixture: the fields of `ImportedEntry` except the key. */
@Serializable
data class ExpectedImportEntry(
    val categoryId: String?,
    val displayName: String,
    val recognizedName: String,
    val percent: String,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
    val match: String,
)

/**
 * An import fixture, `imports/<case>.json`: the OCR [pages] of one import (inputs without entries)
 * and the [entries] `CashbackImport.entries` must return for them.
 */
@Serializable
data class ImportFixture(
    val description: String,
    val pages: List<FixtureInput>,
    val entries: List<ExpectedImportEntry>,
)

/** The whole-pixel crop of a [PixelSample]: origin and size, inside the image. */
@Serializable
data class PixelCrop(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * One brightness pixel sample of `real/<shot>.pixels.json`: the decoded sRGB pixels that
 * `fixturegen annotate` measured the brightness of line [line] of `real/<shot>.<engine>.json` on.
 * [rgb] is base64 of the crop's R, G, B bytes, row-major, top row first.
 */
@Serializable
data class PixelSample(
    val engine: String,
    val line: Int,
    val text: String,
    val box: FixtureBox,
    val image: FixtureImage,
    val crop: PixelCrop,
    val rgb: String,
)

/** `real/<shot>.pixels.json`, written by `tools/fixtures/generate.sh pixels`. */
@Serializable
data class PixelFixture(val samples: List<PixelSample>)

/**
 * One expected entry of `real/<shot>.import.json`: what `CashbackImport.entries` returns for the
 * real shot. A known category is identified by [categoryId] (and [key] is null); an unknown one by
 * its comparison [key] (and [categoryId] is null). [match] is a `MatchKind` name.
 */
@Serializable
data class RealImportEntry(
    val categoryId: String?,
    val key: String?,
    val percent: String,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
    val match: String,
)

/** `real/<shot>.import.json`: the expected import entries of a real shot, in order, for every engine. */
@Serializable
data class RealImportFixture(val entries: List<RealImportEntry>)

/** Hand-written expected entries for a real shot, `real/<shot>.expected.json`. */
@Serializable
data class FixtureExpected(val entries: List<ExpectedEntry>)

fun FixtureInput.toOcrPage(): OcrPage = OcrPage(
    imageWidth = image.width,
    imageHeight = image.height,
    lines = lines.map { line ->
        OcrLine(
            text = line.text,
            box = Box(line.box.left, line.box.top, line.box.right, line.box.bottom),
            confidence = line.confidence,
            brightness = line.brightness,
        )
    },
)

/** Access to the fixtures embedded by `:core:generateTestFixtures`. */
object Fixtures {
    /** Strict: an unknown or missing key in a fixture is an error. */
    val json = Json { ignoreUnknownKeys = false }

    const val VISION = "vision"
    const val PADDLE = "paddle"
    val ENGINES = listOf(VISION, PADDLE)

    /** Real screenshot names, as in `core/fixtures/real/<shot>.jpg`. */
    val REAL_SHOTS = listOf("rows-dark", "tiles-2col", "rows-selectable")

    /** Every embedded fixture JSON by path relative to `core/fixtures`. */
    val files: Map<String, String> get() = EmbeddedFixtures.files

    fun text(path: String): String = files[path] ?: error("no embedded fixture $path")

    fun realInput(shot: String, engine: String): FixtureInput =
        json.decodeFromString(text("real/$shot.$engine.json"))

    fun realExpected(shot: String): FixtureExpected =
        json.decodeFromString(text("real/$shot.expected.json"))

    fun realImport(shot: String): RealImportFixture =
        json.decodeFromString(text("real/$shot.import.json"))

    fun realPixels(shot: String): PixelFixture =
        json.decodeFromString(text("real/$shot.pixels.json"))

    /** Synthetic fixtures by case name. */
    fun synthetic(): Map<String, FixtureInput> = files
        .filterKeys { it.startsWith("synthetic/") }
        .map { (path, text) -> path.removePrefix("synthetic/").removeSuffix(".json") to json.decodeFromString<FixtureInput>(text) }
        .toMap()

    /** Import fixtures by case name. */
    fun imports(): Map<String, ImportFixture> = files
        .filterKeys { it.startsWith("imports/") }
        .map { (path, text) -> path.removePrefix("imports/").removeSuffix(".json") to json.decodeFromString<ImportFixture>(text) }
        .toMap()
}
