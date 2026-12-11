package ws.karmanov.mycashback.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ColumnRegionsTest {

    private val fullTop = "Выберите четыре категории на месяц"
    private val fullBottom = "Изменить выбор можно до конца месяца"

    /** Asserts that each listed text lies in the region of its column, and that the column's region contains its box. */
    private fun assertColumns(analysis: PageAnalysis, columns: List<List<String>>) {
        assertEquals(columns.size, analysis.layout.regions.size, "one region per column")
        columns.forEachIndexed { column, texts ->
            for (text in texts) {
                assertEquals(column, analysis.region(text), "\"$text\" is in column $column")
                assertTrue(analysis.layout.regions[column].contains(analysis.rect(text)), "region $column contains \"$text\"")
            }
        }
    }

    @Test
    fun namesLeftPercentagesRightListIsOneRegion() {
        val analysis = PageAnalysis(syntheticPage("separate-percent-right"))
        assertEquals(1, analysis.layout.gutters.size, "the space between names and percentages is a gutter")
        assertEquals(1, analysis.layout.regions.size)
        assertTrue(analysis.layout.regionOf.all { it == 0 })
    }

    @Test
    fun stackedListsAreOneRegion() {
        for (case in listOf("stacked-name-above", "stacked-percent-above", "noise-mix")) {
            val analysis = PageAnalysis(syntheticPage(case))
            assertEquals(1, analysis.layout.regions.size, case)
            assertTrue(analysis.layout.regionOf.all { it == 0 }, case)
        }
    }

    @Test
    fun threeColumnStackedTileGridHasOneRegionPerColumn() {
        assertColumns(
            PageAnalysis(syntheticPage("tiles-3col")),
            listOf(
                listOf("Такси", "5%", "Аптеки", "3%"),
                listOf("Кафе и рестораны", "4%", "Отели", "7%"),
                listOf("Одежда и обувь", "2%", "Кино", "6%"),
            ),
        )
    }

    @Test
    fun wideNameTwoByTwoGridHasOneRegionPerColumnAndNoGutterThroughNames() {
        val analysis = PageAnalysis(syntheticPage("tiles-2x2-wide-names"))
        assertEquals(1, analysis.layout.gutters.size, "only the space between the columns is a gutter")
        assertColumns(
            analysis,
            listOf(
                listOf("Здоровье и медицина", "5%", "Магазины одежды", "3%"),
                listOf("Кафе и рестораны", "4%", "Связь и интернет", "2%"),
            ),
        )
        for (name in listOf("Здоровье и медицина", "Магазины одежды", "Кафе и рестораны", "Связь и интернет")) {
            assertFalse(analysis.crossesGutter(name), "no gutter crosses \"$name\"")
        }
    }

    @Test
    fun stripMissingEveryPercentageButCrossingTwoPairableNamesIsNotAGutter() {
        val analysis = PageAnalysis(syntheticPage("tiles-2x2-wide-names"))
        // x 60..250 in the left column: both names cross it, no percentage does, and it is wider than a line.
        val strip = 60.0..250.0
        val crossing = analysis.segments.filter { it.rect.left < strip.endInclusive && it.rect.right > strip.start }
        assertEquals(setOf("Здоровье и медицина", "Магазины одежды"), crossing.map { it.text }.toSet())
        assertTrue(strip.endInclusive - strip.start >= analysis.lineHeight)
        assertTrue(crossing.size <= ColumnRegions.crossingTolerance(analysis.segments.size), "two crossings are within the tolerance")
        assertTrue(crossing.all { analysis.segments.indexOf(it) in analysis.layout.pairable }, "both names are pairable")

        assertTrue(analysis.layout.gutters.none { it.left < strip.endInclusive && it.right > strip.start }, "no gutter overlaps the strip")
    }

    @Test
    fun sideBySideTilesHaveOneRegionPerTileColumn() {
        val page = pxPage(
            pxLine("Такси", 40, 300, 250, 330), pxLine("5%", 420, 300, 470, 330),
            pxLine("Аптеки", 530, 300, 800, 330), pxLine("3%", 910, 300, 960, 330),
            pxLine("Отели", 40, 600, 220, 630), pxLine("7%", 420, 600, 470, 630),
            pxLine("Кафе и рестораны", 530, 600, 760, 630), pxLine("4%", 910, 600, 960, 630),
        )
        val analysis = PageAnalysis(page)
        assertEquals(3, analysis.layout.gutters.size, "inside each tile and between the tiles")
        assertColumns(
            analysis,
            listOf(
                listOf("Такси", "5%", "Отели", "7%"),
                listOf("Аптеки", "3%", "Кафе и рестораны", "4%"),
            ),
        )
    }

    @Test
    fun fullWidthLinesDoNotMergeColumnsAndAreNeverPaired() {
        for (case in listOf("tiles-missing-name", "tiles-missing-percent")) {
            val page = syntheticPage(case)
            val analysis = PageAnalysis(page)
            assertEquals(2, analysis.layout.regions.size, case)
            for (text in listOf(fullTop, fullBottom)) {
                assertEquals(-1, analysis.region(text), "$case: \"$text\" belongs to no region")
                assertTrue(analysis.pairTexts().none { it.first == text }, "$case: \"$text\" is never paired")
            }
            val parsed = names(CashbackParser.parse(page))
            assertFalse(fullTop in parsed || fullBottom in parsed, "$case: $parsed")
        }
    }

    @Test
    fun missingNameAndMissingPercentGridsHaveOneRegionPerColumnAndTwoCrossingLines() {
        val columns = mapOf(
            "tiles-missing-name" to listOf(listOf("Такси", "5%", "7%"), listOf("Аптеки", "3%", "Кафе и рестораны", "4%")),
            "tiles-missing-percent" to listOf(listOf("5%", "Такси", "Отели"), listOf("3%", "Аптеки", "4%", "Кафе и рестораны")),
        )
        for ((case, texts) in columns) {
            val analysis = PageAnalysis(syntheticPage(case))
            assertColumns(analysis, texts)
            val boundary = analysis.layout.gutters.single { it.right == analysis.layout.regions[1].left }
            val fullWidth = setOf(analysis.index(fullTop), analysis.index(fullBottom))
            assertEquals(fullWidth, boundary.crossing.toSet(), "$case: exactly the two full-width lines cross the column boundary")
            for (gutter in analysis.layout.gutters) assertEquals(fullWidth, gutter.crossing.toSet(), case)
        }
    }

    @Test
    fun pairabilityIsEvaluatedWithoutRegions() {
        // In tiles-missing-percent, "Отели" can only pair with the neighbouring tile's "4%".
        val fixture = PageAnalysis(syntheticPage("tiles-missing-percent"))
        val name = fixture.rect("Отели")
        val pairablePercents = fixture.segments.filter {
            it.kind is SegmentKind.BarePercent && LinePairing.canPair(name, it.rect, fixture.lineHeight)
        }
        assertEquals(listOf("4%"), pairablePercents.map { it.text })
        assertTrue(fixture.index("Отели") in fixture.layout.pairable)
        assertTrue(fixture.region("4%") != fixture.region("Отели"))
        assertFalse(fixture.crossesGutter("Отели"))

        // Here "Отели" reaches to 20 px from "4%", so the only strip between the tiles would cut through it.
        val row1 = listOf(
            pxLine("5%", 40, 300, 90, 330), pxLine("Такси", 150, 300, 400, 330),
            pxLine("3%", 530, 300, 580, 330), pxLine("Аптеки", 680, 300, 900, 330),
        )
        val orphan = pxLine("Отели", 150, 600, 510, 630)
        val neighbour = pxLine("Кафе и рестораны", 680, 600, 960, 630)

        val protected = PageAnalysis(pxPage(row1 + listOf(orphan, pxLine("4%", 530, 600, 580, 630), neighbour)))
        assertTrue(protected.index("Отели") in protected.layout.pairable)
        assertFalse(protected.crossesGutter("Отели"), "a pairable name is never crossed by a gutter")
        assertTrue(protected.region("Отели") >= 0)

        // Without the neighbouring percentage, "Отели" is not pairable, and the gutter may cross it.
        val unprotected = PageAnalysis(pxPage(row1 + listOf(orphan, neighbour)))
        assertFalse(unprotected.index("Отели") in unprotected.layout.pairable)
        assertTrue(unprotected.crossesGutter("Отели"))
        assertEquals(-1, unprotected.region("Отели"))
    }

    @Test
    fun twoCrossingLinesKeepTheGutterAndAThirdRemovesItOnASmallPage() {
        val lines = listOf(
            pxLine(fullTop, 40, 100, 960, 130),
            pxLine("Такси", 40, 300, 250, 330), pxLine("5%", 420, 300, 470, 330),
            pxLine("Аптеки", 530, 300, 800, 330), pxLine("3%", 910, 300, 960, 330),
            pxLine("7%", 420, 600, 470, 630),
            pxLine("Кафе и рестораны", 530, 600, 760, 630), pxLine("4%", 910, 600, 960, 630),
            pxLine(fullBottom, 40, 900, 960, 930),
        )
        val two = PageAnalysis(pxPage(lines))
        assertEquals(2, ColumnRegions.crossingTolerance(two.segments.size))
        assertEquals(2, two.layout.regions.size)

        val three = PageAnalysis(pxPage(lines + pxLine("Список обновляется каждый месяц", 40, 1100, 960, 1130)))
        assertEquals(2, ColumnRegions.crossingTolerance(three.segments.size))
        assertTrue(three.layout.gutters.isEmpty(), "three crossing lines exceed the tolerance")
        assertEquals(1, three.layout.regions.size)
    }

    @Test
    fun toleranceGrowsToTenPercentOnLargePages() {
        assertEquals(2, ColumnRegions.crossingTolerance(0))
        assertEquals(2, ColumnRegions.crossingTolerance(29))
        assertEquals(3, ColumnRegions.crossingTolerance(30))
        assertEquals(5, ColumnRegions.crossingTolerance(57))

        val tiles = (0 until 7).flatMap { row ->
            val top = 300 + row * 150
            listOf(
                pxLine("Категория А$row", 40, top, 250, top + 30), pxLine("${row + 1}%", 420, top, 470, top + 30),
                pxLine("Категория Б$row", 530, top, 800, top + 30), pxLine("${row + 2}%", 910, top, 960, top + 30),
            )
        }
        val fullWidth = listOf(100, 1500, 1600).map { top -> pxLine("Сноска внизу страницы $top", 40, top, 960, top + 30) }
        val analysis = PageAnalysis(pxPage(tiles + fullWidth))
        assertEquals(31, analysis.segments.size)
        assertEquals(3, ColumnRegions.crossingTolerance(analysis.segments.size))
        assertEquals(2, analysis.layout.regions.size, "three crossing lines are within 10% of 31 lines")
    }

    @Test
    fun unpairableStrayLinesDoNotCloseARegion() {
        // Percentages left of names: a stray caption far below sits in the left percentage band.
        val percentFirst = listOf(
            pxLine("5%", 40, 300, 90, 330), pxLine("Такси", 150, 300, 400, 330),
            pxLine("3%", 530, 300, 580, 330), pxLine("Аптеки", 680, 300, 900, 330),
            pxLine("7%", 40, 600, 90, 630), pxLine("Отели", 150, 600, 400, 630),
            pxLine("4%", 530, 600, 580, 630), pxLine("Кафе", 680, 600, 900, 630),
            pxLine("Акция", 40, 1200, 95, 1230),
        )
        // Names left of percentages: a stray percentage far below sits in the left name band.
        val nameFirst = listOf(
            pxLine("Такси", 40, 300, 250, 330), pxLine("5%", 420, 300, 470, 330),
            pxLine("Аптеки", 530, 300, 800, 330), pxLine("3%", 910, 300, 960, 330),
            pxLine("Отели", 40, 600, 220, 630), pxLine("7%", 420, 600, 470, 630),
            pxLine("Кафе", 530, 600, 760, 630), pxLine("4%", 910, 600, 960, 630),
            pxLine("10%", 40, 1200, 90, 1230),
        )
        for (lines in listOf(percentFirst, nameFirst)) {
            val page = pxPage(lines)
            val analysis = PageAnalysis(page)
            assertEquals(2, analysis.layout.regions.size, "${lines.last().text}: one region per tile column")
            assertEquals(
                listOf("Такси" to "5", "Аптеки" to "3", "Отели" to "7", "Кафе" to "4"),
                namesAndPercents(CashbackParser.parse(page)),
                lines.last().text,
            )
        }
    }

    @Test
    fun incompleteTileInASingleRowNeverLendsItsLineToANeighbour() {
        // Names first; the middle tile's name is missing and its "3%" is nearer "Аптеки" than "7%" is.
        val missingName = pxPage(
            pxLine("Такси", 40, 300, 200, 330), pxLine("5%", 280, 300, 330, 330),
            pxLine("3%", 600, 300, 650, 330),
            pxLine("Аптеки", 700, 300, 850, 330), pxLine("7%", 920, 300, 970, 330),
        )
        assertEquals(listOf("Такси" to "5", "Аптеки" to "7"), namesAndPercents(CashbackParser.parse(missingName)))

        // Percentages first; the middle tile's percentage is missing and "Аптеки" is nearer "7%" than "Отели" is.
        val missingPercent = pxPage(
            pxLine("5%", 40, 300, 90, 330), pxLine("Такси", 150, 300, 300, 330),
            pxLine("Аптеки", 350, 300, 500, 330),
            pxLine("7%", 560, 300, 610, 330), pxLine("Отели", 680, 300, 830, 330),
        )
        assertEquals(listOf("Такси" to "5", "Отели" to "7"), namesAndPercents(CashbackParser.parse(missingPercent)))
    }

    @Test
    fun incompleteTileAtARowEdgeNeverLendsItsLineToANeighbour() {
        // Tiles 380 px apart; a tile's own lines are 60 px apart, neighbouring tiles' lines 110 px.
        // Names first, the first tile's name is missing: "5% | Такси 3% | Аптеки 7%".
        val leadingName = pxPage(
            pxLine("5%", 40, 300, 90, 330),
            pxLine("Такси", 200, 300, 360, 330), pxLine("3%", 420, 300, 470, 330),
            pxLine("Аптеки", 580, 300, 740, 330), pxLine("7%", 800, 300, 850, 330),
        )
        assertEquals(listOf("Такси" to "3", "Аптеки" to "7"), namesAndPercents(CashbackParser.parse(leadingName)))

        // Percentages first, the last tile's name is missing: the same five bands, mirrored gaps.
        val trailingName = pxPage(
            pxLine("5%", 40, 300, 90, 330), pxLine("Такси", 150, 300, 310, 330),
            pxLine("3%", 420, 300, 470, 330), pxLine("Аптеки", 530, 300, 690, 330),
            pxLine("7%", 800, 300, 850, 330),
        )
        assertEquals(listOf("Такси" to "5", "Аптеки" to "3"), namesAndPercents(CashbackParser.parse(trailingName)))

        // Names first, the last tile's percentage is missing: "Такси 5% | Аптеки 3% | Отели".
        val trailingPercent = pxPage(
            pxLine("Такси", 40, 300, 200, 330), pxLine("5%", 260, 300, 310, 330),
            pxLine("Аптеки", 420, 300, 580, 330), pxLine("3%", 640, 300, 690, 330),
            pxLine("Отели", 800, 300, 960, 330),
        )
        assertEquals(listOf("Такси" to "5", "Аптеки" to "3"), namesAndPercents(CashbackParser.parse(trailingPercent)))

        // Percentages first, the first tile's percentage is missing: "Такси | 3% Аптеки | 7% Отели".
        val leadingPercent = pxPage(
            pxLine("Такси", 40, 300, 200, 330),
            pxLine("3%", 310, 300, 360, 330), pxLine("Аптеки", 420, 300, 580, 330),
            pxLine("7%", 690, 300, 740, 330), pxLine("Отели", 800, 300, 960, 330),
        )
        assertEquals(listOf("Аптеки" to "3", "Отели" to "7"), namesAndPercents(CashbackParser.parse(leadingPercent)))
    }

    @Test
    fun bandHoldingOnlyUnpairableLinesDoesNotOpenATile() {
        // A stray percentage far below forms a band of its own, left of "5% | Такси 3% | Аптеки 7%".
        val nameFirst = pxPage(
            pxLine("10%", 10, 1200, 50, 1230),
            pxLine("5%", 120, 300, 160, 330),
            pxLine("Такси", 270, 300, 410, 330), pxLine("3%", 470, 300, 510, 330),
            pxLine("Аптеки", 620, 300, 760, 330), pxLine("7%", 820, 300, 860, 330),
        )
        assertEquals(listOf("Такси" to "3", "Аптеки" to "7"), namesAndPercents(CashbackParser.parse(nameFirst)))

        // Mirrored, percentages first: the same stray band left of "Такси | 3% Аптеки | 7% Отели".
        val percentFirst = pxPage(
            pxLine("10%", 10, 1200, 50, 1230),
            pxLine("Такси", 120, 300, 260, 330),
            pxLine("3%", 370, 300, 410, 330), pxLine("Аптеки", 470, 300, 610, 330),
            pxLine("7%", 720, 300, 760, 330), pxLine("Отели", 820, 300, 960, 330),
        )
        assertEquals(listOf("Аптеки" to "3", "Отели" to "7"), namesAndPercents(CashbackParser.parse(percentFirst)))
    }

    @Test
    fun unpairableLineBetweenTwoTilesWidensTheGapItSitsIn() {
        // Names first, "5% | Такси 3% | Аптеки 7%": a stray percentage far below sits between "5%" and
        // "Такси". The gutters beside it are narrow, but "5%" is 140 px from "Такси" while "3%" is
        // 70 px from "Аптеки", so the percentage-first reading must not win.
        val page = pxPage(
            pxLine("5%", 40, 300, 90, 330),
            pxLine("10%", 120, 1200, 170, 1230),
            pxLine("Такси", 230, 300, 390, 330), pxLine("3%", 450, 300, 500, 330),
            pxLine("Аптеки", 570, 300, 730, 330), pxLine("7%", 790, 300, 840, 330),
        )
        assertEquals(5, PageAnalysis(page).layout.gutters.size, "the stray percentage forms a band of its own")
        assertEquals(listOf("Такси" to "3", "Аптеки" to "7"), namesAndPercents(CashbackParser.parse(page)))
    }

    @Test
    fun evenlySpacedRowWithAnEdgeTileIncompleteIsNotCrossPaired() {
        // Every gap is 80 px, so both tile orders read equally well; no reading may win by accident.
        val page = pxPage(
            pxLine("5%", 40, 300, 90, 330), pxLine("Такси", 170, 300, 330, 330),
            pxLine("3%", 410, 300, 460, 330), pxLine("Аптеки", 540, 300, 700, 330),
            pxLine("7%", 780, 300, 830, 330),
        )
        val analysis = PageAnalysis(page)
        assertEquals(5, analysis.layout.regions.size, "the bands split wherever either reading splits them")
        assertEquals(emptyList(), namesAndPercents(CashbackParser.parse(page)))
    }

    @Test
    fun pageWithoutPercentagesIsOneRegion() {
        val analysis = PageAnalysis(syntheticPage("no-categories"))
        assertTrue(analysis.layout.gutters.isEmpty())
        assertEquals(1, analysis.layout.regions.size)
    }
}
