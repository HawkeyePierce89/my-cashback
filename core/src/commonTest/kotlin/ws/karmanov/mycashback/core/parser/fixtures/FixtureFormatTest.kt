package ws.karmanov.mycashback.core.parser.fixtures

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.core.parser.categoryKey
import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class FixtureFormatTest {
    private val inputPaths = Fixtures.files.keys.filter {
        !it.endsWith(".expected.json") && !it.endsWith(PIXELS_SUFFIX) && !it.endsWith(IMPORT_SUFFIX) &&
            !it.startsWith("imports/")
    }
    private val importPaths = Fixtures.files.keys.filter { it.startsWith("imports/") }
    private val realPaths = Fixtures.files.keys.filter { it.startsWith("real/") }

    @Test
    fun everyFixtureFileParses() {
        assertTrue(Fixtures.files.isNotEmpty(), "no fixtures embedded")
        for ((path, text) in Fixtures.files) {
            try {
                when {
                    path.endsWith(".expected.json") ->
                        assertTrue(Fixtures.json.decodeFromString<FixtureExpected>(text).entries.isNotEmpty(), "$path has no entries")
                    path.endsWith(IMPORT_SUFFIX) ->
                        assertTrue(Fixtures.json.decodeFromString<RealImportFixture>(text).entries.isNotEmpty(), "$path has no entries")
                    path.endsWith(PIXELS_SUFFIX) ->
                        assertTrue(Fixtures.json.decodeFromString<PixelFixture>(text).samples.isNotEmpty(), "$path has no samples")
                    path.startsWith("imports/") -> {
                        val fixture = Fixtures.json.decodeFromString<ImportFixture>(text)
                        assertTrue(fixture.pages.isNotEmpty(), "$path has no pages")
                        fixture.pages.forEachIndexed { index, page ->
                            assertEquals(null, page.entries, "$path page $index: import pages must not carry entries")
                        }
                    }
                    path.startsWith("synthetic/") ->
                        assertNotNull(Fixtures.json.decodeFromString<FixtureInput>(text).entries, "$path has no entries")
                    else -> {
                        val input = Fixtures.json.decodeFromString<FixtureInput>(text)
                        assertEquals(null, input.entries, "$path: real input must not carry entries")
                    }
                }
            } catch (e: IllegalArgumentException) {
                fail("$path does not parse: ${e.message}")
            }
        }
    }

    @Test
    fun boxesLieInsideTheImageAndAreNotDegenerate() {
        for (path in inputPaths) {
            assertValidBoxes(path, Fixtures.json.decodeFromString<FixtureInput>(Fixtures.text(path)))
        }
        assertTrue(importPaths.isNotEmpty(), "no import fixtures embedded")
        for (path in importPaths) {
            Fixtures.json.decodeFromString<ImportFixture>(Fixtures.text(path)).pages.forEachIndexed { index, page ->
                assertValidBoxes("$path page $index", page)
            }
        }
    }

    @Test
    fun importFixtureMatchKindsAreKnown() {
        val kinds = setOf("EXACT", "TOLERANT", "UNKNOWN")
        for ((case, fixture) in Fixtures.imports()) {
            fixture.entries.forEach { entry ->
                assertTrue(entry.match in kinds, "imports/$case.json: unknown match kind ${entry.match}")
                assertEquals(entry.match == "UNKNOWN", entry.categoryId == null, "imports/$case.json: categoryId of ${entry.recognizedName}")
            }
        }
    }

    @Test
    fun realImportEntriesAreConsistent() {
        val kinds = MatchKind.entries.map { it.name }.toSet()
        for (shot in Fixtures.REAL_SHOTS) {
            Fixtures.realImport(shot).entries.forEachIndexed { index, entry ->
                val at = "$shot$IMPORT_SUFFIX entry $index"
                assertTrue(entry.match in kinds, "$at: unknown match kind ${entry.match}")
                assertEquals(entry.match == MatchKind.UNKNOWN.name, entry.categoryId == null, "$at: categoryId of a ${entry.match} entry")
                entry.categoryId?.let { assertNotNull(CategoryDictionary.byId(it), "$at: no category $it in the dictionary") }
                assertEquals(entry.categoryId == null, entry.key != null, "$at: key is given exactly for an unknown category")
                entry.key?.let { assertEquals(categoryKey(it), it, "$at: key '$it' is not a comparison key") }
                assertEquals(entry.categoryId == CategoryDictionary.BASE_RATE_ID, entry.baseRate, "$at: baseRate")
                assertEquals(entry.percent, Percent.parse(entry.percent)?.value, "$at: percent ${entry.percent} is not canonical")
            }
        }
    }

    private fun assertValidBoxes(where: String, input: FixtureInput) {
        assertTrue(input.image.width > 0 && input.image.height > 0, "$where: image size")
        input.lines.forEachIndexed { index, line ->
            val b = line.box
            val at = "$where line $index (${line.text})"
            for (v in listOf(b.left, b.top, b.right, b.bottom)) {
                assertTrue(v in 0.0..1.0, "$at: coordinate $v outside [0, 1]")
            }
            assertTrue(b.left < b.right, "$at: left ${b.left} >= right ${b.right}")
            assertTrue(b.top < b.bottom, "$at: top ${b.top} >= bottom ${b.bottom}")
        }
    }

    @Test
    fun pixelSamplesMatchTheirBoxesAndCommittedLines() {
        for (shot in Fixtures.REAL_SHOTS) {
            val samples = Fixtures.realPixels(shot).samples
            for (engine in Fixtures.ENGINES) {
                assertTrue(samples.any { it.engine == engine }, "$shot.pixels.json has no $engine sample")
            }
            samples.forEach { sample ->
                val at = "$shot.pixels.json ${sample.engine} line ${sample.line}"
                val input = Fixtures.realInput(shot, sample.engine)
                assertEquals(input.image, sample.image, "$at: image size")
                val line = input.lines.getOrNull(sample.line) ?: fail("$at: no such line in $shot.${sample.engine}.json")
                assertEquals(line.text, sample.text, "$at: text")
                assertEquals(line.box, sample.box, "$at: box")
                assertEquals(expectedCrop(sample.box, sample.image), sample.crop, "$at: crop")
                val bytes = Base64.decode(sample.rgb)
                assertEquals(3 * sample.crop.width * sample.crop.height, bytes.size, "$at: RGB byte count")
            }
        }
    }

    @Test
    fun cropOfABoxRoundsOutwardAndClips() {
        assertEquals(PixelCrop(1, 0, 3, 2), expectedCrop(FixtureBox(0.15, 0.05, 0.31, 0.11), FixtureImage(10, 10)))
        assertEquals(PixelCrop(0, 9, 10, 1), expectedCrop(FixtureBox(0.0, 0.95, 1.0, 1.0), FixtureImage(10, 10)))
    }

    /** The floor/ceil pixel rect of a normalised box, clipped to the image (docs/parser-input.md). */
    private fun expectedCrop(box: FixtureBox, image: FixtureImage): PixelCrop {
        val left = maxOf(0, floor(box.left * image.width).toInt())
        val top = maxOf(0, floor(box.top * image.height).toInt())
        val right = minOf(image.width, ceil(box.right * image.width).toInt())
        val bottom = minOf(image.height, ceil(box.bottom * image.height).toInt())
        return PixelCrop(left, top, right - left, bottom - top)
    }

    @Test
    fun eachRealShotHasBothEnginesAnExpectedAndAnImportFile() {
        val shots = realPaths.map { it.removePrefix("real/").substringBefore('.') }.toSet()
        assertEquals(Fixtures.REAL_SHOTS.toSet(), shots)
        for (shot in Fixtures.REAL_SHOTS) {
            for (engine in Fixtures.ENGINES) {
                val input = Fixtures.realInput(shot, engine)
                assertEquals(engine, input.engine, "$shot.$engine.json engine field")
                assertTrue(input.lines.isNotEmpty(), "$shot.$engine.json has no lines")
            }
            assertTrue(Fixtures.realExpected(shot).entries.isNotEmpty(), "$shot.expected.json has no entries")
            assertTrue("real/$shot$PIXELS_SUFFIX" in Fixtures.files, "$shot has no pixels file")
            assertTrue(Fixtures.realImport(shot).entries.isNotEmpty(), "$shot$IMPORT_SUFFIX has no entries")
        }
    }

    @Test
    fun realFixturesHaveBrightnessOnEveryLine() {
        for (shot in Fixtures.REAL_SHOTS) {
            for (engine in Fixtures.ENGINES) {
                Fixtures.realInput(shot, engine).lines.forEach { line ->
                    assertNotNull(line.brightness, "$shot.$engine.json: no brightness for '${line.text}'")
                }
            }
        }
    }

    @Test
    fun realFixtureNumbersHaveAtMostFourDecimals() {
        val number = Regex("""-?\d+(\.\d{1,4})?""")
        for (path in realPaths) {
            numbers(Fixtures.json.parseToJsonElement(Fixtures.text(path))).forEach { literal ->
                assertTrue(number.matches(literal), "$path: number $literal has more than four decimals or an exponent")
            }
        }
    }

    @Test
    fun numberCheckRejectsLongDecimals() {
        val numbers = numbers(Fixtures.json.parseToJsonElement("""{"a": 0.12345, "b": [1.0000, "0.123456"], "c": null}"""))
        assertEquals(listOf("0.12345", "1.0000"), numbers)
    }

    /** Raw number literals as written in the JSON text, in document order. */
    private fun numbers(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.values.flatMap(::numbers)
        is JsonArray -> element.flatMap(::numbers)
        JsonNull -> emptyList()
        is JsonPrimitive ->
            if (element.isString || element.content == "true" || element.content == "false") emptyList()
            else listOf(element.content)
    }

    private companion object {
        const val PIXELS_SUFFIX = ".pixels.json"
        const val IMPORT_SUFFIX = ".import.json"
    }
}
