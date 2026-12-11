package ws.karmanov.mycashback.ui.testing

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.createCashbackStore
import kotlin.coroutines.CoroutineContext

/** A fresh, empty in-memory database with foreign keys enforced. */
expect fun inMemoryDriver(): SqlDriver

/**
 * A store on a fresh in-memory database whose dispatcher is driven by the test scheduler.
 *
 * @param openDriver builds the driver; a test wraps [inMemoryDriver] to make it fail.
 * @param dispatcher the store dispatcher; a test passes a [HeldDispatcher] to hold database work.
 */
fun TestScope.testStore(
    openDriver: () -> SqlDriver = ::inMemoryDriver,
    dispatcher: CoroutineDispatcher = StandardTestDispatcher(testScheduler),
): CashbackStore = createCashbackStore(openDriver, dispatcher)

/**
 * A dispatcher that forwards to [target] but, while [holding], keeps every dispatched block until
 * [release]. It lets a test observe the state before the store work runs.
 */
class HeldDispatcher(private val target: CoroutineDispatcher) : CoroutineDispatcher() {
    private val held = mutableListOf<Pair<CoroutineContext, Runnable>>()

    var holding: Boolean = false
        private set

    /** How many blocks wait for [release]. */
    val heldCount: Int get() = held.size

    fun hold() {
        holding = true
    }

    /** Stops holding and forwards the kept blocks in order. */
    fun release() {
        holding = false
        val blocks = held.toList()
        held.clear()
        for ((context, block) in blocks) target.dispatch(context, block)
    }

    /**
     * Forwards only the oldest kept block and keeps holding, so a test can let the store work run
     * one step at a time. Returns false when nothing was held.
     */
    fun releaseOne(): Boolean {
        if (held.isEmpty()) return false
        val (context, block) = held.removeAt(0)
        target.dispatch(context, block)
        return true
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (holding) held += context to block else target.dispatch(context, block)
    }
}

/** A driver that fails every statement while [failing] is set, and otherwise forwards to [delegate]. */
class FailingDriver(private val delegate: SqlDriver) : SqlDriver by delegate {
    var failing: Boolean = false

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (app.cash.sqldelight.db.SqlCursor) -> app.cash.sqldelight.db.QueryResult<R>,
        parameters: Int,
        binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?,
    ): app.cash.sqldelight.db.QueryResult<R> {
        check(!failing) { "storage failure (test)" }
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?,
    ): app.cash.sqldelight.db.QueryResult<Long> {
        check(!failing) { "storage failure (test)" }
        return delegate.execute(identifier, sql, parameters, binders)
    }
}

/**
 * A driver that forwards to [delegate] and counts the rule inserts, so a test can tell one write
 * from two even when the second would leave the same rows behind.
 */
class CountingDriver(private val delegate: SqlDriver) : SqlDriver by delegate {
    private val ruleInsert = Regex("""(?i)^\s*insert\s+into\s+cashback_rule\b""")

    /** How many rows were inserted into the rule table; a test may reset it. */
    var ruleInserts: Int = 0

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?,
    ): app.cash.sqldelight.db.QueryResult<Long> {
        val result = delegate.execute(identifier, sql, parameters, binders)
        if (ruleInsert.containsMatchIn(sql)) ruleInserts++
        return result
    }
}
