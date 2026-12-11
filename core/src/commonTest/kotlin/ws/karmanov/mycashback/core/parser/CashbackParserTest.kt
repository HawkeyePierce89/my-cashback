package ws.karmanov.mycashback.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CashbackParserTest {

    private fun parse(vararg lines: OcrLine) = CashbackParser.parse(pxPage(*lines))

    private fun entry(name: String, percent: String, upTo: Boolean = false) =
        CashbackEntry(name, categoryKey(name), Percent.parse(percent)!!, upTo, selected = true, baseRate = isBaseRate(categoryKey(name)))

    // --- multi-percentage lines and short names ----------------------------------------------------

    @Test
    fun lineWithPercentagesBeforeNamesYieldsTwoEntriesInReadingOrder() {
        val entries = parse(pxLine("5% Такси 5% Кафе и рестораны", 40, 100, 900, 130))
        assertEquals(listOf("Такси" to "5", "Кафе и рестораны" to "5"), namesAndPercents(entries))
        assertTrue(entries.none { it.name.contains('%') })
    }

    @Test
    fun lineWithNamesBeforePercentagesYieldsTwoEntriesInReadingOrder() {
        val entries = parse(pxLine("Такси 5% Кафе и рестораны 3%", 40, 100, 900, 130))
        assertEquals(listOf("Такси" to "5", "Кафе и рестораны" to "3"), namesAndPercents(entries))
        assertTrue(entries.none { it.name.contains('%') })
    }

    @Test
    fun shortNamesInSelfContainedLinesYieldEntries() {
        val entries = parse(pxLine("5% ТВ", 40, 100, 200, 130), pxLine("ЖД 3%", 40, 200, 200, 230))
        assertEquals(listOf("ТВ" to "5", "ЖД" to "3"), namesAndPercents(entries))
    }

    // --- reading order -----------------------------------------------------------------------------

    @Test
    fun singleColumnRunsTopToBottomWhateverTheEngineOrder() {
        val entries = parse(
            pxLine("3% Аптеки", 40, 300, 300, 330),
            pxLine("5% Такси", 40, 100, 300, 130),
            pxLine("4% Отели", 40, 200, 300, 230),
        )
        assertEquals(listOf("Такси", "Отели", "Аптеки"), names(entries))
    }

    @Test
    fun twoColumnGridRunsRowByRowThenLeftToRight() {
        // Tops within a row differ by up to 12 px, less than half the 30 px line height.
        val entries = parse(
            pxLine("5% Магазины одежды", 530, 612, 900, 642),
            pxLine("5% Кафе и рестораны", 530, 300, 900, 330),
            pxLine("5% Здоровье и медицина", 40, 600, 400, 630),
            pxLine("5% Такси", 40, 312, 200, 342),
        )
        assertEquals(listOf("Такси", "Кафе и рестораны", "Здоровье и медицина", "Магазины одежды"), names(entries))
    }

    @Test
    fun threeColumnGridRunsRowByRowThenLeftToRight() {
        val texts = listOf(listOf("1% Такси", "2% Аптеки", "3% Отели"), listOf("4% Кино", "5% Кафе", "6% Театры"))
        val lines = texts.flatMapIndexed { row, cells ->
            cells.mapIndexed { column, text ->
                val left = 40 + column * 320
                val top = 300 + row * 300 + (2 - column) * 7
                pxLine(text, left, top, left + 250, top + 30)
            }
        }
        val entries = CashbackParser.parse(pxPage(lines.reversed()))
        assertEquals(listOf("Такси", "Аптеки", "Отели", "Кино", "Кафе", "Театры"), names(entries))
    }

    @Test
    fun aRowIsAnchoredToTheTopOfItsFirstEntry() {
        // Tops drift by 10 px per entry. The third is 20 px below the first, more than half the 30 px
        // line height, so it starts a new row even though it is the leftmost.
        val entries = parse(
            pxLine("3% Аптеки", 40, 120, 290, 150),
            pxLine("4% Отели", 640, 110, 890, 140),
            pxLine("5% Такси", 340, 100, 590, 130),
        )
        assertEquals(listOf("Такси", "Отели", "Аптеки"), names(entries))
    }

    @Test
    fun pairedEntriesAreOrderedByTheirCombinedBox() {
        // The percentages come first in engine order, and the second row's percentage sits higher than its name.
        val entries = parse(
            pxLine("3%", 900, 290, 950, 320),
            pxLine("5%", 900, 100, 950, 130),
            pxLine("Аптеки", 40, 300, 300, 330),
            pxLine("Такси", 40, 100, 300, 130),
        )
        assertEquals(listOf("Такси", "Аптеки"), names(entries))
    }

    // --- duplicates ----------------------------------------------------------------------------------

    @Test
    fun duplicateWithUpToFirstKeepsUpTo() {
        val entries = parse(pxLine("до 5% Такси", 40, 100, 300, 130), pxLine("5% Такси", 40, 200, 300, 230))
        assertEquals(listOf(entry("Такси", "5", upTo = true)), entries)
    }

    @Test
    fun duplicateWithoutUpToFirstKeepsNoUpTo() {
        val entries = parse(pxLine("5% Такси", 40, 100, 300, 130), pxLine("до 5% Такси", 40, 200, 300, 230))
        assertEquals(listOf(entry("Такси", "5")), entries)
    }

    @Test
    fun duplicatesAreDecidedInScreenOrderNotEngineOrder() {
        val entries = parse(pxLine("5% ТАКСИ", 40, 200, 300, 230), pxLine("до 5% Такси", 40, 100, 300, 130))
        assertEquals(listOf(entry("Такси", "5", upTo = true)), entries, "the upper line wins with its flags and display name")
    }

    @Test
    fun differentPercentagesForTheSameNameAreBothKeptInScreenOrder() {
        val entries = parse(
            pxLine("5% Такси", 40, 300, 300, 330),
            pxLine("3% Такси", 40, 100, 300, 130),
            pxLine("1,50% Такси", 40, 400, 300, 430),
            pxLine("1.5% Такси", 40, 500, 300, 530),
        )
        assertEquals(listOf("Такси" to "3", "Такси" to "5", "Такси" to "1.5"), namesAndPercents(entries))
    }

    // --- merge ---------------------------------------------------------------------------------------

    @Test
    fun mergeKeepsTheFirstEntryOfEachIdentity() {
        assertEquals(
            listOf(entry("Такси", "5", upTo = true)),
            CashbackParser.mergeImports(listOf(listOf(entry("Такси", "5", upTo = true)), listOf(entry("такси", "5")))),
        )
        assertEquals(
            listOf(entry("Такси", "5")),
            CashbackParser.mergeImports(listOf(listOf(entry("Такси", "5")), listOf(entry("Такси", "5", upTo = true)))),
        )
    }

    @Test
    fun mergeCollapsesTheOverlapOfTwoPages() {
        val first = parse(
            pxLine("5% Такси", 40, 100, 300, 130),
            pxLine("3% Аптеки", 40, 200, 300, 230),
            pxLine("4% Отели", 40, 300, 300, 330),
        )
        val second = parse(
            pxLine("3% Аптеки", 40, 100, 300, 130),
            pxLine("4% Отели", 40, 200, 300, 230),
            pxLine("2% Кино", 40, 300, 300, 330),
        )
        assertEquals(listOf("Такси", "Аптеки", "Отели", "Кино"), names(CashbackParser.mergeImports(listOf(first, second))))
    }

    @Test
    fun mergeKeepsDifferentPercentagesForTheSameNameInPageOrder() {
        val merged = CashbackParser.mergeImports(
            listOf(listOf(entry("Такси", "5"), entry("Аптеки", "3")), listOf(entry("Такси", "7"), entry("Аптеки", "3"))),
        )
        assertEquals(listOf("Такси" to "5", "Аптеки" to "3", "Такси" to "7"), namesAndPercents(merged))
    }

    @Test
    fun mergeOfNothingIsEmpty() {
        assertTrue(CashbackParser.mergeImports(emptyList()).isEmpty())
        assertTrue(CashbackParser.mergeImports(listOf(emptyList(), emptyList())).isEmpty())
    }

    // --- several pages ------------------------------------------------------------------------------

    @Test
    fun pagesAreConcatenatedInPageOrderEachInReadingOrderWithDuplicatesKept() {
        val first = pxPage(pxLine("3% Аптеки", 40, 200, 300, 230), pxLine("5% Такси", 40, 100, 300, 130))
        val second = pxPage(pxLine("2% Кино", 40, 300, 300, 330), pxLine("3% Аптеки", 40, 100, 300, 130))
        assertEquals(
            listOf("Такси" to "5", "Аптеки" to "3", "Аптеки" to "3", "Кино" to "2"),
            namesAndPercents(CashbackParser.parsePages(listOf(first, second))),
        )
    }

    @Test
    fun aSinglePageThroughParsePagesIsParseBeforeDedupe() {
        val page = pxPage(
            pxLine("до 5% Такси", 40, 100, 300, 130),
            pxLine("3% Аптеки", 40, 200, 300, 230, brightness = 0.1),
            pxLine("5% Такси", 40, 300, 300, 330),
        )
        val all = CashbackParser.parsePages(listOf(page))
        assertEquals(listOf("Такси" to "5", "Аптеки" to "3", "Такси" to "5"), namesAndPercents(all))
        assertEquals(CashbackParser.parse(page), all.distinctBy { it.key to it.percent })

        for (case in listOf("duplicates", "light-theme-selection", "dark-theme-single-group", "wrap-stacked-tile", "noise-mix")) {
            val fixture = syntheticPage(case)
            assertEquals(CashbackParser.parse(fixture), CashbackParser.parsePages(listOf(fixture)).distinctBy { it.key to it.percent }, case)
        }
    }

    @Test
    fun noPagesYieldNoEntries() {
        assertTrue(CashbackParser.parsePages(emptyList()).isEmpty())
        assertTrue(CashbackParser.parsePages(listOf(pxPage(), OcrPage(0, 0, listOf(pxLine("5% Такси", 40, 100, 300, 130))))).isEmpty())
    }

    // --- empty pages ---------------------------------------------------------------------------------

    @Test
    fun emptyPagesYieldNoEntries() {
        assertTrue(CashbackParser.parse(pxPage()).isEmpty())
        assertTrue(CashbackParser.parse(OcrPage(0, 0, listOf(pxLine("5% Такси", 40, 100, 300, 130)))).isEmpty())
        assertTrue(CashbackParser.parse(syntheticPage("no-categories")).isEmpty())
        assertTrue(parse(pxLine("Ваши категории", 40, 100, 400, 140), pxLine("Условия начисления", 40, 900, 400, 940)).isEmpty())
    }

    @Test
    fun unpairedLinesAreDropped() {
        val entries = parse(
            pxLine("Кешбэк в декабре", 40, 100, 400, 130),
            pxLine("Такси", 40, 300, 300, 330), pxLine("5%", 900, 300, 950, 330),
            pxLine("7%", 900, 600, 950, 630),
        )
        assertEquals(listOf("Такси" to "5"), namesAndPercents(entries))
    }

    @Test
    fun randomPagesNeverThrow() {
        val random = kotlin.random.Random(7)
        val words = listOf("5%", "до 3%", "Такси", "Кафе и рестораны", "premium", "1,5%", "ТВ", "•", "Все покупки", "")
        repeat(300) {
            val lines = List(random.nextInt(0, 25)) {
                val left = random.nextDouble(-0.1, 1.0)
                val top = random.nextDouble(-0.1, 1.0)
                OcrLine(
                    text = List(random.nextInt(1, 4)) { words.random(random) }.joinToString(" "),
                    box = Box(left, top, left + random.nextDouble(-0.05, 0.6), top + random.nextDouble(-0.01, 0.05)),
                    confidence = random.nextDouble(),
                    brightness = if (random.nextBoolean()) random.nextDouble() else null,
                )
            }
            val entries = CashbackParser.parse(OcrPage(random.nextInt(0, 2000), random.nextInt(0, 3000), lines))
            assertEquals(entries.size, entries.distinctBy { it.key to it.percent }.size)
            assertTrue(entries.none { it.name.contains('%') })
        }
    }
}
