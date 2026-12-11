package ws.karmanov.mycashback.core.parser.fixtures

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class FixtureFormatTest {
    private val inputPaths = Fixtures.files.keys.filter { !it.endsWith(".expected.json") && !it.startsWith("imports/") }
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
    fun eachRealShotHasBothEnginesAndAnExpectedFile() {
        val shots = realPaths.map { it.removePrefix("real/").substringBefore('.') }.toSet()
        assertEquals(Fixtures.REAL_SHOTS.toSet(), shots)
        for (shot in Fixtures.REAL_SHOTS) {
            for (engine in Fixtures.ENGINES) {
                val input = Fixtures.realInput(shot, engine)
                assertEquals(engine, input.engine, "$shot.$engine.json engine field")
                assertTrue(input.lines.isNotEmpty(), "$shot.$engine.json has no lines")
            }
            assertTrue(Fixtures.realExpected(shot).entries.isNotEmpty(), "$shot.expected.json has no entries")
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
}
