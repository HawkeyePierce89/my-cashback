package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The recency counter and the banks' `last_used` stamps. The writes go through the internal write
 * skeleton that imports and manual rules share; task 7 repeats the key cases through those APIs.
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
        val b = store.use("B")
        val bValue = store.lastUsed(b.id)
        store.deleteBank(b.id)

        store.use("A")
        assertTrue(store.lastUsed(alfa.id) > bValue)
        assertEquals(listOf(1L, 2L, 3L), listOf(1L, bValue, store.lastUsed(alfa.id)))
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

    /** Alfa was used first and Tinkoff second, and nothing has changed since. */
    private suspend fun assertUnchanged(store: CashbackStore, alfa: Bank, tinkoff: Bank) {
        assertEquals(2L, store.recencyCounterValue())
        assertEquals(1L, store.lastUsed(alfa.id))
        assertEquals(2L, store.lastUsed(tinkoff.id))
        assertEquals(listOf(tinkoff, alfa), store.banks().first())
    }
}
