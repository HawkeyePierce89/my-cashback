package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewTest {
    private val next = YearMonth(2027, 1)

    @Test
    fun anEmptyStoreHasAnEmptyOverview() = runTest {
        val store = testStore()
        assertEquals(MonthOverview(CURRENT, emptyList(), emptyList()), store.overview(CURRENT).first())
    }

    @Test
    fun aKnownCategoryIsTitledFromTheDictionary() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Такси (старое название)", "5")

        val group = store.overview(CURRENT).first().groups.single()
        assertEquals("Такси", group.title)
        assertEquals("taxi", group.categoryId)
        assertFalse(group.baseRate)
    }

    @Test
    fun aRetiredCategoryIdKeepsItsStoredName() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        store.insertRawRule(alfa.id, CURRENT, "id:retired_category", "retired_category", "Старая категория", "5")

        val group = store.overview(CURRENT).first().groups.single()
        assertEquals("Старая категория", group.title)
        assertEquals("retired_category", group.categoryId)
    }

    @Test
    fun linesAreOrderedByExactPercentDescendingThenBankName() = runTest {
        val store = testStore()
        // Created out of name order, so the name tie-break is not just insertion order.
        store.saveImport("ВТБ", CURRENT, CURRENT, listOf(entry("Такси", "1.5"))).ok()
        store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Такси", "10"))).ok()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "1.5"))).ok()
        store.saveImport("Сбер", CURRENT, CURRENT, listOf(entry("Такси", "9.75"))).ok()
        store.saveImport("Ёж-банк", CURRENT, CURRENT, listOf(entry("Такси", "1.25"))).ok()
        store.saveImport("Дом", CURRENT, CURRENT, listOf(entry("Такси", "1.125"))).ok()

        // As strings "9.75" > "10" and "1.5" > "10"; as decimals they are not.
        assertEquals(
            listOf("Такси: Тинькофф 10*, Сбер 9.75, Альфа 1.5, ВТБ 1.5, Ёж-банк 1.25, Дом 1.125"),
            store.overview(CURRENT).first().summary(),
        )
    }

    @Test
    fun everyLineTiedForTheMaximumIsBest() = runTest {
        val store = testStore()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"), entry("Аптеки", "3"))).ok()
        store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        store.saveImport("Сбер", CURRENT, CURRENT, listOf(entry("Такси", "4.99"))).ok()

        val overview = store.overview(CURRENT).first()
        assertEquals(listOf("Аптеки: Альфа 3*", "Такси: Альфа 5*, Тинькофф 5*, Сбер 4.99"), overview.summary())
        assertEquals(listOf(true, true, false), overview.groups[1].lines.map { it.best })
    }

    @Test
    fun theBaseRateGroupComesFirst() = runTest {
        val store = testStore()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Аптеки", "3"), entry("Все покупки", "1"))).ok()
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("base_rate"), pct("1.5"), false).ok()

        val overview = store.overview(CURRENT).first()
        // "Всё остальное" would sort after "Аптеки" by title.
        assertEquals(listOf("Всё остальное: Тинькофф 1.5*, Альфа 1", "Аптеки: Альфа 3*"), overview.summary())
        val base = overview.groups.first()
        assertTrue(base.baseRate)
        assertEquals(CategoryDictionary.BASE_RATE_ID, base.categoryId)
    }

    @Test
    fun thereIsNoBaseRateGroupWhenNoBankHasABaseRate() = runTest {
        val store = testStore()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Аптеки", "3"), entry("Такси", "5"))).ok()
        // A base rate in another month does not count.
        store.saveImport("Тинькофф", next, CURRENT, listOf(entry("Все покупки", "1"))).ok()

        val overview = store.overview(CURRENT).first()
        assertEquals(listOf("Аптеки", "Такси"), overview.titles())
        assertTrue(overview.groups.none { it.baseRate })
    }

    @Test
    fun groupsAreInRussianOrderWithYoFoldedAndLatinBeforeCyrillic() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        store.insertRawRule(alfa.id, CURRENT, "key:яхты", null, "Яхты", "1")
        store.insertRawRule(alfa.id, CURRENT, "id:utilities", "utilities", "ЖКХ", "1")
        store.insertRawRule(alfa.id, CURRENT, "key:елочные игрушки", null, "Ёлочные игрушки", "1")
        store.insertRawRule(alfa.id, CURRENT, "key:еда на вынос", null, "еда на вынос", "1")
        store.insertRawRule(alfa.id, CURRENT, "id:pharmacies", "pharmacies", "Аптеки", "1")
        store.insertRawRule(alfa.id, CURRENT, "id:duty_free", "duty_free", "Duty Free", "1")
        store.insertRawRule(alfa.id, CURRENT, "key:1 категория", null, "1 категория", "1")

        // By raw code point "Ё" (U+0401) would come before "А" (U+0410).
        assertEquals(
            listOf("1 категория", "Duty Free", "Аптеки", "еда на вынос", "Ёлочные игрушки", "ЖКХ", "Яхты"),
            store.overview(CURRENT).first().titles(),
        )
    }

    @Test
    fun groupsWithTheSameTitleKeepAStableOrder() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        // An unknown key spelled like a dictionary category: same title, different identity.
        store.insertRawRule(alfa.id, CURRENT, "key:такси", null, "Такси", "2")
        store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Такси", "1")

        val groups = store.overview(CURRENT).first().groups
        assertEquals(listOf("Такси", "Такси"), groups.map { it.title })
        // Tie-break by identity: "id:" before "key:".
        assertEquals(listOf("taxi", null), groups.map { it.categoryId })
    }

    @Test
    fun anUnknownCategoryOfTwoBanksIsOneGroupTitledByTheLowestBankId() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        // The higher bank id's rule is inserted first, so the title is not just the first row.
        store.insertRawRule(tinkoff.id, CURRENT, "key:лунные прогулки", null, "ЛУННЫЕ прогулки", "7")
        store.insertRawRule(alfa.id, CURRENT, "key:лунные прогулки", null, "Лунные прогулки", "4")

        val group = store.overview(CURRENT).first().groups.single()
        assertEquals("Лунные прогулки", group.title)
        assertNull(group.categoryId)
        assertFalse(group.baseRate)
        assertEquals(listOf(tinkoff, alfa), group.lines.map { it.bank })
    }

    @Test
    fun linesCarryTheRuleDetails() = runTest {
        val store = testStore()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5", upTo = true))).ok()
        val manual = store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("3"), false).ok()
        val alfa = store.bankNamed("Альфа")
        val tinkoff = store.bankNamed("Тинькофф")
        val imported = store.rules(alfa.id, CURRENT).single().id

        assertEquals(
            listOf(
                OverviewLine(imported, alfa, pct("5"), upTo = true, best = true, source = RuleSource.IMPORT),
                OverviewLine(manual, tinkoff, pct("3"), upTo = false, best = false, source = RuleSource.MANUAL),
            ),
            store.overview(CURRENT).first().groups.single().lines,
        )
    }

    @Test
    fun onlyTheRequestedMonthIsShown() = runTest {
        val store = testStore()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        store.saveImport("Альфа", next, CURRENT, listOf(entry("Аптеки", "3"))).ok()

        assertEquals(listOf("Такси: Альфа 5*"), store.overview(CURRENT).first().summary())
        assertEquals(listOf("Аптеки: Альфа 3*"), store.overview(next).first().summary())
        assertEquals(next, store.overview(next).first().month)
    }

    @Test
    fun banksWithoutRulesForTheMonthAreListedInBankOrder() = runTest {
        val store = testStore()
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        val sber = store.saveImport("Сбер", next, CURRENT, listOf(entry("Такси", "5"))).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, emptyList()).ok()
        val vtb = store.withDatabase {
            db.bankQueries.insert("ВТБ", bankMatchKey("ВТБ"))
            Bank(BankId(db.bankQueries.lastInsertedId().executeAsOne()), "ВТБ")
        }

        val overview = store.overview(CURRENT).first()
        assertEquals(listOf("Такси: Альфа 5*"), overview.summary())
        // The order of banks(): most recently used first, then by name.
        assertEquals(listOf(tinkoff, sber, vtb), overview.banksWithoutRules)
    }

    @Test
    fun aRuleWithAnUnparseableStoredPercentIsSkipped() = runTest {
        for (invalid in listOf("abc", "0", "150")) {
            val store = testStore()
            val alfa = store.use("Альфа")
            val tinkoff = store.use("Тинькофф")
            store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Такси", invalid)
            store.insertRawRule(alfa.id, CURRENT, "id:pharmacies", "pharmacies", "Аптеки", "3")
            store.insertRawRule(tinkoff.id, CURRENT, "id:taxi", "taxi", "Такси", "2")

            val overview = store.overview(CURRENT).first()
            assertEquals(listOf("Аптеки: Альфа 3*", "Такси: Тинькофф 2*"), overview.summary(), invalid)
            assertEquals(emptyList(), overview.banksWithoutRules, invalid)
        }
    }

    @Test
    fun aBankWhoseOnlyRulesAreUnparseableIsListedWithoutRules() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Такси", "abc")
        store.insertRawRule(alfa.id, CURRENT, "id:pharmacies", "pharmacies", "Аптеки", "0")
        store.insertRawRule(tinkoff.id, CURRENT, "id:taxi", "taxi", "Такси", "2")

        val overview = store.overview(CURRENT).first()
        assertEquals(listOf("Такси: Тинькофф 2*"), overview.summary())
        // Listed once, although it has two skipped rule rows.
        assertEquals(listOf(alfa), overview.banksWithoutRules)
    }

    @Test
    fun parseableNonCanonicalStoredPercentsAreReadAsTheirCanonicalValue() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val sber = store.use("Сбер")
        val tinkoff = store.use("Тинькофф")
        store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Такси", "1.50")
        store.insertRawRule(sber.id, CURRENT, "id:taxi", "taxi", "Такси", "1.25")
        store.insertRawRule(tinkoff.id, CURRENT, "id:taxi", "taxi", "Такси", "1,5")

        val lines = store.overview(CURRENT).first().groups.single().lines
        assertEquals(listOf(pct("1.5"), pct("1.5"), pct("1.25")), lines.map { it.percent })
        assertEquals(listOf(alfa, tinkoff, sber), lines.map { it.bank })
        // Both "1.50" and "1,5" equal the maximum 1.5, so both are best.
        assertEquals(listOf(true, true, false), lines.map { it.best })
    }
}
