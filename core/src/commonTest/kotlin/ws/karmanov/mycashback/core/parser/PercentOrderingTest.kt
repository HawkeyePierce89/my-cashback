package ws.karmanov.mycashback.core.parser

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PercentOrderingTest {

    private fun p(token: String): Percent = Percent.parse(token)!!

    @Test
    fun longerIntegerPartIsGreater() {
        assertTrue(p("10") > p("9.5"))
    }

    @Test
    fun shorterFractionCanBeGreater() {
        assertTrue(p("1.5") > p("1.25"))
    }

    @Test
    fun zeroIntegerPartIsLess() {
        assertTrue(p("0.5") < p("1"))
    }

    @Test
    fun hundredIsTheMaximum() {
        val hundred = p("100")
        for (token in listOf("99.999", "99", "50.5", "10", "1", "0.01")) {
            assertTrue(hundred > p(token), "100 > $token")
        }
        assertEquals(0, hundred.compareTo(p("100.00")))
    }

    @Test
    fun fractionsArePaddedBeforeComparing() {
        assertTrue(p("1.125") < p("1.13"))
        assertTrue(p("1.13") > p("1.125"))
    }

    @Test
    fun equalValuesCompareAsZero() {
        assertEquals(0, p("1.5").compareTo(p("1,50")))
        assertEquals(0, p("05").compareTo(p("5")))
        assertEquals(0, p("0.5").compareTo(p("0,5")))
        assertEquals(0, p("7").compareTo(p("7.0")))
    }

    @Test
    fun sortingShuffledListGivesNumericOrder() {
        val ordered = listOf("0.01", "0.1", "0.5", "1", "1.125", "1.13", "1.25", "1.5", "2", "9.5", "10", "15", "33.3", "99.99", "100")
            .map(::p)
        val shuffled = ordered.shuffled(Random(42))
        assertEquals(ordered, shuffled.sorted())
        assertEquals(ordered.reversed(), shuffled.sortedDescending())
    }

    @Test
    fun antisymmetryHoldsOverSampleMatrix() {
        val sample = listOf("0.01", "0.5", "0.50", "1", "1.0", "1.125", "1.13", "1.5", "9.5", "10", "10.01", "99.9", "100")
            .map(::p)
        for (a in sample) {
            for (b in sample) {
                assertEquals(a.compareTo(b).sign(), -b.compareTo(a).sign(), "sign($a <=> $b) = -sign($b <=> $a)")
                assertEquals(a == b, a.compareTo(b) == 0, "$a <=> $b is 0 exactly when equal")
            }
        }
    }

    private fun Int.sign(): Int = if (this > 0) 1 else if (this < 0) -1 else 0
}
