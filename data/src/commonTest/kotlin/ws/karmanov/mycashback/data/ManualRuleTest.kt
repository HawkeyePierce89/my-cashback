package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class ManualRuleTest {
    @Test
    fun aKnownCategory() = runTest {
        val store = testStore()
        val id = store.saveManualRule(" Альфа ", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), upTo = true).ok()
        val bank = store.bankNamed("Альфа")
        assertEquals("Альфа", bank.name)
        assertEquals(
            listOf(StoredRuleSnapshot(id, "id:taxi", "taxi", "Такси", null, "5", true, false, RuleSource.MANUAL)),
            store.rules(bank.id, CURRENT),
        )
    }

    @Test
    fun theBaseRateIsMarkedAsSuch() = runTest {
        val store = testStore()
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("base_rate"), pct("1"), false).ok()
        val rule = store.rules(store.bankNamed("Альфа").id, CURRENT).single()
        assertEquals("Всё остальное", rule.displayName)
        assertEquals(true, rule.baseRate)
    }

    @Test
    fun anUnknownCategoryIdIsRejectedAndNothingIsCreated() = runTest {
        val store = testStore()
        assertEquals(
            StoreResult.Err(StoreError.UnknownCategory("no_such_category")),
            store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("no_such_category"), pct("5"), false),
        )
        assertEquals(emptyList(), store.banks().first())
        assertEquals(0L, store.recencyCounterValue())
    }

    @Test
    fun freeText() = runTest {
        val store = testStore()
        val id = store.saveManualRule(
            "Альфа", YearMonth(2027, 1), CURRENT, CategoryChoice.FreeText("  ЛуННые \t прогулки "), pct("4.5"), false,
        ).ok()
        assertEquals(
            listOf(
                StoredRuleSnapshot(id, "key:лунные прогулки", null, "Лунные прогулки", null, "4.5", false, false, RuleSource.MANUAL),
            ),
            store.rules(store.bankNamed("Альфа").id, YearMonth(2027, 1)),
        )
    }

    @Test
    fun freeTextThatResolvesToAKnownCategory() = runTest {
        val store = testStore()
        val id = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("кафе"), pct("7"), false).ok()
        assertEquals(
            listOf(StoredRuleSnapshot(id, "id:restaurants", "restaurants", "Кафе и рестораны", null, "7", false, false, RuleSource.MANUAL)),
            store.rules(store.bankNamed("Альфа").id, CURRENT),
        )
    }

    @Test
    fun blankFreeTextIsRejectedAndNothingIsCreated() = runTest {
        val store = testStore()
        for (text in listOf("", "   ", "\t", "!!! —")) {
            assertEquals(
                StoreResult.Err(StoreError.EmptyCategoryName),
                store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText(text), pct("5"), false),
                text,
            )
        }
        assertEquals(emptyList(), store.banks().first())
        assertEquals(0L, store.recencyCounterValue())
    }

    @Test
    fun anUpdateReplacesTheRuleWithTheSameIdentity() = runTest {
        val store = testStore()
        val bank = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"), entry("Аптеки", "3"))).ok()
        val manual = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("Лунные прогулки"), pct("2"), false).ok()

        // Replaces the imported taxi rule.
        val taxi = store.saveManualRule("альфа", CURRENT, CURRENT, CategoryChoice.FreeText("Такси"), pct("7"), true).ok()
        // Replaces the manual unknown rule, matched by key; the new spelling is stored.
        val updated = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("ЛУННЫЕ ПРОГУЛКИ"), pct("3"), false).ok()

        val rules = store.rules(bank.id, CURRENT)
        assertEquals(listOf("Аптеки" to "3", "Такси" to "7", "ЛУННЫЕ ПРОГУЛКИ" to "3"), rules.map { it.displayName to it.percent })
        assertEquals(listOf(RuleSource.IMPORT, RuleSource.MANUAL, RuleSource.MANUAL), rules.map { it.source })
        assertEquals(listOf(taxi, updated), rules.drop(1).map { it.id })
        assertEquals(false, manual in rules.map { it.id })
    }

    @Test
    fun theSameCategoryInAnotherMonthOrBankIsNotReplaced() = runTest {
        val store = testStore()
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        store.saveManualRule("Альфа", YearMonth(2027, 1), CURRENT, CategoryChoice.Known("taxi"), pct("6"), false).ok()
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("7"), false).ok()

        assertEquals(listOf("Такси" to "5"), store.ruleSummary(store.bankNamed("Альфа").id, CURRENT))
        assertEquals(listOf("Такси" to "6"), store.ruleSummary(store.bankNamed("Альфа").id, YearMonth(2027, 1)))
        assertEquals(listOf("Такси" to "7"), store.ruleSummary(store.bankNamed("Тинькофф").id, CURRENT))
    }

    @Test
    fun aRejectedMonthChangesNothing() = runTest {
        val store = testStore()
        val month = YearMonth(2026, 11)
        assertEquals(
            StoreResult.Err(StoreError.MonthNotWritable(month, CURRENT)),
            store.saveManualRule("Альфа", month, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false),
        )
        assertEquals(emptyList(), store.banks().first())
        assertEquals(0L, store.recencyCounterValue())
    }

    @Test
    fun deleteRemovesTheRuleWithoutTouchingRecency() = runTest {
        val store = testStore()
        val taxi = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("3"), false).ok()
        val bank = store.bankNamed("Альфа")

        assertEquals(StoreResult.Ok(Unit), store.deleteRule(taxi))
        assertEquals(listOf("Аптеки" to "3"), store.ruleSummary(bank.id, CURRENT))
        assertEquals(2L, store.recencyCounterValue())
        assertEquals(2L, store.lastUsed(bank.id))
        assertEquals(listOf(bank), store.banks().first())
    }

    @Test
    fun deletingAMissingRuleIsNotFound() = runTest {
        val store = testStore()
        val taxi = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        store.deleteRule(taxi).ok()
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(taxi)), store.deleteRule(taxi))
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(RuleId(99))), store.deleteRule(RuleId(99)))
    }

    @Test
    fun aManualAddAndAnUpdateMoveTheBankToTheFront() = runTest {
        val store = testStore()
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        val alfa = store.bankNamed("Альфа")
        val tinkoff = store.bankNamed("Тинькофф")
        assertEquals(listOf(tinkoff, alfa), store.banks().first())

        // An update of an existing rule counts as a use too.
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("6"), false).ok()
        assertEquals(listOf(alfa, tinkoff), store.banks().first())
        assertEquals(3L, store.lastUsed(alfa.id))

        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("2"), false).ok()
        assertEquals(listOf(tinkoff, alfa), store.banks().first())
        assertEquals(4L, store.recencyCounterValue())
    }
}
