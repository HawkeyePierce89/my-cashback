package ws.karmanov.mycashback.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PercentMatcherTest {

    private fun single(text: String): PercentMatch {
        val matches = PercentMatcher.findAll(text)
        assertEquals(1, matches.size, "expected exactly one percentage in \"$text\", got $matches")
        return matches.single()
    }

    private fun values(text: String): List<String> = PercentMatcher.findAll(text).map { it.percent.value }

    @Test
    fun recognisesPlainAndSpacedFormats() {
        assertEquals("5", single("5%").percent.value)
        assertEquals("5", single("5 %").percent.value)
        assertEquals("5", single("5 %").percent.value)
        assertEquals("1.5", single("1,5%").percent.value)
        assertEquals("1.5", single("1.5%").percent.value)
    }

    @Test
    fun recognisesUpToInAnyCaseAndSpacing() {
        for (text in listOf("до 7%", "до 7 %", "ДО 7%", "До 7%", "до7%")) {
            val match = single(text)
            assertEquals("7", match.percent.value, text)
            assertTrue(match.upTo, "upTo for \"$text\"")
            assertEquals(0, match.start, "the match of \"$text\" starts at \"до\"")
            assertEquals(text.length, match.end, text)
        }
    }

    @Test
    fun upToFlagIsFalseWithoutDo() {
        assertEquals(false, single("7%").upTo)
        assertEquals(false, single("Такси 7%").upTo)
    }

    @Test
    fun upToOnlyAsWholeWord() {
        // "подо" ends in "до" but is not the word "до".
        val match = single("подо 7%")
        assertEquals(false, match.upTo)
        assertEquals(5, match.start)
        // A digit before "до" also breaks the word.
        assertEquals(false, single("1до 7%").upTo)
        // "до" separated from the number by another word is not an up-to marker.
        assertEquals(false, single("до кафе 7%").upTo)
    }

    @Test
    fun percentageAtStartEndAndMiddle() {
        val start = single("5% Такси")
        assertEquals(0 until 2, start.start until start.end)
        val end = single("Такси 5%")
        assertEquals(6 until 8, end.start until end.end)
        val middle = single("Кафе 3% рестораны")
        assertEquals("3", middle.percent.value)
        assertEquals(5 until 7, middle.start until middle.end)
    }

    @Test
    fun keepsExactDecimals() {
        assertEquals("1.5", single("1,5%").percent.value)
        assertEquals("1.125", single("1,125%").percent.value)
        assertEquals("0.375", single("0.375%").percent.value)
        assertEquals("100", single("100%").percent.value)
        assertEquals("5", single("05%").percent.value)
    }

    @Test
    fun equalityIsExactOnTheCanonicalValue() {
        assertEquals(single("1.50%").percent, single("1.5%").percent)
        assertEquals(single("1,5%").percent, single("1.5%").percent)
        assertEquals(Percent.parse("1.5"), single("1.50%").percent)
        assertNotEquals(single("1.5%").percent, single("1.51%").percent)
        assertEquals("1.5", single("1.50%").percent.toString())
    }

    @Test
    fun takesCompleteNumericTokensOnly() {
        assertEquals(listOf("1.125"), values("1.125%"))
        assertEquals(emptyList(), values("2025%"))
        assertEquals(emptyList(), values("1.2.3%"))
        assertEquals(emptyList(), values("1,2,3%"))
        assertEquals(emptyList(), values("Акция 2025%"))
    }

    @Test
    fun rejectsOutOfRangeValuesAndTextWithoutPercentSign() {
        assertEquals(emptyList(), values("0%"))
        assertEquals(emptyList(), values("0,00%"))
        assertEquals(emptyList(), values("150%"))
        assertEquals(emptyList(), values("100.5%"))
        assertEquals(emptyList(), values("101%"))
        assertEquals(emptyList(), values("Такси 5"))
        assertEquals(emptyList(), values("5 процентов"))
        assertEquals(emptyList(), values("%"))
        assertEquals(emptyList(), values(""))
    }

    @Test
    fun findsSeveralPercentagesInOrder() {
        val matches = PercentMatcher.findAll("5% Такси до 3% Кафе и рестораны 1,5%")
        assertEquals(listOf("5", "3", "1.5"), matches.map { it.percent.value })
        assertEquals(listOf(false, true, false), matches.map { it.upTo })
        assertTrue(matches.zipWithNext().all { (a, b) -> a.end <= b.start })
    }

    @Test
    fun percentParseValidatesAndCanonicalises() {
        assertEquals("1.5", Percent.parse("1,50")?.value)
        assertEquals("0.375", Percent.parse("0.375")?.value)
        assertEquals("7", Percent.parse("007.000")?.value)
        assertNull(Percent.parse("0"))
        assertNull(Percent.parse("100.01"))
        assertNull(Percent.parse("1.2.3"))
        assertNull(Percent.parse(""))
        assertNull(Percent.parse("5%"))
        assertNull(Percent.parse("1."))
        assertNull(Percent.parse(".5"))
    }
}
