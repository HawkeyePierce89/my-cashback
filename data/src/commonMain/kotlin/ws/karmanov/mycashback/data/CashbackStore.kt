package ws.karmanov.mycashback.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.db.CashbackDatabase
import ws.karmanov.mycashback.data.db.Bank as BankRow

/**
 * Local storage of banks and their monthly cashback rules.
 *
 * Construction does no I/O. The database is opened by the first operation (a suspend call or the
 * first collection of a flow), on [dispatcher], exactly once.
 *
 * Create it with the platform factory `createCashbackStore`, or, in tests and custom hosts, with the
 * common [createCashbackStore] that takes a driver.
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

    /**
     * Opens the driver and creates the schema when needed. On failure the driver is closed and
     * nothing is remembered, so the next operation tries again.
     */
    private fun open(): OpenDatabase {
        val driver = openDriver()
        try {
            // The Android and iOS drivers create or migrate the schema themselves and leave
            // user_version at the schema version. A bare driver (JDBC in the host tests) leaves a new
            // file at 0; the host tests never open an older schema, so creating it is enough.
            if (driver.userVersion() == 0L) {
                val schema = CashbackDatabase.Schema
                schema.create(driver)
                driver.execute(null, "PRAGMA user_version = ${schema.version}", 0)
            }
            return OpenDatabase(driver, CashbackDatabase(driver))
        } catch (e: Throwable) {
            driver.close()
            throw e
        }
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

    /**
     * Saves an import as the rules of bank [bankName] for [month], replacing every rule (imported or
     * manual) the bank had for that month. An empty [entries] list clears the bank's month. Pass
     * only the entries the user confirmed. Each rule takes its identity and display name from
     * [ConfirmedEntry.category] and keeps [ConfirmedEntry.recognizedName] as provenance; the source
     * is [RuleSource.IMPORT].
     *
     * Runs in one transaction: find or create the bank, delete its rules for the month, validate
     * every entry, collapse the entries by category identity (the higher percent wins, the first
     * entry on a tie), insert them in order, and bump recency as the last step.
     *
     * Fails with [StoreError.MonthNotWritable] unless [month] is [currentMonth] or the next one, with
     * [StoreError.EmptyBankName] for an empty name, and with [StoreError.InvalidEntry] for the first
     * entry (by index in [entries]) whose category id is not in the dictionary or whose free text
     * resolves to [CategoryResolution.Empty]. A failure changes nothing.
     *
     * @return the bank the rules were saved for.
     */
    suspend fun saveImport(
        bankName: String,
        month: YearMonth,
        currentMonth: YearMonth,
        entries: List<ConfirmedEntry>,
    ): StoreResult<Bank> = writeForBank(bankName, month, currentMonth) { bank, code ->
        db.cashbackRuleQueries.deleteForBankMonth(bank.id.value, code)
        val rules = entries.mapIndexed { index, entry -> entry.toNewRule() ?: reject(StoreError.InvalidEntry(index)) }
        for (rule in collapseByIdentity(rules)) insertRule(bank.id, code, rule)
        bank
    }

    /**
     * Saves a hand-made rule of bank [bankName] for [month], replacing the bank's rule for the same
     * category in that month, if any. The rule has no recognised name. Bumps recency.
     *
     * A [CategoryChoice.FreeText] name goes through the category normalizer and may resolve to a
     * dictionary category.
     *
     * Fails with [StoreError.MonthNotWritable], [StoreError.EmptyBankName],
     * [StoreError.UnknownCategory] for a [CategoryChoice.Known] id that is not in the dictionary, and
     * [StoreError.EmptyCategoryName] for blank free text. A failure changes nothing.
     */
    suspend fun saveManualRule(
        bankName: String,
        month: YearMonth,
        currentMonth: YearMonth,
        category: CategoryChoice,
        percent: Percent,
        upTo: Boolean,
    ): StoreResult<RuleId> = writeForBank(bankName, month, currentMonth) { bank, code ->
        val rule = category.toNewRule(percent, upTo)
        db.cashbackRuleQueries.deleteForBankMonthIdentity(bank.id.value, code, rule.identity.value)
        insertRule(bank.id, code, rule)
    }

    /**
     * Edits rule [original]: replaces it with a hand-made rule of bank [bankName] for [month] with
     * [category], [percent] and [upTo]. The bank, the month and the category may all differ from the
     * original's.
     *
     * Runs in one transaction: find or create the bank, delete the original, delete whatever rule
     * occupies the destination (the bank, the month and the category identity, resolved as
     * [saveManualRule] does), insert the new rule with source [RuleSource.MANUAL], and bump recency
     * as the last step. The new rule keeps the original's recognised name only when its category
     * identity is unchanged.
     *
     * Fails with [StoreError.MonthNotWritable], [StoreError.EmptyBankName],
     * [StoreError.RuleNotFound] when [original] no longer exists, [StoreError.UnknownCategory] for a
     * [CategoryChoice.Known] id that is not in the dictionary, and [StoreError.EmptyCategoryName] for
     * blank free text. A failure changes nothing: the original and the destination occupant stay.
     *
     * @return the id of the new rule.
     */
    suspend fun replaceRule(
        original: RuleId,
        bankName: String,
        month: YearMonth,
        currentMonth: YearMonth,
        category: CategoryChoice,
        percent: Percent,
        upTo: Boolean,
    ): StoreResult<RuleId> = writeForBank(bankName, month, currentMonth) { bank, code ->
        val old = db.cashbackRuleQueries.selectById(original.value).executeAsOneOrNull()
            ?: reject(StoreError.RuleNotFound(original))
        val rule = category.toNewRule(percent, upTo).let { rule ->
            if (rule.identity.value == old.category_identity) rule.copy(recognizedName = old.recognized_name) else rule
        }
        db.cashbackRuleQueries.deleteById(original.value)
        db.cashbackRuleQueries.deleteForBankMonthIdentity(bank.id.value, code, rule.identity.value)
        insertRule(bank.id, code, rule)
    }

    /** Deletes rule [id]. Fails with [StoreError.RuleNotFound]. Recency does not change. */
    suspend fun deleteRule(id: RuleId): StoreResult<Unit> = withDatabase {
        rejectingTransaction {
            db.cashbackRuleQueries.selectById(id.value).executeAsOneOrNull() ?: reject(StoreError.RuleNotFound(id))
            db.cashbackRuleQueries.deleteById(id.value)
            Unit
        }
    }

    /**
     * Whether the bank named [bankName] (compared by match key) has any rule for [month]. An empty or
     * unknown name gives false.
     */
    suspend fun bankHasRules(bankName: String, month: YearMonth): Boolean = ruleCount(bankName, month) > 0

    /**
     * How many rules the bank named [bankName] (compared by match key, as in [bankHasRules]) has for
     * [month]; what a [saveImport] for that bank and month would replace. An empty or unknown name
     * gives 0. A plain count: a rule with an unreadable stored percent is counted too.
     */
    suspend fun ruleCount(bankName: String, month: YearMonth): Int {
        val name = bankDisplayName(bankName)
        if (name.isEmpty()) return 0
        return withDatabase {
            val bank = db.bankQueries.selectByMatchKey(bankMatchKey(name)).executeAsOneOrNull() ?: return@withDatabase 0
            db.cashbackRuleQueries.countForBankMonth(bank.id, month.toMonthCode()).executeAsOne().toInt()
        }
    }

    /**
     * Deletes every rule of a month before [currentMonth], in one transaction, and returns how many
     * were deleted. Banks are kept, even those left with no rules. Recency does not change.
     */
    suspend fun deletePastMonths(currentMonth: YearMonth): Int = withDatabase {
        val code = currentMonth.toMonthCode()
        db.transactionWithResult {
            val count = db.cashbackRuleQueries.countBefore(code).executeAsOne()
            db.cashbackRuleQueries.deleteBefore(code)
            count.toInt()
        }
    }

    /**
     * Which of [currentMonth] and the month after it have at least one readable rule of any bank. A
     * rule whose stored percent [Percent.parse] rejects does not count.
     */
    suspend fun monthsWithRules(currentMonth: YearMonth): Set<YearMonth> = monthsWithRulesFlow(currentMonth).first()

    /**
     * Which of [currentMonth] and the month after it have at least one readable rule, of bank
     * [bankId] or, when it is null, of any bank. A rule whose stored percent [Percent.parse] rejects
     * does not count. Re-emits after every change to rules: imports, manual rules, edits, deletes,
     * bank deletes and cleanup.
     */
    fun monthsWithRulesFlow(currentMonth: YearMonth, bankId: BankId? = null): Flow<Set<YearMonth>> {
        val months = writableMonthCodes(currentMonth)
        val rows = if (bankId == null) {
            queryFlow { db.cashbackRuleQueries.monthPercentsAmong(months, ::MonthPercent) }
        } else {
            queryFlow { db.cashbackRuleQueries.monthPercentsAmongForBank(bankId.value, months, ::MonthPercent) }
        }
        return rows.map { it.readableMonths() }.flowOn(dispatcher)
    }

    /**
     * Rule [id] with its bank. Fails with [StoreError.RuleNotFound] when there is no such rule or its
     * stored percent [Percent.parse] rejects.
     */
    suspend fun rule(id: RuleId): StoreResult<StoredRule> {
        val rule = withDatabase { db.cashbackRuleQueries.selectWithBankById(id.value, ::RuleWithBankRow).executeAsOneOrNull() }
            ?.toStoredRule()
        return if (rule != null) StoreResult.Ok(rule) else StoreResult.Err(StoreError.RuleNotFound(id))
    }

    /** Bank [id], or null when there is no such bank. Re-emits when the bank is renamed or deleted. */
    fun bank(id: BankId): Flow<Bank?> =
        queryFlow { db.bankQueries.selectById(id.value) }
            .map { rows -> rows.firstOrNull()?.toBank() }
            .flowOn(dispatcher)

    /**
     * The readable rules of bank [bankId] for [month]: the base rate first, then by display name in
     * Russian order, then by id. A rule whose stored percent [Percent.parse] rejects is skipped.
     * Re-emits after every change to the bank or its rules; an unknown bank gives an empty list.
     */
    fun bankRules(bankId: BankId, month: YearMonth): Flow<List<StoredRule>> {
        val code = month.toMonthCode()
        return queryFlow { db.cashbackRuleQueries.selectWithBankForBankMonth(bankId.value, code, ::RuleWithBankRow) }
            .map { rows -> rows.mapNotNull { it.toStoredRule() }.sortedWith(STORED_RULE_ORDER) }
            .flowOn(dispatcher)
    }

    /**
     * The rule that a save of [category] for bank [bankName] (compared by match key) in [month] would
     * replace: the rule with the same category identity, resolved exactly as [saveManualRule] does.
     * Null when the bank or the rule does not exist, when the category cannot be saved (an id not in
     * the dictionary, blank free text), or when the rule's stored percent [Percent.parse] rejects.
     */
    suspend fun ruleAt(bankName: String, month: YearMonth, category: CategoryChoice): StoredRule? {
        val name = bankDisplayName(bankName)
        if (name.isEmpty()) return null
        val identity = category.identityOrNull() ?: return null
        return withDatabase {
            val bank = db.bankQueries.selectByMatchKey(bankMatchKey(name)).executeAsOneOrNull() ?: return@withDatabase null
            db.cashbackRuleQueries
                .selectWithBankForBankMonthIdentity(bank.id, month.toMonthCode(), identity.value, ::RuleWithBankRow)
                .executeAsOneOrNull()
        }?.toStoredRule()
    }

    /**
     * The cashback rules of every bank for [month], grouped by category, filtered by [query].
     *
     * Built from one query, `bank LEFT JOIN cashback_rule` for the month, so it re-emits after any
     * change to banks or rules: imports, manual rules, rule and bank deletes, renames and cleanup.
     * Grouping, ordering and search run on the store dispatcher.
     *
     * A group matches [query] when the folded query (lower-cased, `ё` as `е`, whitespace collapsed
     * and trimmed) is a substring of its folded title, of a dictionary alias of its category, or,
     * for an unknown category, of a member's stored name. A matching group is kept whole; a blank
     * query keeps every group. [MonthOverview.banksWithoutRules] is never filtered.
     */
    fun overview(month: YearMonth, query: String = ""): Flow<MonthOverview> {
        val code = month.toMonthCode()
        return queryFlow { db.cashbackRuleQueries.overview(code) }
            .map { rows -> buildOverview(month, rows, query) }
            .flowOn(dispatcher)
    }

    /** The recency counter, which every successful import, manual rule and rule edit increments. For tests. */
    internal suspend fun recencyCounterValue(): Long =
        withDatabase { db.recencyCounterQueries.recencyCounterValue().executeAsOne() }
}

/**
 * Creates a store on any driver: for tests (an in-memory driver) and custom hosts. The apps use the
 * platform factory instead.
 *
 * Does no I/O. [openDriver] is called once, on [dispatcher], by the store's first operation. A driver
 * that leaves `PRAGMA user_version` at 0 gets the current schema created; any other driver must create
 * or migrate the schema itself, as the platform drivers do.
 *
 * @param dispatcher every database access runs on it.
 */
fun createCashbackStore(openDriver: () -> SqlDriver, dispatcher: CoroutineDispatcher): CashbackStore =
    CashbackStore(openDriver, dispatcher)

/** The driver and the generated database, once opened. */
internal class OpenDatabase(
    val driver: SqlDriver,
    val db: CashbackDatabase,
)

/** The month codes of [currentMonth] and the month after it: the months the store can write. */
private fun writableMonthCodes(currentMonth: YearMonth): List<Long> =
    listOf(currentMonth, currentMonth.plusMonth()).map { it.toMonthCode() }

/** A row of the `monthPercentsAmong*` queries; its constructor is their row mapper. */
private class MonthPercent(val month: Long, val percent: String)

/** The months of the rows whose stored percent [Percent.parse] accepts. */
private fun List<MonthPercent>.readableMonths(): Set<YearMonth> =
    filter { Percent.parse(it.percent) != null }.mapTo(HashSet()) { monthFromCode(it.month) }

/**
 * A rule row joined with its bank's name, in the column order of the `selectWithBank*` queries, so
 * its constructor is their row mapper.
 */
private class RuleWithBankRow(
    val id: Long,
    val bankId: Long,
    val month: Long,
    val categoryIdentity: String,
    val categoryId: String?,
    val displayName: String,
    val recognizedName: String?,
    val percent: String,
    val upTo: Boolean,
    val baseRate: Boolean,
    val source: String,
    val bankName: String,
)

/**
 * The rule of this row, or null when its stored percent [Percent.parse] rejects. A known category
 * still in the dictionary takes its dictionary display name, as the overview does.
 */
private fun RuleWithBankRow.toStoredRule(): StoredRule? {
    val parsed = Percent.parse(percent) ?: return null
    return StoredRule(
        id = RuleId(id),
        bank = Bank(BankId(bankId), bankName),
        month = monthFromCode(month),
        categoryId = categoryId,
        displayName = categoryId?.let { CategoryDictionary.byId(it)?.displayName } ?: displayName,
        recognizedName = recognizedName,
        percent = parsed,
        upTo = upTo,
        baseRate = baseRate,
        source = RuleSource.fromDb(source),
    )
}

/** The order of [CashbackStore.bankRules]: the base rate first, then Russian display name order, then id. */
private val STORED_RULE_ORDER: Comparator<StoredRule> =
    compareByDescending<StoredRule> { it.baseRate }
        .thenBy(RussianOrder) { it.displayName }
        .thenBy { it.id.value }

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
