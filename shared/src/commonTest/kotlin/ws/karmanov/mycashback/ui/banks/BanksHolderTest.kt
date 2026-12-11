package ws.karmanov.mycashback.ui.banks

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.testing.FailingDriver
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BanksHolderTest {
    private val december = YearMonth(2026, 12)

    private suspend fun CashbackStore.use(bank: String, category: String = "taxi") {
        val result = saveManualRule(bank, december, december, CategoryChoice.Known(category), Percent.parse("5")!!, upTo = false)
        assertIs<StoreResult.Ok<*>>(result)
    }

    @Test
    fun listsTheBanksMostRecentlyUsedFirst() = runTest {
        val store = testStore()
        store.use("Альфа")
        store.use("Тинькофф")
        store.use("Сбер")
        val holder = BanksHolder(store, backgroundScope)
        runCurrent()

        assertTrue(holder.state.value.loaded)
        assertEquals(listOf("Сбер", "Тинькофф", "Альфа"), holder.state.value.banks.map { it.name })

        store.use("Альфа", "pharmacies")
        runCurrent()
        assertEquals(listOf("Альфа", "Сбер", "Тинькофф"), holder.state.value.banks.map { it.name })
    }

    @Test
    fun anEmptyStoreGivesAnEmptyLoadedList() = runTest {
        val holder = BanksHolder(testStore(), backgroundScope)
        assertFalse(holder.state.value.loaded)
        runCurrent()

        assertTrue(holder.state.value.loaded)
        assertTrue(holder.state.value.banks.isEmpty())
        assertNull(holder.state.value.message)
    }

    @Test
    fun aStoreThatCannotOpenGivesAMessage() = runTest {
        val holder = BanksHolder(testStore(openDriver = { error("cannot open (test)") }), backgroundScope)
        runCurrent()

        assertEquals(UiMessage.StorageFailure, holder.state.value.message)
        assertFalse(holder.state.value.loaded)
        holder.messageShown()
        assertNull(holder.state.value.message)
    }

    @Test
    fun aFailedReadReportsOnceAndShowsTheBanksAfterTheBackoff() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        store.use("Альфа")
        driver.failing = true
        val holder = BanksHolder(store, backgroundScope)
        runCurrent()
        assertEquals(UiMessage.StorageFailure, holder.state.value.message)
        holder.messageShown()

        advanceTimeBy(1_000 + 2_000 + 1)
        runCurrent()
        assertNull(holder.state.value.message, "one message per failure streak")
        assertFalse(holder.state.value.loaded)

        driver.failing = false
        advanceTimeBy(4_000)
        runCurrent()
        assertTrue(holder.state.value.loaded)
        assertEquals(listOf("Альфа"), holder.state.value.banks.map { it.name })
        assertNull(holder.state.value.message)
    }
}
