package ws.karmanov.mycashback.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import ws.karmanov.mycashback.data.db.CashbackDatabase
import ws.karmanov.mycashback.data.db.Bank as BankRow

/**
 * Local storage of banks and their monthly cashback rules.
 *
 * Construction does no I/O. The database is opened by the first operation (a suspend call or the
 * first collection of a flow), on [dispatcher], exactly once.
 *
 * Create it with the platform factory `createCashbackStore`.
 *
 * @param openDriver builds the platform driver. Called once, on [dispatcher].
 * @param dispatcher every database access runs on it; the platform factories pass `Dispatchers.IO`.
 */
class CashbackStore internal constructor(
    private val openDriver: () -> SqlDriver,
    private val dispatcher: CoroutineDispatcher,
) {
    private val openMutex = Mutex()
    private var opened: OpenDatabase? = null

    /** Opens the database on first use. Must run on [dispatcher]. */
    internal suspend fun ensureOpen(): OpenDatabase = openMutex.withLock {
        opened ?: open().also { opened = it }
    }

    private fun open(): OpenDatabase {
        val driver = openDriver()
        val schema = CashbackDatabase.Schema
        // The Android and iOS drivers create or migrate the schema themselves and leave
        // user_version at the schema version; a bare driver (JDBC in the host tests) does not.
        val version = driver.userVersion()
        if (version == 0L) {
            schema.create(driver)
            driver.execute(null, "PRAGMA user_version = ${schema.version}", 0)
        } else if (version < schema.version) {
            schema.migrate(driver, version, schema.version)
            driver.execute(null, "PRAGMA user_version = ${schema.version}", 0)
        }
        return OpenDatabase(driver, CashbackDatabase(driver))
    }

    /** Runs [block] against the open database on the store dispatcher, opening it first if needed. */
    internal suspend fun <T> withDatabase(block: suspend OpenDatabase.() -> T): T =
        withContext(dispatcher) { ensureOpen().block() }

    /**
     * A flow of the query's rows that re-emits whenever a table the query reads changes. The
     * database is opened, and the rows are read, on the store dispatcher.
     */
    internal fun <T : Any> queryFlow(query: OpenDatabase.() -> Query<T>): Flow<List<T>> =
        flow { emitAll(ensureOpen().query().asFlow().mapToList(dispatcher)) }.flowOn(dispatcher)

    /**
     * Every bank: the most recently used first (by the last successful import or manual rule), then by
     * name in Russian order, then by id. Re-emits whenever a bank is added, renamed, deleted or used.
     */
    fun banks(): Flow<List<Bank>> =
        queryFlow { db.bankQueries.selectAll() }
            .map { rows -> rows.sortedWith(BANK_ORDER).map { it.toBank() } }
            .flowOn(dispatcher)

    /**
     * Renames bank [id] to the display form of [newName].
     *
     * Fails with [StoreError.EmptyBankName] when the name is empty, [StoreError.BankNotFound] when
     * there is no such bank, and [StoreError.BankNameTaken] when another bank has the same match key.
     * A rename to the bank's own match key only changes the spelling. Recency does not change.
     */
    suspend fun renameBank(id: BankId, newName: String): StoreResult<Bank> {
        val name = bankDisplayName(newName)
        if (name.isEmpty()) return StoreResult.Err(StoreError.EmptyBankName)
        val matchKey = bankMatchKey(name)
        return withDatabase {
            rejectingTransaction {
                db.bankQueries.selectById(id.value).executeAsOneOrNull()
                    ?: reject(StoreError.BankNotFound(id))
                val other = db.bankQueries.selectByMatchKey(matchKey).executeAsOneOrNull()
                if (other != null && other.id != id.value) reject(StoreError.BankNameTaken(other.toBank()))
                db.bankQueries.rename(name = name, matchKey = matchKey, id = id.value)
                Bank(id, name)
            }
        }
    }

    /**
     * Deletes bank [id] and all its rules in one transaction. The rules are deleted explicitly, so
     * this does not depend on foreign-key enforcement. The recency counter is left untouched.
     */
    suspend fun deleteBank(id: BankId): StoreResult<Unit> = withDatabase {
        rejectingTransaction {
            db.bankQueries.selectById(id.value).executeAsOneOrNull() ?: reject(StoreError.BankNotFound(id))
            db.cashbackRuleQueries.deleteForBank(id.value)
            db.bankQueries.deleteById(id.value)
            Unit
        }
    }

    /**
     * The skeleton of every rule write (imports and manual rules): checks the month, then in one
     * transaction finds or creates the bank named [bankName], runs [block] and bumps the recency of
     * the counter and the bank.
     *
     * The month check and the name check run before any database work. [block] can [reject] the
     * write; that rolls back the whole transaction, bank creation and recency included, and the
     * error is returned.
     */
    internal suspend fun <T> writeForBank(
        bankName: String,
        month: YearMonth,
        currentMonth: YearMonth,
        block: OpenDatabase.(bank: Bank, month: Long) -> T,
    ): StoreResult<T> {
        monthNotWritable(month, currentMonth)?.let { return StoreResult.Err(it) }
        val name = bankDisplayName(bankName)
        if (name.isEmpty()) return StoreResult.Err(StoreError.EmptyBankName)
        return withDatabase {
            rejectingTransaction {
                val bank = findOrCreateBank(name)
                val value = block(bank, month.toMonthCode())
                bumpRecency(bank.id)
                value
            }
        }
    }

    /** The recency counter, which every successful import and manual rule increments. For tests. */
    internal suspend fun recencyCounterValue(): Long =
        withDatabase { db.recencyCounterQueries.recencyCounterValue().executeAsOne() }
}

/** The driver and the generated database, once opened. */
internal class OpenDatabase(
    val driver: SqlDriver,
    val db: CashbackDatabase,
)

/** Bank order of [CashbackStore.banks]: recency descending, then Russian name order, then id. */
private val BANK_ORDER: Comparator<BankRow> =
    compareByDescending<BankRow> { it.last_used }
        .thenBy(RussianOrder) { it.name }
        .thenBy { it.id }

internal fun BankRow.toBank(): Bank = Bank(BankId(id), name)

/**
 * [StoreError.MonthNotWritable] unless [target] is [current] or the month after it. The store never
 * reads the clock: the caller supplies [current].
 */
internal fun monthNotWritable(target: YearMonth, current: YearMonth): StoreError.MonthNotWritable? =
    if (target == current || target == current.plusMonth()) null else StoreError.MonthNotWritable(target, current)

/** Thrown inside a store transaction to roll it back and return [error]. */
internal class WriteRejected(val error: StoreError) : RuntimeException(error.toString())

/** Rolls back the current [rejectingTransaction] and makes it return [error]. */
internal fun reject(error: StoreError): Nothing = throw WriteRejected(error)

/**
 * Runs [block] in one transaction. A [reject] inside it rolls the transaction back and becomes
 * [StoreResult.Err]; any other exception rolls back and propagates.
 */
internal fun <T> OpenDatabase.rejectingTransaction(block: OpenDatabase.() -> T): StoreResult<T> =
    try {
        StoreResult.Ok(db.transactionWithResult { block() })
    } catch (e: WriteRejected) {
        StoreResult.Err(e.error)
    }

/**
 * The bank whose match key is that of [displayName], created with this spelling if there is none.
 * An existing bank keeps its first spelling. Must run inside a transaction.
 */
internal fun OpenDatabase.findOrCreateBank(displayName: String): Bank {
    val matchKey = bankMatchKey(displayName)
    db.bankQueries.selectByMatchKey(matchKey).executeAsOneOrNull()?.let { return it.toBank() }
    db.bankQueries.insert(name = displayName, matchKey = matchKey)
    return Bank(BankId(db.bankQueries.lastInsertedId().executeAsOne()), displayName)
}

/**
 * Increments the recency counter and stamps bank [id] with the new value. Runs only inside a
 * successful rule write, as its last step.
 */
internal fun OpenDatabase.bumpRecency(id: BankId) {
    db.recencyCounterQueries.incrementCounter()
    db.bankQueries.touch(id.value)
}

/** `PRAGMA user_version`: the schema version stored in the database file, 0 for a new database. */
internal fun SqlDriver.userVersion(): Long = pragmaLong("user_version")

/** Reads an integer `PRAGMA`. */
internal fun SqlDriver.pragmaLong(name: String): Long =
    executeQuery(
        identifier = null,
        sql = "PRAGMA $name",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L) },
        parameters = 0,
    ).value
