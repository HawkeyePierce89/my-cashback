package ws.karmanov.mycashback.core.parser.fixtures

import ws.karmanov.mycashback.core.parser.CashbackEntry
import ws.karmanov.mycashback.core.parser.CashbackParser
import ws.karmanov.mycashback.core.parser.categoryKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Acceptance over the six real fixtures (three screenshots × Apple Vision and PaddleOCR): the exact
 * entry list, in order. Vision names compare exactly; PaddleOCR names compare by key, because that
 * engine reads Cyrillic with case noise ("КАфЕ И РЕСТОРАНЫ").
 */
class RealFixturesTest {

    private fun parse(shot: String, engine: String) = CashbackParser.parse(Fixtures.realInput(shot, engine).toOcrPage())

    private fun CashbackEntry.asExpected(engine: String) = ExpectedEntry(
        name = if (engine == Fixtures.VISION) name else key,
        percent = percent.value,
        upTo = upTo,
        selected = selected,
        baseRate = baseRate,
    )

    private fun ExpectedEntry.forEngine(engine: String) =
        if (engine == Fixtures.VISION) this else copy(name = categoryKey(name))

    private fun assertShot(shot: String) {
        val expected = Fixtures.realExpected(shot).entries
        for (engine in Fixtures.ENGINES) {
            val entries = parse(shot, engine)
            assertEquals(
                expected.map { it.forEngine(engine) },
                entries.map { it.asExpected(engine) },
                "$shot.$engine",
            )
            assertFalse(entries.any { it.name.contains('%') }, "$shot.$engine: a name contains a percentage")
        }
    }

    @Test
    fun rowsDarkYieldsItsExactEntries() = assertShot("rows-dark")

    @Test
    fun tiles2colYieldsItsExactEntries() = assertShot("tiles-2col")

    @Test
    fun rowsSelectableYieldsItsExactEntries() = assertShot("rows-selectable")

    @Test
    fun everyRealShotIsCovered() {
        assertEquals(listOf("rows-dark", "tiles-2col", "rows-selectable"), Fixtures.REAL_SHOTS)
    }

    @Test
    fun rowsSelectableSeparatesTheTwoBaseRatesBySelection() {
        for (engine in Fixtures.ENGINES) {
            val baseRates = parse("rows-selectable", engine).filter { it.baseRate }
            assertEquals(
                listOf("1" to true, "2" to false),
                baseRates.map { it.percent.value to it.selected },
                "rows-selectable.$engine",
            )
            assertEquals(listOf("все покупки", "все покупки"), baseRates.map { it.key }, "rows-selectable.$engine")
        }
    }
}
