package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class ReplaceRuleTest {
    private val next = YearMonth(2027, 1)

    /** Everything a failed edit must leave untouched: the banks in order, their rules in both months, the counter. */
    private suspend fun CashbackStore.everything(): List<Any> {
        val banks = banks().first()
        return listOf(banks, recencyCounterValue()) + banks.flatMap { listOf(rules(it.id, CURRENT), rules(it.id, next)) }
    }

    /** Imports `Такси 5%` (recognised as "ТаКсИ") and `Аптеки 3%` for Альфа and returns the taxi rule. */
    private suspend fun CashbackStore.importAlfa(month: YearMonth = CURRENT): StoredRuleSnapshot {
        val bank = saveImport("Альфа", month, CURRENT, listOf(entry("ТаКсИ", "5"), entry("Аптеки", "3"))).ok()
        return rules(bank.id, month).first { it.categoryId == "taxi" }
    }

    @Test
    fun aPercentOnlyEditKeepsTheRecognizedNameAndBecomesManual() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val alfa = store.bankNamed("Альфа")

        val id = store.replaceRule(taxi.id, "Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("7"), upTo = true).ok()

        assertEquals(
            listOf(
                "Аптеки" to "3",
                "Такси" to "7",
            ),
            store.ruleSummary(alfa.id, CURRENT),
        )
        assertEquals(
            StoredRuleSnapshot(id, "id:taxi", "taxi", "Такси", "ТаКсИ", "7", true, false, RuleSource.MANUAL),
            store.rules(alfa.id, CURRENT).single { it.id == id },
        )
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(taxi.id)), store.rule(taxi.id))
        assertEquals(2L, store.recencyCounterValue())
        assertEquals(2L, store.lastUsed(alfa.id))
    }

    @Test
    fun freeTextThatResolvesToTheSameCategoryKeepsTheRecognizedName() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()

        val id = store.replaceRule(taxi.id, "Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("такси"), pct("6"), false).ok()

        assertEquals("ТаКсИ", store.rule(id).ok().recognizedName)
    }

    @Test
    fun movingToAnExistingBank() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("2"), false).ok()
        val alfa = store.bankNamed("Альфа")
        val tinkoff = store.bankNamed("Тинькофф")

        val id = store.replaceRule(taxi.id, " тинькофф ", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("6"), false).ok()

        assertEquals(listOf("Аптеки" to "3"), store.ruleSummary(alfa.id, CURRENT))
        assertEquals(listOf("Аптеки" to "2", "Такси" to "6"), store.ruleSummary(tinkoff.id, CURRENT))
        assertEquals(tinkoff, store.rule(id).ok().bank)
        // The destination bank keeps its spelling and moves to the front; the source bank stays.
        assertEquals(listOf(tinkoff, alfa), store.banks().first())
        // The identity did not change, so the recognised name moves with the rule.
        assertEquals("ТаКсИ", store.rule(id).ok().recognizedName)
    }

    @Test
    fun movingToANewBankCreatesIt() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val alfa = store.bankNamed("Альфа")

        val id = store.replaceRule(taxi.id, "  Сбер  Банк ", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()

        val sber = store.bankNamed("Сбер Банк")
        assertEquals("Сбер Банк", sber.name)
        assertEquals(sber, store.rule(id).ok().bank)
        assertEquals(listOf(sber, alfa), store.banks().first())
        assertEquals(listOf("Аптеки" to "3"), store.ruleSummary(alfa.id, CURRENT))
        assertEquals(listOf("Такси" to "5"), store.ruleSummary(sber.id, CURRENT))
    }

    @Test
    fun movingFromTheCurrentMonthToTheNext() = runTest {
        val store = testStore()
        val taxi = store.importAlfa(CURRENT)
        val alfa = store.bankNamed("Альфа")

        val id = store.replaceRule(taxi.id, "Альфа", next, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()

        assertEquals(listOf("Аптеки" to "3"), store.ruleSummary(alfa.id, CURRENT))
        assertEquals(listOf("Такси" to "5"), store.ruleSummary(alfa.id, next))
        assertEquals(next, store.rule(id).ok().month)
    }

    @Test
    fun movingFromTheNextMonthToTheCurrent() = runTest {
        val store = testStore()
        val taxi = store.importAlfa(next)
        val alfa = store.bankNamed("Альфа")

        val id = store.replaceRule(taxi.id, "Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()

        assertEquals(listOf("Аптеки" to "3"), store.ruleSummary(alfa.id, next))
        assertEquals(listOf("Такси" to "5"), store.ruleSummary(alfa.id, CURRENT))
        assertEquals(CURRENT, store.rule(id).ok().month)
    }

    @Test
    fun changingTheCategoryDropsTheRecognizedName() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val alfa = store.bankNamed("Альфа")

        val id = store.replaceRule(taxi.id, "Альфа", CURRENT, CURRENT, CategoryChoice.Known("fuel"), pct("4"), false).ok()

        val rule = store.rules(alfa.id, CURRENT).single { it.id == id }
        assertEquals(
            StoredRuleSnapshot(id, "id:fuel", "fuel", "АЗС", null, "4", false, false, RuleSource.MANUAL),
            rule,
        )
        assertEquals(2, store.rules(alfa.id, CURRENT).size)
    }

    @Test
    fun changingToAnUnknownFreeTextCategory() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val alfa = store.bankNamed("Альфа")

        val id = store.replaceRule(taxi.id, "Альфа", CURRENT, CURRENT, CategoryChoice.FreeText(" Лунные  прогулки "), pct("2"), false).ok()

        assertEquals(
            StoredRuleSnapshot(id, "key:лунные прогулки", null, "Лунные прогулки", null, "2", false, false, RuleSource.MANUAL),
            store.rules(alfa.id, CURRENT).single { it.id == id },
        )
    }

    @Test
    fun anOccupiedDestinationIsReplaced() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val alfa = store.bankNamed("Альфа")
        val pharmacies = store.rules(alfa.id, CURRENT).single { it.categoryId == "pharmacies" }

        // Turning the taxi rule into a pharmacies rule replaces the imported pharmacies rule.
        val id = store.replaceRule(taxi.id, "Альфа", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("8"), false).ok()

        assertEquals(
            listOf(StoredRuleSnapshot(id, "id:pharmacies", "pharmacies", "Аптеки", null, "8", false, false, RuleSource.MANUAL)),
            store.rules(alfa.id, CURRENT),
        )
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(taxi.id)), store.rule(taxi.id))
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(pharmacies.id)), store.rule(pharmacies.id))
    }

    @Test
    fun anOccupiedDestinationInAnotherBankAndMonthIsReplaced() = runTest {
        val store = testStore()
        val taxi = store.importAlfa(CURRENT)
        val occupant = store.saveManualRule("Тинькофф", next, CURRENT, CategoryChoice.Known("taxi"), pct("3"), false).ok()
        store.saveManualRule("Тинькофф", next, CURRENT, CategoryChoice.Known("fuel"), pct("1"), false).ok()
        val tinkoff = store.bankNamed("Тинькофф")

        val id = store.replaceRule(taxi.id, "Тинькофф", next, CURRENT, CategoryChoice.FreeText("Такси"), pct("9"), false).ok()

        val rules = store.rules(tinkoff.id, next)
        assertEquals(2, rules.size)
        assertEquals("9", rules.single { it.categoryId == "taxi" }.percent)
        assertEquals(id, rules.single { it.categoryId == "taxi" }.id)
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(occupant)), store.rule(occupant))
        assertEquals(listOf("Аптеки" to "3"), store.ruleSummary(store.bankNamed("Альфа").id, CURRENT))
    }

    @Test
    fun aMissingOriginalIsNotFoundAndChangesNothing() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        store.deleteRule(taxi.id).ok()
        val before = store.everything()

        assertEquals(
            StoreResult.Err(StoreError.RuleNotFound(taxi.id)),
            store.replaceRule(taxi.id, "Сбер", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("9"), false),
        )
        assertEquals(
            StoreResult.Err(StoreError.RuleNotFound(RuleId(99))),
            store.replaceRule(RuleId(99), "Альфа", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("9"), false),
        )
        assertEquals(before, store.everything())
    }

    @Test
    fun aMonthThatIsNotWritableChangesNothing() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val before = store.everything()

        for (month in listOf(YearMonth(2026, 11), YearMonth(2027, 2))) {
            assertEquals(
                StoreResult.Err(StoreError.MonthNotWritable(month, CURRENT)),
                store.replaceRule(taxi.id, "Альфа", month, CURRENT, CategoryChoice.Known("taxi"), pct("7"), false),
            )
        }
        assertEquals(before, store.everything())
    }

    @Test
    fun anEmptyBankNameChangesNothing() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val before = store.everything()

        for (name in listOf("", "   ", "\t")) {
            assertEquals(
                StoreResult.Err(StoreError.EmptyBankName),
                store.replaceRule(taxi.id, name, CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("7"), false),
            )
        }
        assertEquals(before, store.everything())
    }

    @Test
    fun anUnknownCategoryIdLeavesBothRulesAndCreatesNoBank() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("3"), false).ok()
        val before = store.everything()

        assertEquals(
            StoreResult.Err(StoreError.UnknownCategory("no_such_category")),
            store.replaceRule(taxi.id, "Сбер", CURRENT, CURRENT, CategoryChoice.Known("no_such_category"), pct("9"), false),
        )
        assertEquals(
            StoreResult.Err(StoreError.UnknownCategory("no_such_category")),
            store.replaceRule(taxi.id, "Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("no_such_category"), pct("9"), false),
        )
        assertEquals(before, store.everything())
    }

    @Test
    fun blankFreeTextLeavesBothRulesAndCreatesNoBank() = runTest {
        val store = testStore()
        val taxi = store.importAlfa()
        val before = store.everything()

        assertEquals(
            StoreResult.Err(StoreError.EmptyCategoryName),
            store.replaceRule(taxi.id, "Сбер", CURRENT, CURRENT, CategoryChoice.FreeText(" — "), pct("9"), false),
        )
        assertEquals(before, store.everything())
    }
}
