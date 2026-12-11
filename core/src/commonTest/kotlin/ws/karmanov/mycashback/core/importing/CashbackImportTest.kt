package ws.karmanov.mycashback.core.importing

import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrLine
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.core.parser.pxLine
import ws.karmanov.mycashback.core.parser.pxPage
import ws.karmanov.mycashback.core.parser.syntheticPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CashbackImportTest {

    /** A page of self-contained lines, one per row, 100 px apart. */
    private fun page(vararg texts: String, brightness: Double = 0.8) =
        pxPage(texts.mapIndexed { row, text -> pxLine(text, 40, 100 + row * 100, 400, 130 + row * 100, brightness) })

    private fun entries(vararg pages: OcrPage) = CashbackImport.entries(pages.toList())

    private fun summary(entries: List<ImportedEntry>) = entries.map { Triple(it.categoryId, it.recognizedName, it.percent.value) }

    // --- empty input ---------------------------------------------------------------------------------

    @Test
    fun noPagesYieldNoEntries() {
        assertTrue(CashbackImport.entries(emptyList()).isEmpty())
    }

    @Test
    fun pagesWithNoCategoriesYieldNoEntries() {
        assertTrue(entries(pxPage(), pxPage()).isEmpty())
        assertTrue(entries(syntheticPage("no-categories")).isEmpty())
        assertTrue(entries(page("Ваши категории", "Условия начисления")).isEmpty())
    }

    @Test
    fun aZeroSizePageYieldsNoEntries() {
        assertTrue(entries(OcrPage(0, 0, listOf(pxLine("5% Такси", 40, 100, 300, 130)))).isEmpty())
    }

    // --- dedupe --------------------------------------------------------------------------------------

    @Test
    fun theSameKnownCategoryWithDifferentPercentsKeepsBothInScreenOrder() {
        val result = entries(page("3% Такси", "5% Такси"))
        assertEquals(listOf(Triple("taxi", "Такси", "3"), Triple("taxi", "Такси", "5")), summary(result))
    }

    @Test
    fun theSameCategoryUnderTwoSpellingsWithTheSamePercentKeepsTheFirst() {
        val result = entries(page("3% Аптека", "3% Аптеки"))
        assertEquals(listOf(Triple("pharmacies", "Аптека", "3")), summary(result))
        assertEquals("Аптеки", result.single().displayName)
    }

    @Test
    fun twoUnknownNamesWithTheSamePercentAreBothKept() {
        val result = entries(page("4% Лунные прогулки", "4% Морские круизы"))
        assertEquals(listOf(Triple(null, "Лунные прогулки", "4"), Triple(null, "Морские круизы", "4")), summary(result))
    }

    @Test
    fun theSameUnknownKeyTwiceCollapsesToTheFirst() {
        val result = entries(page("4% Лунные прогулки", "4% ЛУННЫЕ ПРОГУЛКИ"))
        assertEquals(listOf(Triple(null, "Лунные прогулки", "4")), summary(result))
    }

    @Test
    fun anUnknownNameNeverCollapsesWithAKnownCategory() {
        // The unknown identity is prefixed, so a name whose key equals a category id stays separate.
        val result = entries(page("4% Такси", "4% taxi"))
        assertEquals(listOf(Triple("taxi", "Такси", "4"), Triple(null, "taxi", "4")), summary(result))
    }

    // --- normalisation -------------------------------------------------------------------------------

    @Test
    fun anUnknownEntryIsNeverBaseRate() {
        val result = entries(page("1% Все покупки сразу", "1% Лунные прогулки"))
        assertTrue(result.isNotEmpty())
        result.filter { it.match == MatchKind.UNKNOWN }.forEach { assertFalse(it.baseRate, it.recognizedName) }
        assertTrue(result.all { it.categoryId == null })
    }

    @Test
    fun theBaseRateIsFlaggedFromTheResolvedCategory() {
        val result = entries(page("1% Все покупки", "5% Такси"))
        assertEquals(listOf(true, false), result.map { it.baseRate })
        assertEquals(CategoryDictionary.BASE_RATE_ID, result.first().categoryId)
        assertEquals("Всё остальное", result.first().displayName)
    }

    @Test
    fun knownEntriesShowTheDictionaryNameAndKeepTheRecognisedOne() {
        val result = entries(page("5% КАфЕ И РЕСТОРАНЫ", "3% Зоотовары"))
        assertEquals(listOf("Кафе и рестораны", "Животные"), result.map { it.displayName })
        assertEquals(listOf("КАфЕ И РЕСТОРАНЫ", "Зоотовары"), result.map { it.recognizedName })
        assertEquals(listOf("кафе и рестораны", "зоотовары"), result.map { it.key })
    }

    @Test
    fun unknownEntriesShowTheRepairedName() {
        val result = entries(page("4% ЛуННые ПРОГУЛКИ"))
        assertEquals("Лунные прогулки", result.single().displayName)
        assertEquals("ЛуННые ПРОГУЛКИ", result.single().recognizedName)
    }

    @Test
    fun matchKindsAreReported() {
        val result = entries(page("5% Такси", "3% Аптекии", "4% Лунные прогулки"))
        assertEquals(listOf(MatchKind.EXACT, MatchKind.TOLERANT, MatchKind.UNKNOWN), result.map { it.match })
        assertEquals(listOf("taxi", "pharmacies", null), result.map { it.categoryId })
    }

    // --- several pages (ported from the stage 1 mergeImports) ----------------------------------------

    @Test
    fun theFirstEntryOfEachIdentityWinsWithItsFlags() {
        val upToFirst = entries(page("до 5% Такси"), page("5% такси"))
        assertEquals(listOf(Triple("taxi", "Такси", "5")), summary(upToFirst))
        assertTrue(upToFirst.single().upTo)

        val upToSecond = entries(page("5% Такси"), page("до 5% Такси"))
        assertEquals(listOf(Triple("taxi", "Такси", "5")), summary(upToSecond))
        assertFalse(upToSecond.single().upTo)
    }

    @Test
    fun theOverlapOfTwoPagesCollapsesAndOrderIsKeptAcrossPages() {
        val result = entries(page("5% Такси", "3% Аптеки", "4% Отели"), page("3% Аптеки", "4% Отели", "2% Кино"))
        assertEquals(listOf("Такси", "Аптеки", "Отели", "Кино"), result.map { it.recognizedName })
    }

    @Test
    fun theSameNameWithDifferentPercentsIsKeptInPageOrder() {
        val result = entries(page("5% Такси", "3% Аптеки"), page("7% Такси", "3% Аптеки"))
        assertEquals(
            listOf(Triple("taxi", "Такси", "5"), Triple("pharmacies", "Аптеки", "3"), Triple("taxi", "Такси", "7")),
            summary(result),
        )
    }

    // --- selection and robustness ----------------------------------------------------------------------

    @Test
    fun selectionIsDecidedAcrossPages() {
        val result = entries(page("5% Такси", "3% Аптеки", brightness = 0.8), page("7% Кино", "2% Супермаркеты", brightness = 0.2))
        assertEquals(listOf(true, true, false, false), result.map { it.selected })
        assertEquals(listOf(true, true), entries(page("7% Кино", "2% Супермаркеты", brightness = 0.2)).map { it.selected })
    }

    @Test
    fun twoPagesOfOneBrightEntryEachAreBothSelected() {
        // Brightness 0.80 and 0.60 lie MIN_GAP apart, but 0.60 is more than half of 0.80: one group.
        val result = entries(page("5% Такси", brightness = 0.80), page("3% Аптеки", brightness = 0.60))
        assertEquals(listOf("Такси" to true, "Аптеки" to true), result.map { it.recognizedName to it.selected })
    }

    @Test
    fun randomPagesNeverThrowAndHaveNoDuplicateIdentities() {
        val random = kotlin.random.Random(11)
        val words = listOf("5%", "до 3%", "Такси", "Аптекии", "Кафе и рестораны", "Все покупкки", "premium", "1,5%", "ТВ", "•", "")
        repeat(200) {
            val pages = List(random.nextInt(0, 4)) {
                val lines = List(random.nextInt(0, 20)) {
                    val left = random.nextDouble(-0.1, 1.0)
                    val top = random.nextDouble(-0.1, 1.0)
                    OcrLine(
                        text = List(random.nextInt(1, 4)) { words.random(random) }.joinToString(" "),
                        box = Box(left, top, left + random.nextDouble(-0.05, 0.6), top + random.nextDouble(-0.01, 0.05)),
                        confidence = random.nextDouble(),
                        brightness = if (random.nextBoolean()) random.nextDouble() else null,
                    )
                }
                OcrPage(random.nextInt(0, 2000), random.nextInt(0, 3000), lines)
            }
            val result = CashbackImport.entries(pages)
            assertEquals(result.size, result.distinctBy { (it.categoryId ?: "?" + it.key) to it.percent }.size)
            assertTrue(result.all { it.baseRate == (it.categoryId == CategoryDictionary.BASE_RATE_ID) })
            assertTrue(result.all { (it.categoryId == null) == (it.match == MatchKind.UNKNOWN) })
        }
    }
}
