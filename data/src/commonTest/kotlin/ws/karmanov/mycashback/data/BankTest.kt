package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class BankTest {
    @Test
    fun displayFormIsTrimmedWithWhitespaceCollapsed() {
        assertEquals("Тинькофф Банк", bankDisplayName("  Тинькофф \t\n  Банк "))
        assertEquals("", bankDisplayName(" \t\n "))
    }

    @Test
    fun matchKeyIsLowerCasedWithYoFolded() {
        assertEquals("елка банк", bankMatchKey("Ёлка Банк"))
        assertEquals("альфа", bankMatchKey("АЛЬФА"))
    }

    @Test
    fun caseAndSpacingVariantsAreOneBankAndTheFirstSpellingIsKept() = runTest {
        val store = testStore()
        val first = store.use("Альфа")
        assertEquals(first, store.use(" альфа "))
        assertEquals(first, store.use("АЛЬФА"))
        assertEquals(listOf(Bank(first.id, "Альфа")), store.banks().first())
    }

    @Test
    fun yoAndYeSpellingsAreOneBank() = runTest {
        val store = testStore()
        val first = store.use("Ёлка  Банк")
        assertEquals(Bank(first.id, "Ёлка Банк"), first)
        assertEquals(first, store.use("елка банк"))
    }

    @Test
    fun emptyOrWhitespaceOnlyNameIsRejected() = runTest {
        val store = testStore()
        for (name in listOf("", "   ", "\t\n")) {
            assertEquals(StoreResult.Err(StoreError.EmptyBankName), store.writeForBank(name, CURRENT, CURRENT) { bank, _ -> bank })
        }
        assertEquals(emptyList(), store.banks().first())

        val bank = store.use("Альфа")
        assertEquals(StoreResult.Err(StoreError.EmptyBankName), store.renameBank(bank.id, "  "))
        assertEquals(listOf(bank), store.banks().first())
    }

    @Test
    fun renameToAnotherBanksMatchKeyIsTaken() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        assertEquals(StoreResult.Err(StoreError.BankNameTaken(alfa)), store.renameBank(tinkoff.id, " АЛЬФА "))
        assertEquals(listOf(tinkoff, alfa), store.banks().first())
    }

    @Test
    fun renameToOwnMatchKeyUpdatesTheSpelling() = runTest {
        val store = testStore()
        val bank = store.use("альфа")
        assertEquals(StoreResult.Ok(Bank(bank.id, "Альфа")), store.renameBank(bank.id, "Альфа"))
        assertEquals(listOf(Bank(bank.id, "Альфа")), store.banks().first())
    }

    @Test
    fun renameToANewNameMovesTheMatchKey() = runTest {
        val store = testStore()
        val bank = store.use("Тинькофф")
        assertEquals(StoreResult.Ok(Bank(bank.id, "Т-Банк")), store.renameBank(bank.id, "  Т-Банк "))
        assertEquals(Bank(bank.id, "Т-Банк"), store.use("т-банк"))
        // The old name is free again and makes a new bank.
        val old = store.use("Тинькофф")
        assertEquals(2, store.banks().first().map { it.id }.toSet().size)
        assertEquals("Тинькофф", old.name)
    }

    @Test
    fun renameOfAMissingBankIsNotFound() = runTest {
        val store = testStore()
        assertEquals(StoreResult.Err(StoreError.BankNotFound(BankId(42))), store.renameBank(BankId(42), "Альфа"))
    }

    @Test
    fun renameDoesNotChangeRecency() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        store.renameBank(alfa.id, "Альфа-Банк")
        assertEquals(2L, store.recencyCounterValue())
        assertEquals(1L, store.lastUsed(alfa.id))
        assertEquals(2L, store.lastUsed(tinkoff.id))
        assertEquals(listOf(tinkoff, Bank(alfa.id, "Альфа-Банк")), store.banks().first())
    }

    @Test
    fun deletingABankRemovesItsRules() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        val next = YearMonth(2027, 1)
        store.insertRule(alfa.id, CURRENT)
        store.insertRule(alfa.id, next)
        store.insertRule(tinkoff.id, CURRENT)

        assertEquals(StoreResult.Ok(Unit), store.deleteBank(alfa.id))
        assertEquals(0L, store.ruleCount(alfa.id, CURRENT))
        assertEquals(0L, store.ruleCount(alfa.id, next))
        assertEquals(1L, store.ruleCount(tinkoff.id, CURRENT))
        assertEquals(listOf(tinkoff), store.banks().first())
    }

    @Test
    fun deletingABankRemovesItsRulesWithoutForeignKeyEnforcement() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        store.insertRule(alfa.id, CURRENT)
        store.withDatabase { driver.execute(null, "PRAGMA foreign_keys = OFF", 0) }

        assertEquals(StoreResult.Ok(Unit), store.deleteBank(alfa.id))
        assertEquals(0L, store.ruleCount(alfa.id, CURRENT))
    }

    @Test
    fun deletingAMissingBankIsNotFound() = runTest {
        val store = testStore()
        assertEquals(StoreResult.Err(StoreError.BankNotFound(BankId(7))), store.deleteBank(BankId(7)))
    }

    @Test
    fun deletingABankLeavesTheCounterUntouched() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        store.deleteBank(tinkoff.id)
        assertEquals(2L, store.recencyCounterValue())
        assertEquals(1L, store.lastUsed(alfa.id))
    }

    @Test
    fun banksAreOrderedByRecencyThenRussianNameThenId() = runTest {
        val store = testStore()
        // Inserted directly, so all three share last_used = 0 and fall back to name order.
        store.withDatabase {
            for (name in listOf("Яндекс", "альфа", "Ёлка", "Tinkoff", "1 Банк")) {
                db.bankQueries.insert(name, bankMatchKey(name))
            }
        }
        assertEquals(listOf("1 Банк", "Tinkoff", "альфа", "Ёлка", "Яндекс"), store.banks().first().map { it.name })

        store.use("Ёлка")
        store.use("Яндекс")
        assertEquals(listOf("Яндекс", "Ёлка", "1 Банк", "Tinkoff", "альфа"), store.banks().first().map { it.name })
    }

    @Test
    fun banksFlowReEmitsOnEveryChange() = runTest {
        val store = testStore()
        val emissions = mutableListOf<List<String>>()
        backgroundScope.launch { store.banks().collect { banks -> emissions += banks.map { it.name } } }
        runCurrent()

        val alfa = store.use("Альфа")
        runCurrent()
        val tinkoff = store.use("Тинькофф")
        runCurrent()
        store.renameBank(alfa.id, "Альфа-Банк")
        runCurrent()
        store.deleteBank(tinkoff.id)
        runCurrent()

        assertEquals(
            listOf(
                emptyList(),
                listOf("Альфа"),
                listOf("Тинькофф", "Альфа"),
                listOf("Тинькофф", "Альфа-Банк"),
                listOf("Альфа-Банк"),
            ),
            emissions,
        )
    }
}
