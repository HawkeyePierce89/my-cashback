package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.CoroutineContext

/** A fresh, empty in-memory database with foreign keys enforced. */
expect fun inMemoryDriver(): SqlDriver

/**
 * A database file [name] in a temporary directory shared by the whole test run, with foreign keys
 * enforced. Two calls with the same name open the same file, for reopen tests.
 */
expect fun fileDriver(name: String): SqlDriver

/** A store on [openDriver] whose dispatcher is driven by the test scheduler. */
fun TestScope.testStore(openDriver: () -> SqlDriver = ::inMemoryDriver): CashbackStore =
    CashbackStore(openDriver, StandardTestDispatcher(testScheduler))

/** Delegates to [delegate] and records whether a block it dispatched is running right now. */
class RecordingDispatcher(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {
    var dispatching: Boolean = false
        private set

    var dispatches: Int = 0
        private set

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatches++
        delegate.dispatch(context, Runnable {
            dispatching = true
            try {
                block.run()
            } finally {
                dispatching = false
            }
        })
    }
}
