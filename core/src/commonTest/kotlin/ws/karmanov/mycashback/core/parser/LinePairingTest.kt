package ws.karmanov.mycashback.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinePairingTest {

    private val stackedNames = listOf("Такси" to "5%", "Кафе и рестораны" to "3%", "Аптеки" to "4%", "Одежда и обувь" to "2%", "Отели" to "7%")

    private fun rect(left: Int, top: Int, right: Int, bottom: Int) =
        Rect(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())

    private fun name(text: String, rect: Rect) =
        Segment(text, rect, 0.99, 0.8, SegmentKind.NameCandidate(text, categoryKey(text)))

    private fun percent(text: String, rect: Rect) =
        Segment(text, rect, 0.99, 0.8, SegmentKind.BarePercent(Percent.parse(text.removeSuffix("%"))!!, upTo = false))

    // --- shapes ------------------------------------------------------------------------------

    @Test
    fun sameRowNeedsHalfOfTheSmallerHeight() {
        val line = rect(0, 100, 200, 130)
        assertTrue(LinePairing.sameRow(line, rect(300, 115, 350, 145)), "15 of 30 px overlap")
        assertFalse(LinePairing.sameRow(line, rect(300, 116, 350, 146)), "14 of 30 px overlap")
        assertTrue(LinePairing.sameRow(line, rect(300, 120, 350, 130)), "a 10 px box fully inside")
        assertTrue(LinePairing.sameRow(rect(300, 115, 350, 145), line), "symmetric")
    }

    @Test
    fun stackNeedsAlignmentAndAGapOfAtMostOneAndAHalfLines() {
        val upper = rect(100, 100, 300, 130)
        val lineHeight = 30.0
        assertTrue(LinePairing.stacks(upper, rect(250, 175, 290, 205), lineHeight), "overlapping horizontally, 45 px gap")
        assertFalse(LinePairing.stacks(upper, rect(250, 176, 290, 206), lineHeight), "46 px gap")
        assertTrue(LinePairing.stacks(upper, rect(70, 150, 95, 180), lineHeight), "left edges 30 px apart")
        assertFalse(LinePairing.stacks(upper, rect(320, 150, 360, 180), lineHeight), "no overlap and left edges 220 px apart")
        assertFalse(LinePairing.stacks(rect(250, 175, 290, 205), upper, lineHeight), "the upper box must be above")
        assertTrue(LinePairing.canPair(rect(250, 175, 290, 205), upper, lineHeight), "canPair accepts either stacking order")
    }

    // --- evenly spaced stacks ------------------------------------------------------------------

    @Test
    fun evenlySpacedNameAboveListPairsEveryRow() {
        val analysis = PageAnalysis(syntheticPage("stacked-name-above"))
        assertEquals(StackDirection.NAME_ABOVE, analysis.pairing().direction)
        assertEquals(stackedNames.toSet(), analysis.pairTexts())
    }

    @Test
    fun evenlySpacedPercentAboveListPairsEveryRow() {
        val analysis = PageAnalysis(syntheticPage("stacked-percent-above"))
        assertEquals(StackDirection.PERCENT_ABOVE, analysis.pairing().direction)
        assertEquals(stackedNames.toSet(), analysis.pairTexts())
    }

    @Test
    fun headingAboveAPercentAboveListDoesNotFlipTheDirection() {
        // The heading is 36 px above the first percentage, so name-above can match it too and reach
        // the same pair count; the smaller total gap keeps percent-above.
        val lines = mutableListOf(pxLine("Кешбэк в этом месяце", 40, 34, 500, 64))
        stackedNames.forEachIndexed { i, (name, pct) ->
            val top = 100 + i * 90
            lines += pxLine(pct, 40, top, 90, top + 30)
            lines += pxLine(name, 40, top + 45, 300, top + 75)
        }
        val analysis = PageAnalysis(pxPage(lines))
        assertTrue(analysis.index("Кешбэк в этом месяце") in analysis.layout.pairable, "the heading can pair")
        assertEquals(StackDirection.PERCENT_ABOVE, analysis.pairing().direction)
        assertEquals(stackedNames.toSet(), analysis.pairTexts())
    }

    @Test
    fun captionUnderANameAboveListDoesNotFlipTheDirection() {
        val analysis = PageAnalysis(syntheticPage("noise-mix"))
        assertTrue(analysis.index("Начисляется раз в месяц") in analysis.layout.pairable, "the caption can pair")
        assertEquals(StackDirection.NAME_ABOVE, analysis.pairing().direction)
        assertEquals(
            setOf("Такси" to "5%", "Кафе и рестораны" to "3%", "Аптеки" to "4%", "Все покупки" to "1%"),
            analysis.pairTexts(),
        )
    }

    @Test
    fun equalGapsInBothDirectionsKeepNamesAbove() {
        // The percentage is 30 px below one name and 30 px above the other: both directions find one
        // pair with the same total gap, and the tie goes to names above.
        val analysis = PageAnalysis(
            pxPage(
                pxLine("Такси", 40, 100, 300, 130),
                pxLine("5%", 40, 160, 90, 190),
                pxLine("Аптеки", 40, 220, 300, 250),
            ),
        )
        assertEquals(StackDirection.NAME_ABOVE, analysis.pairing().direction)
        assertEquals(setOf("Такси" to "5%"), analysis.pairTexts())
    }

    // --- same row ----------------------------------------------------------------------------------

    @Test
    fun sameRowPairsInEitherHorizontalOrder() {
        assertEquals(
            setOf("Аптеки" to "3%", "Кафе и рестораны" to "5%", "Такси" to "7%", "Все покупки" to "1%"),
            PageAnalysis(syntheticPage("separate-percent-right")).pairTexts(),
        )
        assertEquals(
            setOf("Такси" to "5%", "Аптеки" to "3%", "Медицинские услуги" to "2%", "Отели" to "10%"),
            PageAnalysis(syntheticPage("separate-percent-left")).pairTexts(),
        )
    }

    @Test
    fun eachNameAndPercentageIsUsedAtMostOnce() {
        val segments = listOf(
            name("Такси", rect(40, 100, 200, 130)),
            percent("5%", rect(240, 100, 290, 130)),
            name("Аптеки", rect(340, 100, 500, 130)),
        )
        val pairing = LinePairing.pair(segments, listOf(0, 0, 0), 30.0)
        assertEquals(listOf(LinePair(name = 0, percent = 1)), pairing.pairs, "the closer name wins, the other stays unpaired")

        val twoPercents = listOf(
            percent("5%", rect(40, 100, 90, 130)),
            name("Такси", rect(130, 100, 300, 130)),
            percent("7%", rect(320, 100, 370, 130)),
        )
        assertEquals(listOf(LinePair(name = 1, percent = 2)), LinePairing.pair(twoPercents, listOf(0, 0, 0), 30.0).pairs)
    }

    // --- regions -----------------------------------------------------------------------------------

    @Test
    fun percentageNeverPairsAcrossARegionBoundary() {
        val sameRow = listOf(name("Такси", rect(40, 100, 200, 130)), percent("5%", rect(240, 100, 290, 130)))
        assertEquals(1, LinePairing.pair(sameRow, listOf(0, 0), 30.0).pairs.size)
        assertTrue(LinePairing.pair(sameRow, listOf(0, 1), 30.0).pairs.isEmpty(), "same row across regions")
        assertTrue(LinePairing.pair(sameRow, listOf(-1, 0), 30.0).pairs.isEmpty(), "a name in no region")

        val stacked = listOf(name("Такси", rect(40, 100, 200, 130)), percent("5%", rect(40, 145, 90, 175)))
        assertEquals(1, LinePairing.pair(stacked, listOf(0, 0), 30.0).pairs.size)
        assertTrue(LinePairing.pair(stacked, listOf(0, 1), 30.0).pairs.isEmpty(), "stacked across regions")

        val reversed = listOf(percent("5%", rect(40, 100, 90, 130)), name("Такси", rect(40, 145, 200, 175)))
        assertTrue(LinePairing.pair(reversed, listOf(1, 0), 30.0).pairs.isEmpty(), "percent above, across regions")
    }

    @Test
    fun staggeredTilesNeverCrossPairEvenThoughTheNeighbourIsCloser() {
        val analysis = PageAnalysis(syntheticPage("tiles-3col"))
        // Precondition: "5%" shares its row with the next column's name, 33 px away; its own name is 42 px above.
        val pct = analysis.rect("5%")
        assertTrue(LinePairing.sameRow(pct, analysis.rect("Кафе и рестораны")))
        assertTrue(LinePairing.horizontalGap(pct, analysis.rect("Кафе и рестораны")) < LinePairing.verticalGap(analysis.rect("Такси"), pct))

        assertEquals(
            setOf("Такси" to "5%", "Аптеки" to "3%", "Кафе и рестораны" to "4%", "Отели" to "7%", "Одежда и обувь" to "2%", "Кино" to "6%"),
            analysis.pairTexts(),
        )
        for (pair in analysis.pairing().pairs) {
            assertEquals(analysis.layout.regionOf[pair.name], analysis.layout.regionOf[pair.percent])
        }
    }

    @Test
    fun withoutRegionsTheStaggeredTilesWouldCrossPair() {
        // Shows that the regions are what keeps tiles-3col correct: one region for everything cross-pairs.
        val analysis = PageAnalysis(syntheticPage("tiles-3col"))
        val oneRegion = LinePairing.pair(analysis.segments, List(analysis.segments.size) { 0 }, analysis.lineHeight)
        val texts = oneRegion.pairs.map { analysis.segments[it.name].text to analysis.segments[it.percent].text }
        assertTrue("Кафе и рестораны" to "5%" in texts, texts.toString())
    }
}
