package ws.karmanov.mycashback.core.parser

import ws.karmanov.mycashback.core.parser.fixtures.ExpectedEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectionClassifierTest {

    private fun selected(vararg brightness: Double) = SelectionClassifier.selected(brightness.map { listOf(it) })

    // --- the largest-gap split ------------------------------------------------------------------------

    @Test
    fun twoSeparatedGroupsLeaveTheLowGroupUnselected() {
        assertEquals(
            listOf(true, false, true, false, true),
            selected(0.63, 0.16, 0.75, 0.17, 0.62),
        )
    }

    @Test
    fun aSingleTightGroupIsAllSelected() {
        assertEquals(List(5) { true }, selected(0.61, 0.66, 0.72, 0.78, 0.82))
    }

    @Test
    fun aGapBelowTheThresholdIsOneGroup() {
        // Two visible clusters, but only 0.10 apart: below MIN_GAP, so nothing is dimmed.
        assertEquals(List(4) { true }, selected(0.50, 0.52, 0.62, 0.63))
    }

    @Test
    fun aGapOfExactlyTheThresholdSplits() {
        // 0.10 is also below half of 0.25, so only the gap decides.
        assertEquals(listOf(false, true), selected(0.10, 0.10 + SelectionClassifier.MIN_GAP))
    }

    @Test
    fun aGapJustBelowTheThresholdIsOneGroup() {
        assertEquals(listOf(true, true), selected(0.10, 0.10 + SelectionClassifier.MIN_GAP - 0.001))
    }

    // --- the ratio rule -------------------------------------------------------------------------------

    @Test
    fun aGapOfTheThresholdBetweenCloseValuesIsOneGroup() {
        // The gap reaches MIN_GAP, but 0.25 is more than half of 0.40.
        assertEquals(listOf(true, true), selected(0.25, 0.40))
    }

    @Test
    fun aLowGroupAtExactlyTheRatioSplits() {
        assertEquals(listOf(false, true), selected(0.20, 0.40))
        assertEquals(0.20, SelectionClassifier.lowGroupMax(listOf(0.20, 0.40)))
    }

    @Test
    fun aLowGroupJustAboveTheRatioIsOneGroup() {
        assertEquals(listOf(true, true), selected(0.21, 0.40))
        assertNull(SelectionClassifier.lowGroupMax(listOf(0.21, 0.40)))
    }

    @Test
    fun twoBrightPagesOfOneEntryEachAreBothSelected() {
        val entries = CashbackParser.parsePages(
            listOf(
                pxPage(pxLine("5% Такси", 40, 100, 300, 130, brightness = 0.80)),
                pxPage(pxLine("3% Аптеки", 40, 100, 300, 130, brightness = 0.60)),
            ),
        )
        assertEquals(listOf("Такси" to true, "Аптеки" to true), entries.map { it.name to it.selected })
    }

    @Test
    fun aGapNotLargerThanTheSpreadInsideAGroupIsOneGroup() {
        // Evenly spread values: every gap reaches MIN_GAP, but the high side spreads wider than the gap.
        assertEquals(List(4) { true }, selected(0.30, 0.47, 0.64, 0.81))
        assertNull(SelectionClassifier.lowGroupMax(listOf(0.30, 0.47, 0.64, 0.81)))
    }

    @Test
    fun aGapNotLargerThanTheLowGroupSpreadIsOneGroup() {
        // The largest gap (0.30) is at the top, but the low side spreads 0.40, wider than the gap.
        assertEquals(List(4) { true }, selected(0.1, 0.3, 0.5, 0.8))
        assertNull(SelectionClassifier.lowGroupMax(listOf(0.1, 0.3, 0.5, 0.8)))
    }

    @Test
    fun theLowGroupMayHoldSeveralEntries() {
        assertEquals(0.2, SelectionClassifier.lowGroupMax(listOf(0.8, 0.1, 0.2, 0.9, 0.15)))
    }

    @Test
    fun brightnessAbsentOnAllEntriesSelectsAll() {
        assertEquals(listOf(true, true, true), SelectionClassifier.selected(listOf(emptyList(), emptyList(), emptyList())))
    }

    @Test
    fun brightnessAbsentOnSomeEntriesSelectsAll() {
        assertEquals(
            listOf(true, true, true),
            SelectionClassifier.selected(listOf(listOf(0.8), emptyList(), listOf(0.1))),
        )
    }

    @Test
    fun anEntryUsesTheMeanOfItsLinesThatHaveBrightness() {
        // Means 0.7, 0.15 and 0.75: the second entry is dimmed.
        assertEquals(
            listOf(true, false, true),
            SelectionClassifier.selected(listOf(listOf(0.6, 0.8), listOf(0.1, 0.2), listOf(0.75))),
        )
    }

    @Test
    fun aSingleEntryIsSelected() {
        assertEquals(listOf(true), selected(0.05))
    }

    @Test
    fun noEntriesGiveAnEmptyResult() {
        assertEquals(emptyList(), SelectionClassifier.selected(emptyList()))
    }

    // --- through parse --------------------------------------------------------------------------------

    @Test
    fun unselectedEntriesAreKeptInReadingOrder() {
        val entries = CashbackParser.parse(
            pxPage(
                pxLine("5% Такси", 40, 100, 300, 130, brightness = 0.8),
                pxLine("3% Аптеки", 40, 200, 300, 230, brightness = 0.15),
                pxLine("4% Кино", 40, 300, 300, 330, brightness = 0.82),
                pxLine("2% Отели", 40, 400, 300, 430, brightness = 0.12),
            ),
        )
        assertEquals(listOf("Такси", "Аптеки", "Кино", "Отели"), names(entries))
        assertEquals(listOf(true, false, true, false), entries.map { it.selected })
    }

    @Test
    fun aPairedEntryWithBrightnessOnOneLineUsesThatLine() {
        val entries = CashbackParser.parse(
            pxPage(
                pxLine("Такси", 40, 100, 230, 130, brightness = null),
                pxLine("5%", 900, 102, 950, 128, brightness = 0.1),
                pxLine("Аптеки", 40, 200, 260, 230, brightness = 0.8),
                pxLine("3%", 900, 202, 950, 228, brightness = 0.8),
            ),
        )
        assertEquals(listOf("Такси" to false, "Аптеки" to true), entries.map { it.name to it.selected })
    }

    @Test
    fun anEntryWithoutAnyBrightnessSelectsTheWholePage() {
        val entries = CashbackParser.parse(
            pxPage(
                pxLine("5% Такси", 40, 100, 300, 130, brightness = 0.8),
                pxLine("3% Аптеки", 40, 200, 300, 230, brightness = 0.1),
                pxLine("4% Кино", 40, 300, 300, 330, brightness = null),
            ),
        )
        assertTrue(entries.all { it.selected })
        assertEquals(3, entries.size)
    }

    @Test
    fun aDuplicateKeepsTheSelectionOfItsFirstOccurrence() {
        val entries = CashbackParser.parse(
            pxPage(
                pxLine("5% Такси", 40, 100, 300, 130, brightness = 0.1),
                pxLine("3% Аптеки", 40, 200, 300, 230, brightness = 0.8),
                pxLine("5% Такси", 40, 300, 300, 330, brightness = 0.8),
            ),
        )
        assertEquals(listOf("Такси" to false, "Аптеки" to true), entries.map { it.name to it.selected })
    }

    // --- across the pages of one import ----------------------------------------------------------------

    private val brightPage = pxPage(
        pxLine("5% Такси", 40, 100, 300, 130, brightness = 0.8),
        pxLine("3% Аптеки", 40, 200, 300, 230, brightness = 0.82),
    )

    private val dimmedPage = pxPage(
        pxLine("4% Кино", 40, 100, 300, 130, brightness = 0.15),
        pxLine("2% Отели", 40, 200, 300, 230, brightness = 0.17),
    )

    @Test
    fun aPageOfOnlyDimmedRowsIsNotSelectedWhenParsedWithTheRestOfTheImport() {
        val entries = CashbackParser.parsePages(listOf(brightPage, dimmedPage))
        assertEquals(
            listOf("Такси" to true, "Аптеки" to true, "Кино" to false, "Отели" to false),
            entries.map { it.name to it.selected },
        )
    }

    @Test
    fun eachPageParsedAloneIsAllSelected() {
        // The stage 1 behaviour, and the wrong result for an import: a page holding only dimmed rows
        // is one tight brightness group, so on its own every row looks selected.
        assertTrue(CashbackParser.parse(brightPage).all { it.selected })
        assertTrue(CashbackParser.parse(dimmedPage).all { it.selected })
        assertEquals(2, CashbackParser.parse(dimmedPage).size)
    }

    @Test
    fun anEntryWithoutBrightnessOnAnyPageSelectsTheWholeImport() {
        val noBrightness = pxPage(pxLine("1% Все покупки", 40, 100, 300, 130, brightness = null))
        val entries = CashbackParser.parsePages(listOf(brightPage, dimmedPage, noBrightness))
        assertEquals(5, entries.size)
        assertTrue(entries.all { it.selected })
    }

    @Test
    fun lightThemeFixtureDimsThePaleRows() {
        val entries = CashbackParser.parse(syntheticPage("light-theme-selection"))
        assertEquals(
            listOf(
                ExpectedEntry("Все покупки", "1", upTo = false, selected = true, baseRate = true),
                ExpectedEntry("Такси", "5", upTo = false, selected = false, baseRate = false),
                ExpectedEntry("Аптеки", "3", upTo = false, selected = true, baseRate = false),
                ExpectedEntry("Кино", "7", upTo = false, selected = false, baseRate = false),
                ExpectedEntry("Кафе и рестораны", "5", upTo = false, selected = true, baseRate = false),
                ExpectedEntry("Супермаркеты", "2", upTo = false, selected = false, baseRate = false),
            ),
            entries.map { ExpectedEntry(it.name, it.percent.value, it.upTo, it.selected, it.baseRate) },
        )
    }

    @Test
    fun darkThemeSingleGroupFixtureSelectsEveryEntry() {
        val entries = CashbackParser.parse(syntheticPage("dark-theme-single-group"))
        assertEquals(5, entries.size)
        assertTrue(entries.all { it.selected })
    }
}
