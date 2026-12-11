package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.YearMonth
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertIs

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

/** The current month the store tests write against. */
val CURRENT: YearMonth = YearMonth(2026, 12)

/**
 * Uses the bank [name] the way a successful import or manual rule does (find or create it and bump
 * its recency) and returns it.
 */
suspend fun CashbackStore.use(name: String, month: YearMonth = CURRENT): Bank {
    val result = writeForBank(name, month, CURRENT) { bank, _ -> bank }
    return assertIs<StoreResult.Ok<Bank>>(result).value
}

/** The bank's `last_used` recency stamp. */
suspend fun CashbackStore.lastUsed(id: BankId): Long =
    withDatabase { db.bankQueries.selectById(id.value).executeAsOne().last_used }

/** Inserts a rule for [bank] directly, bypassing the store's writes. */
suspend fun CashbackStore.insertRule(bank: BankId, month: YearMonth, categoryId: String = "taxi") {
    withDatabase {
        db.cashbackRuleQueries.insert(
            bankId = bank.value,
            month = month.toMonthCode(),
            categoryIdentity = CategoryIdentity.known(categoryId).value,
            categoryId = categoryId,
            displayName = categoryId,
            recognizedName = null,
            percent = "5",
            upTo = false,
            baseRate = false,
            source = RuleSource.IMPORT.dbValue,
        )
    }
}

/** How many rules [bank] has in [month]. */
suspend fun CashbackStore.ruleCount(bank: BankId, month: YearMonth): Long =
    withDatabase { db.cashbackRuleQueries.countForBankMonth(bank.value, month.toMonthCode()).executeAsOne() }
