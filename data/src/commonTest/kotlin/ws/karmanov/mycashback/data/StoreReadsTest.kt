package ws.karmanov.mycashback.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StoreReadsTest {
    private val next = YearMonth(2027, 1)

    /** A rule as the flow tests compare it: `bank category percent`. */
    private fun StoredRule.line(): String = "${bank.name} $displayName $percent"

    @Test
    fun ruleReadsAnImportedRuleWithItsBankAndMonth() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", next, CURRENT, listOf(entry("ТаКсИ", "5", upTo = true))).ok()
        val id = store.rules(alfa.id, next).single().id

        assertEquals(
            StoredRule(id, alfa, next, "taxi", "Такси", "ТаКсИ", pct("5"), true, false, RuleSource.IMPORT),
            store.rule(id).ok(),
        )
    }

    @Test
    fun ruleReadsAManualRuleOfAnUnknownCategory() = runTest {
        val store = testStore()
        val id = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("Лунные прогулки"), pct("4,5"), false).ok()

        assertEquals(
            StoredRule(id, store.bankNamed("Альфа"), CURRENT, null, "Лунные прогулки", null, pct("4.5"), false, false, RuleSource.MANUAL),
            store.rule(id).ok(),
        )
    }

    @Test
    fun aKnownCategoryReadsAsItsDictionaryName() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val stale = store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Старое такси", "5")
        val gone = store.insertRawRule(alfa.id, CURRENT, "id:gone", "gone", "Пропавшая", "3")

        assertEquals("Такси", store.rule(stale).ok().displayName)
        // An id no longer in the dictionary keeps its stored name.
        assertEquals("Пропавшая", store.rule(gone).ok().displayName)
    }

    @Test
    fun ruleOfAMissingIdIsRuleNotFound() = runTest {
        val store = testStore()
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(RuleId(42))), store.rule(RuleId(42)))

        val id = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        store.deleteRule(id).ok()
        assertEquals(StoreResult.Err(StoreError.RuleNotFound(id)), store.rule(id))
    }

    @Test
    fun ruleWithAnUnparseableStoredPercentIsRuleNotFound() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        for (raw in listOf("abc", "0", "150")) {
            val id = store.insertRawRule(alfa.id, CURRENT, "key:$raw", null, "Категория $raw", raw)
            assertEquals(StoreResult.Err(StoreError.RuleNotFound(id)), store.rule(id), raw)
        }
        // A parseable non-canonical value is read as its canonical percent.
        val id = store.insertRawRule(alfa.id, CURRENT, "key:ok", null, "Читаемая", "1.50")
        assertEquals(pct("1.5"), store.rule(id).ok().percent)
    }

    @Test
    fun bankReEmitsAfterARenameAndANullAfterADelete() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val emissions = mutableListOf<Bank?>()
        backgroundScope.launch { store.bank(alfa.id).collect { emissions += it } }
        runCurrent()

        store.renameBank(alfa.id, "Альфа-Банк").ok()
        runCurrent()
        store.deleteBank(alfa.id).ok()
        runCurrent()

        assertEquals(listOf(alfa, Bank(alfa.id, "Альфа-Банк"), null), emissions)
    }

    @Test
    fun bankOfAnUnknownIdIsNull() = runTest {
        assertNull(testStore().bank(BankId(42)).first())
    }

    @Test
    fun bankRulesPutsTheBaseRateFirstThenRussianOrder() = runTest {
        val store = testStore()
        val alfa = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(entry("Такси", "5"), entry("ёлки и палки", "2"), entry("Все покупки", "1"), entry("Аптеки", "3"), entry("Ежи", "4")),
        ).ok()
        // Another month, another bank, and an unreadable rule are not listed.
        store.saveImport("Альфа", next, CURRENT, listOf(entry("Кафе", "7"))).ok()
        store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Кино", "6"))).ok()
        store.insertRawRule(alfa.id, CURRENT, "key:сломанная", null, "Сломанная", "abc")

        assertEquals(
            listOf("Всё остальное", "Аптеки", "Ежи", "ёлки и палки", "Такси"),
            store.bankRules(alfa.id, CURRENT).first().map { it.displayName },
        )
    }

    @Test
    fun bankRulesOfAnUnknownBankIsEmpty() = runTest {
        assertEquals(emptyList(), testStore().bankRules(BankId(42), CURRENT).first())
    }

    @Test
    fun bankRulesReEmitsAfterEveryChange() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        val emissions = mutableListOf<List<String>>()
        backgroundScope.launch { store.bankRules(alfa.id, CURRENT).collect { rules -> emissions += rules.map { it.line() } } }
        runCurrent()

        // A save.
        val pharmacies = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("3"), false).ok()
        runCurrent()
        // A rule delete.
        store.deleteRule(pharmacies).ok()
        runCurrent()
        // A bank rename.
        store.renameBank(alfa.id, "Альфа-Банк").ok()
        runCurrent()
        // Cleanup of past months, from a later "current" month.
        store.deletePastMonths(next)
        runCurrent()
        // A save again, then a bank delete.
        store.saveImport("Альфа-Банк", CURRENT, CURRENT, listOf(entry("Такси", "6"))).ok()
        runCurrent()
        store.deleteBank(alfa.id).ok()
        runCurrent()

        assertEquals(
            listOf(
                listOf("Альфа Такси 5"),
                listOf("Альфа Аптеки 3", "Альфа Такси 5"),
                listOf("Альфа Такси 5"),
                listOf("Альфа-Банк Такси 5"),
                emptyList(),
                listOf("Альфа-Банк Такси 6"),
                emptyList(),
            ),
            emissions,
        )
    }

    @Test
    fun ruleAtFindsAKnownCategory() = runTest {
        val store = testStore()
        val id = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()

        assertEquals(id, store.ruleAt("Альфа", CURRENT, CategoryChoice.Known("taxi"))?.id)
        // The bank is compared by match key.
        assertEquals(id, store.ruleAt("  АЛЬФА ", CURRENT, CategoryChoice.Known("taxi"))?.id)
        assertNull(store.ruleAt("Альфа", next, CategoryChoice.Known("taxi")))
        assertNull(store.ruleAt("Альфа", CURRENT, CategoryChoice.Known("pharmacies")))
        assertNull(store.ruleAt("Тинькофф", CURRENT, CategoryChoice.Known("taxi")))
        assertNull(store.ruleAt("   ", CURRENT, CategoryChoice.Known("taxi")))
        assertNull(store.ruleAt("Альфа", CURRENT, CategoryChoice.Known("no_such_category")))
    }

    @Test
    fun ruleAtResolvesFreeTextToAKnownCategory() = runTest {
        val store = testStore()
        val id = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
            .let { store.rules(it.id, CURRENT).single().id }

        val found = store.ruleAt("Альфа", CURRENT, CategoryChoice.FreeText("  такси "))
        assertEquals(id, found?.id)
        assertEquals("taxi", found?.categoryId)
    }

    @Test
    fun ruleAtFindsAnUnknownNameByItsKey() = runTest {
        val store = testStore()
        val id = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("Лунные прогулки"), pct("4"), false).ok()

        assertEquals(id, store.ruleAt("Альфа", CURRENT, CategoryChoice.FreeText("  лунные   ПРОГУЛКИ "))?.id)
        assertNull(store.ruleAt("Альфа", CURRENT, CategoryChoice.FreeText("Солнечные прогулки")))
        assertNull(store.ruleAt("Альфа", CURRENT, CategoryChoice.FreeText("   ")))
    }

    @Test
    fun ruleAtSkipsAnUnparseableStoredPercent() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        store.insertRawRule(alfa.id, CURRENT, "id:taxi", "taxi", "Такси", "abc")
        assertNull(store.ruleAt("Альфа", CURRENT, CategoryChoice.Known("taxi")))
    }

    @Test
    fun monthsWithRulesFlowForAllBanksAndForOneBank() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val all = mutableListOf<Set<YearMonth>>()
        val alfaOnly = mutableListOf<Set<YearMonth>>()
        backgroundScope.launch { store.monthsWithRulesFlow(CURRENT).collect { all += it } }
        backgroundScope.launch { store.monthsWithRulesFlow(CURRENT, alfa.id).collect { alfaOnly += it } }
        runCurrent()

        /** Checks the latest value of both flows after a change and that both re-emitted. */
        suspend fun expect(allMonths: Set<YearMonth>, alfaMonths: Set<YearMonth>, change: suspend () -> Unit) {
            val allBefore = all.size
            val alfaBefore = alfaOnly.size
            change()
            runCurrent()
            assertTrue(all.size > allBefore && alfaOnly.size > alfaBefore, "both flows re-emit")
            assertEquals(allMonths, all.last())
            assertEquals(alfaMonths, alfaOnly.last())
            // The suspend read agrees with the flow.
            assertEquals(allMonths, store.monthsWithRules(CURRENT))
        }

        assertEquals(listOf(emptySet()), all)
        assertEquals(listOf(emptySet()), alfaOnly)

        lateinit var tinkoff: Bank
        expect(setOf(next), emptySet()) {
            tinkoff = store.saveImport("Тинькофф", next, CURRENT, listOf(entry("Такси", "5"))).ok()
        }
        var alfaRule = RuleId(0)
        expect(setOf(CURRENT, next), setOf(CURRENT)) {
            alfaRule = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        }
        expect(setOf(next), emptySet()) { store.deleteRule(alfaRule).ok() }
        // An unreadable rule does not count.
        expect(setOf(next), emptySet()) { store.insertRawRule(alfa.id, CURRENT, "key:сломанная", null, "Сломанная", "abc") }
        expect(setOf(CURRENT, next), emptySet()) {
            store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Аптеки", "3"))).ok()
        }
        // Cleanup from January deletes December's rules.
        expect(setOf(next), emptySet()) { store.deletePastMonths(next) }
        expect(setOf(next), setOf(next)) {
            store.saveImport("Альфа", next, CURRENT, listOf(entry("Кафе", "7"))).ok()
        }
        expect(setOf(next), setOf(next)) { store.deleteBank(tinkoff.id).ok() }
        expect(emptySet(), emptySet()) { store.deleteBank(alfa.id).ok() }
    }

    @Test
    fun ruleCountCountsTheBanksRulesForTheMonth() = runTest {
        val store = testStore()
        assertEquals(0, store.ruleCount("Альфа", CURRENT))
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"), entry("Аптеки", "3"))).ok()
        store.saveImport("Альфа", next, CURRENT, listOf(entry("Кафе", "7"))).ok()
        store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Кафе", "7"))).ok()
        val alfa = store.bankNamed("Альфа")
        // A plain count: an unreadable stored percent counts too.
        store.insertRawRule(alfa.id, CURRENT, "key:сломанная", null, "Сломанная", "abc")

        assertEquals(3, store.ruleCount("Альфа", CURRENT))
        // The name is folded as bankHasRules folds it.
        assertEquals(3, store.ruleCount("  АЛЬФА ", CURRENT))
        assertEquals(1, store.ruleCount("альфа", next))
        assertEquals(0, store.ruleCount("Сбер", CURRENT))
        assertEquals(0, store.ruleCount("   ", CURRENT))
        assertEquals(0, store.ruleCount("Тинькофф", next))
    }

    @Test
    fun theCommonFactoryBuildsAWorkingStore() = runTest {
        val store = createCashbackStore(::inMemoryDriver, StandardTestDispatcher(testScheduler))
        val id = store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        assertEquals("Такси", store.rule(id).ok().displayName)
    }
}
