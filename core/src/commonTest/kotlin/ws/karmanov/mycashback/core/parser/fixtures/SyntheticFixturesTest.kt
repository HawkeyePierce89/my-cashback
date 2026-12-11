package ws.karmanov.mycashback.core.parser.fixtures

import ws.karmanov.mycashback.core.parser.CashbackParser
import kotlin.test.Test
import kotlin.test.assertEquals

class SyntheticFixturesTest {

    private val cases = listOf(
        "one-line-name-first",
        "separate-percent-right",
        "separate-percent-left",
        "stacked-name-above",
        "stacked-percent-above",
        "tiles-3col",
        "tiles-2x2-wide-names",
        "tiles-missing-name",
        "tiles-missing-percent",
        "fractional-and-up-to",
        "no-categories",
        "noise-mix",
        "duplicates",
        "light-theme-selection",
        "dark-theme-single-group",
        "generic-word-percent",
        "limits-in-name",
        "condition-in-name",
        "two-letter-names",
        "wrap-stacked-tile",
        "wrap-one-line-entry",
        "wrap-percent-on-continuation",
        "wrap-hyphen",
        "wrap-hyphen-percent-after-name",
        "wrap-three-lines",
        "wrap-caption-not-merged",
        "wrap-boundary-join",
        "wrap-boundary-split",
        "wrap-tight-rows-not-merged",
    )

    @Test
    fun everyLayoutFixtureIsPresent() {
        val present = Fixtures.synthetic().keys
        for (case in cases) assertEquals(true, case in present, "synthetic/$case.json is missing")
    }

    @Test
    fun everySyntheticFixtureYieldsItsExpectedEntries() {
        for ((case, fixture) in Fixtures.synthetic()) {
            val actual = CashbackParser.parse(fixture.toOcrPage()).map {
                ExpectedEntry(it.name, it.percent.value, it.upTo, it.selected, it.baseRate)
            }
            assertEquals(fixture.entries, actual, "synthetic/$case.json")
        }
    }

    @Test
    fun adversarialTileFixturesYieldOnlyTheCompleteTiles() {
        for (case in listOf("tiles-missing-name", "tiles-missing-percent")) {
            val names = CashbackParser.parse(Fixtures.synthetic().getValue(case).toOcrPage()).map { it.name }
            assertEquals(listOf("Такси", "Аптеки", "Кафе и рестораны"), names, case)
        }
    }
}
