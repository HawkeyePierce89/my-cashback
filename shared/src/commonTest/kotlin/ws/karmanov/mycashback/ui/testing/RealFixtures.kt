package ws.karmanov.mycashback.ui.testing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrLine
import ws.karmanov.mycashback.core.parser.OcrPage

// A minimal copy of the fixture input model in :core (docs/parser-input.md): only the fields the
// OCR page needs. Unknown keys (engine, description) are ignored.

@Serializable
private class FixtureImage(val width: Int, val height: Int)

@Serializable
private class FixtureBox(val left: Double, val top: Double, val right: Double, val bottom: Double)

@Serializable
private class FixtureLine(val text: String, val box: FixtureBox, val confidence: Double, val brightness: Double?)

@Serializable
private class FixtureInput(val image: FixtureImage, val lines: List<FixtureLine>)

private val fixtureJson = Json { ignoreUnknownKeys = true }

/** Real screenshot names, as in `core/fixtures/real/<shot>.jpg`. */
val REAL_SHOTS: List<String> = listOf("rows-dark", "tiles-2col", "rows-selectable")

/** OCR engines with a fixture for every real shot. */
val REAL_ENGINES: List<String> = listOf("vision", "paddle")

/**
 * The OCR pages of one import of the real screenshot [shot] read by [engine] ("vision" or "paddle"):
 * one page, parsed from the embedded `core/fixtures/real/<shot>.<engine>.json`.
 */
fun realPages(shot: String, engine: String): List<OcrPage> {
    val path = "real/$shot.$engine.json"
    val text = EmbeddedFixtures.files[path] ?: error("no embedded fixture $path")
    val input = fixtureJson.decodeFromString(FixtureInput.serializer(), text)
    return listOf(
        OcrPage(
            imageWidth = input.image.width,
            imageHeight = input.image.height,
            lines = input.lines.map { line ->
                OcrLine(
                    text = line.text,
                    box = Box(line.box.left, line.box.top, line.box.right, line.box.bottom),
                    confidence = line.confidence,
                    brightness = line.brightness,
                )
            },
        ),
    )
}
