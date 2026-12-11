package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The recency counter and the banks' `last_used` stamps. Most cases write through the internal write
 * skeleton that imports and manual rules share; the cases at the end repeat the key ones through the
 * public writes.
 */
class RecencyCounterTest {
    @Test
    fun aUseMovesTheBankToTheFront() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        assertEquals(listOf(tinkoff, alfa), store.banks().first())

        store.use("альфа")
        assertEquals(listOf(alfa, tinkoff), store.banks().first())
        assertEquals(3L, store.recencyCounterValue())
        assertEquals(3L, store.lastUsed(alfa.id))
    }

    @Test
    fun readsRenamesAndBankDeletesDoNotChangeRecency() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")
        val sber = store.use("Сбер")

        store.banks().first()
        store.recencyCounterValue()
        store.renameBank(alfa.id, "Альфа-Банк")
        store.deleteBank(sber.id)

        assertEquals(3L, store.recencyCounterValue())
        assertEquals(1L, store.lastUsed(alfa.id))
        assertEquals(2L, store.lastUsed(tinkoff.id))
        assertEquals(listOf(tinkoff, Bank(alfa.id, "Альфа-Банк")), store.banks().first())
    }

    @Test
    fun deleteTheNewestBankThenUseAnother() = runTest {
        val store = testStore()
        val alfa = store.use("A")
        val alfaValue = store.lastUsed(alfa.id)
        val b = store.use("B")
        val bValue = store.lastUsed(b.id)
        store.deleteBank(b.id)

        store.use("A")
        assertTrue(store.lastUsed(alfa.id) > bValue)
        assertEquals(listOf(1L, 2L, 3L), listOf(alfaValue, bValue, store.lastUsed(alfa.id)))
        assertEquals(3L, store.recencyCounterValue())
    }

    @Test
    fun deleteAllBanksThenAddOne() = runTest {
        val store = testStore()
        for (bank in listOf(store.use("A"), store.use("B"))) store.deleteBank(bank.id)
        assertEquals(emptyList(), store.banks().first())
        assertEquals(2L, store.recencyCounterValue())

        val c = store.use("C")
        assertEquals(3L, store.lastUsed(c.id))
        assertEquals(3L, store.recencyCounterValue())
    }

    @Test
    fun theCounterSurvivesReopeningTheDatabase() = runTest {
        val name = "recency-reopen.db"
        val first = testStore { fileDriver(name) }
        val alfa = first.use("Альфа")
        val tinkoff = first.use("Тинькофф")
        first.use("Альфа")
        assertEquals(listOf(alfa, tinkoff), first.banks().first())
        first.withDatabase { driver.close() }

        val second = testStore { fileDriver(name) }
        assertEquals(3L, second.recencyCounterValue())
        assertEquals(listOf(alfa, tinkoff), second.banks().first())

        second.use("Тинькофф")
        assertEquals(4L, second.lastUsed(tinkoff.id))
        assertEquals(listOf(tinkoff, alfa), second.banks().first())
    }

    @Test
    fun aRejectedMonthLeavesRecencyUnchanged() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")

        val result = store.writeForBank("Альфа", YearMonth(2026, 11), CURRENT) { bank, _ -> bank }
        assertEquals(StoreResult.Err(StoreError.MonthNotWritable(YearMonth(2026, 11), CURRENT)), result)
        assertUnchanged(store, alfa, tinkoff)
    }

    @Test
    fun aWriteRejectedInsideTheTransactionRollsEverythingBack() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")

        val existing = store.writeForBank("Альфа", CURRENT, CURRENT) { _, _ -> reject(StoreError.InvalidEntry(0)) }
        assertEquals(StoreResult.Err(StoreError.InvalidEntry(0)), existing)
        // A bank created by the rejected write is rolled back too.
        val created = store.writeForBank("Сбер", CURRENT, CURRENT) { _, _ -> reject(StoreError.InvalidEntry(1)) }
        assertEquals(StoreResult.Err(StoreError.InvalidEntry(1)), created)

        assertUnchanged(store, alfa, tinkoff)
    }

    @Test
    fun deleteTheNewestBankThenUseAnotherThroughThePublicWrites() = runTest {
        val store = testStore()
        val a = store.saveImport("A", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        val aValue = store.lastUsed(a.id)
        store.saveManualRule("B", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        val b = store.bankNamed("B")
        val bValue = store.lastUsed(b.id)
        store.deleteBank(b.id).ok()

        store.saveManualRule("A", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("6"), false).ok()
        assertEquals(listOf(1L, 2L, 3L), listOf(aValue, bValue, store.lastUsed(a.id)))
        assertEquals(3L, store.recencyCounterValue())
    }

    @Test
    fun deleteAllBanksThenImportOne() = runTest {
        val store = testStore()
        for (name in listOf("A", "B")) store.deleteBank(store.saveImport(name, CURRENT, CURRENT, emptyList()).ok().id).ok()
        assertEquals(2L, store.recencyCounterValue())

        val c = store.saveImport("C", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        assertEquals(3L, store.lastUsed(c.id))
    }

    @Test
    fun theCounterSurvivesReopeningAfterPublicWrites() = runTest {
        val name = "recency-reopen-public.db"
        val first = testStore { fileDriver(name) }
        val alfa = first.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        first.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("taxi"), pct("5"), false).ok()
        val tinkoff = first.bankNamed("Тинькофф")
        first.withDatabase { driver.close() }

        val second = testStore { fileDriver(name) }
        assertEquals(2L, second.recencyCounterValue())
        assertEquals(listOf(tinkoff, alfa), second.banks().first())
        assertEquals(listOf("Такси" to "5"), second.ruleSummary(alfa.id, CURRENT))

        second.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Аптеки", "3"))).ok()
        assertEquals(3L, second.lastUsed(alfa.id))
        assertEquals(listOf(alfa, tinkoff), second.banks().first())
    }

    @Test
    fun anInvalidImportEntryLeavesRecencyUnchanged() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")

        val bad = entry("Такси", "5").copy(category = CategoryChoice.Known("no_such_category"))
        assertEquals(
            StoreResult.Err(StoreError.InvalidEntry(1)),
            store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Аптеки", "3"), bad)),
        )
        assertEquals(
            StoreResult.Err(StoreError.InvalidEntry(0)),
            store.saveImport("Сбер", CURRENT, CURRENT, listOf(bad)),
        )
        assertUnchanged(store, alfa, tinkoff)
    }

    @Test
    fun aRejectedManualRuleLeavesRecencyUnchanged() = runTest {
        val store = testStore()
        val alfa = store.use("Альфа")
        val tinkoff = store.use("Тинькофф")

        store.saveManualRule("Альфа", YearMonth(2027, 2), CURRENT, CategoryChoice.Known("taxi"), pct("5"), false)
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.Known("no_such_category"), pct("5"), false)
        store.saveManualRule("Сбер", CURRENT, CURRENT, CategoryChoice.FreeText(""), pct("5"), false)
        assertUnchanged(store, alfa, tinkoff)
    }

    /** Alfa was used first and Tinkoff second, and nothing has changed since. */
    private suspend fun assertUnchanged(store: CashbackStore, alfa: Bank, tinkoff: Bank) {
        assertEquals(2L, store.recencyCounterValue())
        assertEquals(1L, store.lastUsed(alfa.id))
        assertEquals(2L, store.lastUsed(tinkoff.id))
        assertEquals(listOf(tinkoff, alfa), store.banks().first())
    }
}
