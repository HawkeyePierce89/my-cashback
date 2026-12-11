package ws.karmanov.mycashback.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NameContinuationTest {

    /** The upper line of every two-line layout: 40 px high, at 40..400 × 100..140 px. */
    private val upper = pxLine("Связь, интернет", 40, 100, 400, 140)

    private fun analysis(vararg lines: OcrLine): PageAnalysis {
        val analysis = PageAnalysis(pxPage(*lines))
        assertTrue(analysis.layout.regionOf.all { it >= 0 }, "every segment of the layout is in a region")
        return analysis
    }

    /** The merged segments of a page laid out by the real classifier and column layout. */
    private fun merged(vararg lines: OcrLine): List<Segment> {
        val analysis = analysis(*lines)
        return NameContinuation.merge(analysis.segments, analysis.layout.regionOf).segments
    }

    /** The names of the merged name-bearing segments, top to bottom. */
    private fun mergedNames(vararg lines: OcrLine): List<String> = merged(*lines).mapNotNull {
        when (val kind = it.kind) {
            is SegmentKind.NameCandidate -> kind.name
            is SegmentKind.Entry -> kind.name
            else -> null
        }
    }

    private val joined = listOf("Связь, интернет и телевидение")
    private val separate = listOf("Связь, интернет", "и телевидение")

    private fun parsed(vararg lines: OcrLine) = namesAndPercents(CashbackParser.parse(pxPage(*lines)))

    // --- pairwise conditions at their boundaries ------------------------------------------------

    @Test
    fun heightRatioOfOneAndAQuarterJoinsAndMoreDoesNot() {
        assertEquals(joined, mergedNames(upper, pxLine("и телевидение", 40, 140, 360, 190)), "50 / 40 = 1.25")
        assertEquals(separate, mergedNames(upper, pxLine("и телевидение", 40, 140, 360, 192)), "52 / 40 = 1.3")
        assertEquals(separate, mergedNames(pxLine("Связь, интернет", 40, 100, 400, 152), pxLine("и телевидение", 40, 152, 360, 192)), "either way round")
    }

    @Test
    fun gapOfHalfTheLargerHeightJoinsAndMoreDoesNot() {
        assertEquals(joined, mergedNames(upper, pxLine("и телевидение", 40, 160, 360, 200)), "20 px = 0.5 h")
        assertEquals(separate, mergedNames(upper, pxLine("и телевидение", 40, 162, 360, 202)), "22 px = 0.55 h")
        assertEquals(joined, mergedNames(upper, pxLine("и телевидение", 40, 140, 360, 180)), "touching boxes")
    }

    @Test
    fun subtitleWiderThanTheRowPlusItsFirstWordDoesNotJoin() {
        // The geometry of the real "2% Все покупки" row and its caption, with a caption that is no noise phrase:
        // every other condition holds, but "По" would have fitted after "Все покупки".
        val names = mergedNames(pxLine("2% Все покупки", 40, 100, 330, 134), pxLine("По кредитной карте", 40, 140, 410, 168))
        assertEquals(listOf("Все покупки", "По кредитной карте"), names)
    }

    @Test
    fun widerLowerLineJoinsWhenItsFirstWordWouldNotHaveFitted() {
        // "интернетом" takes about 227 of the lower line's 340 px; 120 + 227 px is more than 340 px.
        val names = mergedNames(pxLine("Связь,", 40, 100, 160, 140), pxLine("интернетом и ТВ", 40, 145, 380, 185))
        assertEquals(listOf("Связь, интернетом и ТВ"), names)
    }

    @Test
    fun lowerEntryIsMeasuredByItsNameNotByItsPercentage() {
        // Measured as a whole line, "5%" would be the first word and would have fitted after "Связь,";
        // measured by its name part, "интернет" (about 170 of its 276 px) would not have.
        assertEquals(listOf("Связь, интернет и ТВ" to "5"), parsed(pxLine("Связь,", 40, 100, 160, 140), pxLine("5% интернет и ТВ", 40, 145, 380, 185)))
    }

    @Test
    fun upperEntryIsMeasuredByItsNameWhenTheLowerLineAlignsOnlyWithTheName() {
        // The caption starts under "Все", not under "2%", so the percentage is outside its text box: "Все покупки"
        // (about 228 px) plus "По" (about 33 px) is narrower than the 300 px caption, while the whole row is not.
        val names = mergedNames(pxLine("2% Все покупки", 40, 100, 330, 134), pxLine("По кредитной карте", 102, 140, 402, 168))
        assertEquals(listOf("Все покупки", "По кредитной карте"), names)
    }

    @Test
    fun upperEntryIsMeasuredWholeWhenTheLowerLineStartsUnderItsPercentage() {
        // The same caption under "2%": the percentage takes room on the upper line, and "По" would not have fitted.
        val names = mergedNames(pxLine("2% Все покупки", 40, 100, 330, 134), pxLine("По кредитной карте", 40, 140, 340, 168))
        assertEquals(listOf("Все покупки По кредитной карте"), names)
    }

    @Test
    fun lowerCandidateIsMeasuredByItsNameNotByItsQualifier() {
        // Measured as a whole line, "интернет" (about 151 of its 340 px) would have fitted after "Связь и";
        // the limit is no part of the name, and a one-word name never fits.
        assertEquals(listOf("Связь и интернет"), mergedNames(pxLine("Связь и", 40, 100, 160, 140), pxLine("интернет до 3000 ₽", 40, 145, 380, 185)))
    }

    @Test
    fun overlappingBoxesDoNotJoin() {
        assertEquals(separate, mergedNames(upper, pxLine("и телевидение", 40, 130, 360, 170)))
    }

    @Test
    fun leftEdgesWithinHalfTheLargerHeightJoinAndFurtherDoNot() {
        // Centres differ by about 40 px, so only the left edges can align.
        assertEquals(joined, mergedNames(upper, pxLine("и телевидение", 60, 145, 300, 185)), "20 px = 0.5 h")
        assertEquals(separate, mergedNames(upper, pxLine("и телевидение", 62, 145, 300, 185)), "22 px = 0.55 h")
    }

    @Test
    fun centredLinesJoin() {
        val centred = pxLine("Связь, интернет", 300, 100, 700, 140)
        assertEquals(joined, mergedNames(centred, pxLine("и телевидение", 400, 145, 600, 185)), "centres equal, left edges 100 px apart")
        assertEquals(separate, mergedNames(centred, pxLine("и телевидение", 422, 145, 622, 185)), "centres 22 px apart")
    }

    @Test
    fun brightnessDifferenceOfATenthJoinsAndMoreDoesNot() {
        assertEquals(joined, mergedNames(upper, pxLine("и телевидение", 40, 145, 360, 185, brightness = 0.7)), "0.8 vs 0.7")
        assertEquals(separate, mergedNames(upper, pxLine("и телевидение", 40, 145, 360, 185, brightness = 0.65)), "0.8 vs 0.65")
        assertEquals(joined, mergedNames(upper, pxLine("и телевидение", 40, 145, 360, 185, brightness = null)), "one brightness absent")
    }

    @Test
    fun fragmentsInDifferentRegionsOrInNoRegionDoNotJoin() {
        val analysis = analysis(upper, pxLine("и телевидение", 40, 145, 360, 185))
        assertEquals(2, NameContinuation.merge(analysis.segments, listOf(0, 1)).segments.size, "different regions")
        assertEquals(2, NameContinuation.merge(analysis.segments, listOf(-1, -1)).segments.size, "no region")
        assertEquals(1, NameContinuation.merge(analysis.segments, listOf(3, 3)).segments.size, "the same region")
    }

    @Test
    fun mergedSegmentKeepsTheRegionOfItsFragments() {
        val analysis = analysis(upper, pxLine("и телевидение", 40, 145, 360, 185), pxLine("Такси", 40, 600, 200, 640))
        val result = NameContinuation.merge(analysis.segments, listOf(2, 2, 5))
        assertEquals(listOf(2, 5), result.regionOf)
        assertEquals(listOf("Связь, интернет и телевидение", "Такси"), result.segments.map { (it.kind as SegmentKind.NameCandidate).name })
    }

    // --- chains ---------------------------------------------------------------------------------

    @Test
    fun twoPercentageBearingLinesDoNotJoin() {
        assertEquals(listOf("Такси", "Аптеки"), mergedNames(pxLine("Такси 5%", 40, 100, 300, 140), pxLine("Аптеки 3%", 40, 145, 300, 185)))
    }

    @Test
    fun nameBetweenTwoEntriesJoinsOnlyOneOfThem() {
        val result = parsed(pxLine("Такси 5%", 40, 100, 300, 140), pxLine("и каршеринг", 40, 145, 300, 185), pxLine("Аптеки 3%", 40, 190, 300, 230))
        assertEquals(listOf("Такси и каршеринг" to "5", "Аптеки" to "3"), result)
    }

    @Test
    fun aFourthLineIsNotChained() {
        val names = mergedNames(
            pxLine("Первая строка", 40, 100, 400, 140),
            pxLine("вторая строка", 40, 145, 400, 185),
            pxLine("третья строка", 40, 190, 400, 230),
            pxLine("четвёртая", 40, 235, 400, 275),
        )
        assertEquals(listOf("Первая строка вторая строка третья строка", "четвёртая"), names)
    }

    @Test
    fun theSmallestGapWinsAmongSeveralLowerFragments() {
        // Both lower lines qualify: "и связь" by its left edge, "Аптеки" by its centre (220 px). The two
        // overlap vertically, so whichever does not join stays on its own.
        val nearLeft = mergedNames(upper, pxLine("и связь", 40, 150, 150, 190), pxLine("Аптеки", 170, 155, 270, 195))
        assertEquals(listOf("Связь, интернет и связь", "Аптеки"), nearLeft, "10 px beats 15 px")
        val nearCentre = mergedNames(upper, pxLine("и связь", 40, 155, 150, 195), pxLine("Аптеки", 170, 150, 270, 190))
        assertEquals(listOf("Связь, интернет Аптеки", "и связь"), nearCentre, "10 px beats 15 px")
    }

    @Test
    fun theSmallestAlignmentOffsetBreaksAGapTie() {
        val names = mergedNames(upper, pxLine("и связь", 40, 150, 150, 190), pxLine("Аптеки", 175, 150, 275, 190))
        assertEquals(listOf("Связь, интернет и связь", "Аптеки"), names, "0 px left offset beats a 5 px centre offset")
    }

    @Test
    fun mergedSegmentCombinesBoxesConfidenceAndBrightness() {
        val segment = merged(
            pxLine("Связь, интернет", 40, 100, 400, 140, brightness = 0.8),
            pxLine("и телевидение", 40, 145, 360, 185, brightness = 0.7),
        ).single()
        assertEquals("Связь, интернет и телевидение", segment.text)
        assertEquals(40.0, segment.rect.left, 1e-9)
        assertEquals(100.0, segment.rect.top, 1e-9)
        assertEquals(400.0, segment.rect.right, 1e-9)
        assertEquals(185.0, segment.rect.bottom, 1e-9)
        assertEquals(0.75, segment.brightness!!, 1e-9)
        assertEquals(0.99, segment.confidence, 1e-9)
        val kind = assertIs<SegmentKind.NameCandidate>(segment.kind)
        assertEquals(categoryKey("Связь, интернет и телевидение"), kind.key)
    }

    @Test
    fun mergedBrightnessIsAbsentWhenNoFragmentHasOne() {
        val segment = merged(
            pxLine("Связь, интернет", 40, 100, 400, 140, brightness = null),
            pxLine("и телевидение", 40, 145, 360, 185, brightness = null),
        ).single()
        assertNull(segment.brightness)
    }

    @Test
    fun percentageOnTheContinuationMakesAnEntry() {
        val segment = merged(upper, pxLine("и ТВ 5%", 40, 145, 200, 185)).single()
        val entry = assertIs<SegmentKind.Entry>(segment.kind)
        assertEquals("Связь, интернет и ТВ", entry.name)
        assertEquals("5", entry.percent.value)
        assertEquals(categoryKey("Связь, интернет и ТВ"), entry.key)
    }

    @Test
    fun upToIsCarriedFromThePercentageBearingFragment() {
        val segment = merged(pxLine("до 5% Связь, интернет", 40, 100, 400, 140), pxLine("и телевидение", 40, 145, 360, 185)).single()
        val entry = assertIs<SegmentKind.Entry>(segment.kind)
        assertEquals("Связь, интернет и телевидение", entry.name)
        assertTrue(entry.upTo)
    }

    // --- captions -----------------------------------------------------------------------------

    @Test
    fun noiseLimitAndConditionCaptionsAreNotMerged() {
        for (caption in listOf("Подробнее", "до 3000 ₽ в месяц", "Только по кредитной карте")) {
            assertEquals(listOf("Такси"), mergedNames(pxLine("Такси", 40, 100, 300, 140), pxLine(caption, 40, 145, 360, 185)), caption)
            assertEquals(
                listOf("Такси" to "5"),
                parsed(pxLine("Такси", 40, 100, 300, 140), pxLine(caption, 40, 145, 360, 185), pxLine("5%", 900, 100, 960, 140)),
                caption,
            )
        }
    }

    // --- line-break hyphens -------------------------------------------------------------------

    @Test
    fun hyphenJoinsStackedCandidatesWithoutASpace() {
        val result = parsed(
            pxLine("Развле-", 40, 100, 240, 140),
            pxLine("чения", 40, 145, 200, 185),
            pxLine("5%", 40, 200, 100, 240),
        )
        assertEquals(listOf("Развлечения" to "5"), result)
    }

    @Test
    fun hyphenJoinsAnEntryWithPercentageFirst() {
        // The continuation sits under the name part (from 118 px), not under the percentage.
        assertEquals(listOf("Развлечения" to "5"), parsed(pxLine("5% Развле-", 40, 100, 300, 140), pxLine("чения", 118, 145, 260, 185)))
    }

    @Test
    fun hyphenJoinsAnEntryWithPercentageAfterTheName() {
        assertEquals(listOf("Развлечения" to "5"), parsed(pxLine("Развле- 5%", 40, 100, 300, 140), pxLine("чения", 40, 145, 200, 185)))
    }

    @Test
    fun hyphenOfAKnownCompoundNameIsKept() {
        val cinema = parsed(pxLine("Онлайн-", 40, 100, 260, 140), pxLine("кинотеатры", 40, 145, 360, 185), pxLine("5%", 40, 200, 100, 240))
        assertEquals(listOf("Онлайн-кинотеатры" to "5"), cinema)
        val fitness = parsed(pxLine("Фитнес- 3%", 40, 100, 300, 140), pxLine("клубы", 40, 145, 200, 185))
        assertEquals(listOf("Фитнес-клубы" to "3"), fitness)
    }

    @Test
    fun hyphenIsDroppedWhenBothSpellingsAreUnknown() {
        assertEquals(listOf("Абвгдежз" to "5"), parsed(pxLine("Абвг-", 40, 100, 200, 140), pxLine("дежз", 40, 145, 200, 185), pxLine("5%", 40, 200, 100, 240)))
    }

    @Test
    fun spacedDashJoinsWithASpace() {
        assertEquals(listOf("Кафе бар" to "5"), parsed(pxLine("Кафе -", 40, 100, 200, 140), pxLine("бар", 40, 145, 120, 185), pxLine("5%", 900, 120, 960, 160)))
    }

    @Test
    fun unicodeHyphenIsDroppedWhenJoining() {
        assertEquals(listOf("Развлечения" to "5"), parsed(pxLine("Развле‐ 5%", 40, 100, 300, 140), pxLine("чения", 40, 145, 200, 185)))
    }

    @Test
    fun shortWordTailJoinsUnderAHyphen() {
        assertEquals(listOf("Аптеки" to "3"), parsed(pxLine("Апте-", 40, 100, 200, 140), pxLine("ки", 40, 145, 100, 185), pxLine("3%", 40, 200, 100, 240)))
        assertEquals(listOf("Супермаркеты" to "5"), parsed(pxLine("5% Супермарке-", 40, 100, 400, 140), pxLine("ты", 118, 145, 180, 185)))
    }

    @Test
    fun wordTailWithoutAHyphenAboveIsDropped() {
        val segments = merged(upper, pxLine("ки", 40, 145, 100, 185))
        assertEquals(listOf("Связь, интернет"), segments.map { (it.kind as SegmentKind.NameCandidate).name })
        assertEquals(listOf("Аптеки" to "3"), parsed(pxLine("Аптеки 3%", 40, 100, 300, 140), pxLine("ки", 40, 145, 100, 185)))
    }

    @Test
    fun wordTailNeverStartsAChain() {
        val segments = merged(pxLine("Апте-", 40, 100, 200, 140), pxLine("ки", 40, 145, 100, 185), pxLine("ты", 40, 190, 100, 230))
        assertEquals(listOf("Аптеки"), segments.map { (it.kind as SegmentKind.NameCandidate).name })
    }

    @Test
    fun mergedFragmentTakesTheHyphenFlagOfItsLowestFragment() {
        val names = merged(
            pxLine("Очень длинное", 40, 100, 400, 140),
            pxLine("развле-", 40, 145, 260, 185),
            pxLine("чение", 40, 190, 200, 230),
        )
        assertEquals("Очень длинное развлечение", (names.single().kind as SegmentKind.NameCandidate).name)
        val open = merged(pxLine("Очень длинное", 40, 100, 400, 140), pxLine("развле-", 40, 145, 260, 185)).single()
        assertTrue((open.kind as SegmentKind.NameCandidate).endsWithHyphen)
    }
}
