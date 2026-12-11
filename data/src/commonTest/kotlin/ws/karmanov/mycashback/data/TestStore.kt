package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.flow.first
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.CategoryNormalizer
import ws.karmanov.mycashback.core.importing.ImportedEntry
import ws.karmanov.mycashback.core.parser.Percent
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertIs
import kotlin.test.assertNotNull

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

/** A percent from its decimal string. */
fun pct(value: String): Percent = assertNotNull(Percent.parse(value), value)

/** An import entry for the recognised [name], normalized the way the import pipeline does. */
fun entry(name: String, percent: String, upTo: Boolean = false): ImportedEntry {
    val normalized = CategoryNormalizer.normalize(name)
    val categoryId = normalized.category?.id
    return ImportedEntry(
        categoryId = categoryId,
        displayName = normalized.displayName,
        recognizedName = normalized.recognizedName,
        key = normalized.key,
        percent = pct(percent),
        upTo = upTo,
        selected = true,
        baseRate = categoryId == CategoryDictionary.BASE_RATE_ID,
        match = normalized.match,
    )
}

/** A stored rule as the tests compare it. */
data class StoredRuleSnapshot(
    val id: RuleId,
    val identity: String,
    val categoryId: String?,
    val displayName: String,
    val recognizedName: String?,
    val percent: String,
    val upTo: Boolean,
    val baseRate: Boolean,
    val source: RuleSource,
)

/** Every rule of [bank] in [month], in insertion order. */
suspend fun CashbackStore.rules(bank: BankId, month: YearMonth): List<StoredRuleSnapshot> = withDatabase {
    db.cashbackRuleQueries.overview(month.toMonthCode()).executeAsList()
        .filter { it.bank_id == bank.value }
        .mapNotNull { it.rule_id }
        .sorted()
        .map { id ->
            val row = db.cashbackRuleQueries.selectById(id).executeAsOne()
            StoredRuleSnapshot(
                id = RuleId(row.id),
                identity = row.category_identity,
                categoryId = row.category_id,
                displayName = row.display_name,
                recognizedName = row.recognized_name,
                percent = row.percent,
                upTo = row.up_to,
                baseRate = row.base_rate,
                source = RuleSource.fromDb(row.source),
            )
        }
}

/** The bank named [name] (by match key); fails when there is none. */
suspend fun CashbackStore.bankNamed(name: String): Bank =
    assertNotNull(banks().first().firstOrNull { bankMatchKey(it.name) == bankMatchKey(bankDisplayName(name)) }, name)

/** The `(displayName, percent)` pairs of [bank]'s rules in [month]. */
suspend fun CashbackStore.ruleSummary(bank: BankId, month: YearMonth): List<Pair<String, String>> =
    rules(bank, month).map { it.displayName to it.percent }

/**
 * Inserts a rule row for [bank] directly, with any stored values, bypassing the store's writes and
 * their validation. Returns its id.
 */
suspend fun CashbackStore.insertRawRule(
    bank: BankId,
    month: YearMonth,
    identity: String,
    categoryId: String?,
    displayName: String,
    percent: String,
    baseRate: Boolean = false,
): RuleId = withDatabase {
    db.cashbackRuleQueries.insert(
        bankId = bank.value,
        month = month.toMonthCode(),
        categoryIdentity = identity,
        categoryId = categoryId,
        displayName = displayName,
        recognizedName = null,
        percent = percent,
        upTo = false,
        baseRate = baseRate,
        source = RuleSource.IMPORT.dbValue,
    )
    RuleId(db.cashbackRuleQueries.lastInsertedId().executeAsOne())
}

/** The overview as readable lines: each group as `title: bank percent[*], ...` (`*` marks best). */
fun MonthOverview.summary(): List<String> = groups.map { group ->
    group.title + ": " + group.lines.joinToString { line ->
        "${line.bank.name} ${line.percent}" + if (line.best) "*" else ""
    }
}

/** The titles of the overview's groups, in order. */
fun MonthOverview.titles(): List<String> = groups.map { it.title }
