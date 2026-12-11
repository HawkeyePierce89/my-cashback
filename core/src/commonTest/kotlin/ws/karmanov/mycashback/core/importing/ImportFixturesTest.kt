package ws.karmanov.mycashback.core.importing

import ws.karmanov.mycashback.core.parser.CashbackParser
import ws.karmanov.mycashback.core.parser.fixtures.ExpectedImportEntry
import ws.karmanov.mycashback.core.parser.fixtures.Fixtures
import ws.karmanov.mycashback.core.parser.fixtures.toOcrPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportFixturesTest {

    private val cases = listOf("dimmed-second-page", "misspelled-base-rate")

    @Test
    fun everyImportFixtureIsPresent() {
        val present = Fixtures.imports().keys
        for (case in cases) assertTrue(case in present, "imports/$case.json is missing")
    }

    @Test
    fun everyImportFixtureYieldsItsExpectedEntries() {
        for ((case, fixture) in Fixtures.imports()) {
            val actual = CashbackImport.entries(fixture.pages.map { it.toOcrPage() }).map {
                ExpectedImportEntry(
                    categoryId = it.categoryId,
                    displayName = it.displayName,
                    recognizedName = it.recognizedName,
                    percent = it.percent.value,
                    upTo = it.upTo,
                    selected = it.selected,
                    baseRate = it.baseRate,
                    match = it.match.name,
                )
            }
            assertEquals(fixture.entries, actual, "imports/$case.json")
        }
    }

    @Test
    fun theDimmedSecondPageAloneWouldBeSelected() {
        // The stage 1 behaviour, kept here as the wrong result the import pipeline fixes.
        val second = Fixtures.imports().getValue("dimmed-second-page").pages[1].toOcrPage()
        assertEquals(listOf(true, true), CashbackParser.parse(second).map { it.selected })
    }

    @Test
    fun theMisspelledBaseRateIsNotFlaggedByTheParserAlone() {
        val page = Fixtures.imports().getValue("misspelled-base-rate").pages.single().toOcrPage()
        val parsed = CashbackParser.parse(page).first()
        assertEquals("Все покупкки", parsed.name)
        assertEquals(false, parsed.baseRate)
    }
}
