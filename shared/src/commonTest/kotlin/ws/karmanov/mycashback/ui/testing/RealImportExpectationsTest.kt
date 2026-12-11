package ws.karmanov.mycashback.ui.testing

import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.importing.ImportedEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RealImportExpectationsTest {
    private fun imported(shot: String, engine: String): List<ImportedEntry> = CashbackImport.entries(realPages(shot, engine))

    @Test
    fun everyEngineFixtureMatchesItsExpectedImport() {
        for (shot in REAL_SHOTS) {
            for (engine in REAL_ENGINES) {
                assertMatchesRealImport(shot, imported(shot, engine), "$shot.$engine")
            }
        }
    }

    @Test
    fun theUnknownCategoryIsComparedByItsKey() {
        val unknown = realImportExpected("rows-selectable").single { it.categoryId == null }
        assertEquals("туту отели", unknown.key)
        val entries = imported("rows-selectable", "paddle")
        val renamed = entries.map { if (it.categoryId == null) it.copy(key = "туту") else it }
        assertFailsWith<AssertionError> { assertMatchesRealImport("rows-selectable", renamed) }
    }

    @Test
    fun aKnownCategoryIsComparedByIdNotByItsRecognisedName() {
        val entries = imported("rows-dark", "vision").map { it.copy(recognizedName = it.recognizedName.uppercase(), key = "x") }
        assertMatchesRealImport("rows-dark", entries)
        val moved = entries.mapIndexed { index, entry -> if (index == 0) entry.copy(categoryId = "taxi") else entry }
        assertFailsWith<AssertionError> { assertMatchesRealImport("rows-dark", moved) }
    }

    @Test
    fun aMissingAnExtraOrAReorderedEntryFails() {
        val entries = imported("tiles-2col", "vision")
        val missing = assertFailsWith<AssertionError> { assertMatchesRealImport("tiles-2col", entries.drop(1)) }
        assertTrue("missing: ExpectedImportEntry(categoryId=taxi" in missing.message.orEmpty(), missing.message)
        val extra = assertFailsWith<AssertionError> {
            assertMatchesRealImport("tiles-2col", entries + imported("rows-dark", "vision").first())
        }
        assertTrue("extra: ExpectedImportEntry(categoryId=telecom" in extra.message.orEmpty(), extra.message)
        assertFailsWith<AssertionError> { assertMatchesRealImport("tiles-2col", entries.reversed()) }
        assertFailsWith<AssertionError> { assertMatchesRealImport("tiles-2col", entries + entries.last()) }
    }

    @Test
    fun aDifferentRateOrFlagFails() {
        val entries = imported("rows-selectable", "vision")
        assertFailsWith<AssertionError> {
            assertMatchesRealImport("rows-selectable", entries.map { it.copy(selected = true) })
        }
        assertFailsWith<AssertionError> {
            assertMatchesRealImport("rows-selectable", entries.mapIndexed { i, e -> if (i == 2) e.copy(upTo = true) else e })
        }
    }

    @Test
    fun everyRealScreenshotIsEmbeddedAsJpegBytes() {
        for (shot in REAL_SHOTS) {
            val bytes = realScreenshot(shot)
            assertTrue(bytes.size > 1000, "$shot.jpg: ${bytes.size} bytes")
            assertEquals(listOf(0xFF, 0xD8, 0xFF), bytes.take(3).map { it.toInt() and 0xFF }, "$shot.jpg: JPEG signature")
            assertEquals(listOf(0xFF, 0xD9), bytes.takeLast(2).map { it.toInt() and 0xFF }, "$shot.jpg: JPEG end marker")
        }
    }
}
