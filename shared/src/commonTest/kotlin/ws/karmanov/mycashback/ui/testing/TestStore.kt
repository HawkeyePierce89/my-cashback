package ws.karmanov.mycashback.ui.testing

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.createCashbackStore

/** A fresh, empty in-memory database with foreign keys enforced. */
expect fun inMemoryDriver(): SqlDriver

/** A store on a fresh in-memory database whose dispatcher is driven by the test scheduler. */
fun TestScope.testStore(): CashbackStore =
    createCashbackStore(::inMemoryDriver, StandardTestDispatcher(testScheduler))
