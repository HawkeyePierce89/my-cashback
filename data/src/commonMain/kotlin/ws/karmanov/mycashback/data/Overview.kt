package ws.karmanov.mycashback.data

import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.db.Overview as OverviewRow

/**
 * The cashback rules of every bank for one month, grouped by category, as the main screen shows them.
 *
 * @property groups the base-rate group "Всё остальное" first (when some bank has a base rate), then
 *   the other categories by title in Russian order. Only the groups that match the search query.
 * @property banksWithoutRules the banks with no readable rule in [month], in the order of
 *   [CashbackStore.banks]. Not filtered by the search query.
 */
data class MonthOverview(
    val month: YearMonth,
    val groups: List<CategoryGroup>,
    val banksWithoutRules: List<Bank>,
)

/**
 * The rules of one category across banks.
 *
 * @property title the dictionary display name of a known category; for an unknown category (or a
 *   known id no longer in the dictionary) the stored display name of the member whose bank has the
 *   lowest id.
 * @property categoryId the dictionary id, or null for an unknown category.
 * @property baseRate whether this is the base-rate group "Всё остальное".
 * @property lines percent descending, then bank name in Russian order, then bank id.
 */
data class CategoryGroup(
    val title: String,
    val categoryId: String?,
    val baseRate: Boolean,
    val lines: List<OverviewLine>,
)

/**
 * One bank's rule within a [CategoryGroup].
 *
 * @property best whether [percent] equals the highest percent in the group; every tied line is best.
 */
data class OverviewLine(
    val ruleId: RuleId,
    val bank: Bank,
    val percent: Percent,
    val upTo: Boolean,
    val best: Boolean,
    val source: RuleSource,
)

/**
 * Builds the overview of [month] from the rows of the `overview` query (every bank, left-joined with
 * its rules for the month), keeping only the groups that match [query] (see [matchesSearch]).
 *
 * A rule whose stored percent [Percent.parse] rejects is skipped; a bank left with no readable rule
 * is listed among [MonthOverview.banksWithoutRules].
 */
internal fun buildOverview(month: YearMonth, rows: List<OverviewRow>, query: String): MonthOverview {
    val rules = rows.mapNotNull { it.toRule() }
    val banksWithRules = rules.mapTo(HashSet()) { it.bank.id }
    val banksWithoutRules = rows
        .distinctBy { it.bank_id }
        .filter { BankId(it.bank_id) !in banksWithRules }
        .sortedWith(BANKS_WITHOUT_RULES_ORDER)
        .map { Bank(BankId(it.bank_id), it.bank_name) }

    val groups = rules
        .groupBy { it.groupKey }
        .map { (key, rules) -> buildGroup(key, rules) }
        .sortedWith(GROUP_ORDER)

    val folded = searchFold(query)
    val matching = if (folded.isEmpty()) groups else groups.filter { it.matchesSearch(folded) }
    return MonthOverview(month, matching.map { it.group }, banksWithoutRules)
}

/**
 * [text] lower-cased, `ё` folded to `е`, whitespace runs collapsed to one space and trimmed: the form
 * in which search queries and the strings they are looked for in are compared.
 */
fun searchFold(text: String): String = collapseWhitespace(foldRussian(text))

/** A rule row of the `overview` query. */
private class RuleRow(
    val ruleId: RuleId,
    val bank: Bank,
    val identity: String,
    val categoryId: String?,
    val displayName: String,
    val percent: Percent,
    val upTo: Boolean,
    val baseRate: Boolean,
    val source: RuleSource,
) {
    /** Base-rate rules form one group; every other rule is grouped by its category identity. */
    val groupKey: String get() = if (baseRate) BASE_RATE_GROUP_KEY else identity
}

/** The key of the base-rate group; it cannot collide with an identity, which is "id:" or "key:" prefixed. */
private const val BASE_RATE_GROUP_KEY = "base_rate"

/**
 * The rule of this row, or null for a bank without rules in the month or for a rule whose stored
 * percent [Percent.parse] rejects. A parseable non-canonical value such as "1.50" or "1,5" is read as
 * its canonical percent.
 */
private fun OverviewRow.toRule(): RuleRow? {
    val id = rule_id ?: return null
    val percent = Percent.parse(requireNotNull(percent)) ?: return null
    return RuleRow(
        ruleId = RuleId(id),
        bank = Bank(BankId(bank_id), bank_name),
        identity = requireNotNull(category_identity),
        categoryId = category_id,
        displayName = requireNotNull(display_name),
        percent = percent,
        upTo = requireNotNull(up_to),
        baseRate = requireNotNull(base_rate),
        source = RuleSource.fromDb(requireNotNull(source)),
    )
}

/** A group with what its search and its ordering need. */
private class BuiltGroup(
    val key: String,
    val group: CategoryGroup,
    /** Folded strings the search query is looked for in: the title, aliases and member names. */
    val searchable: List<String>,
)

private fun BuiltGroup.matchesSearch(foldedQuery: String): Boolean = searchable.any { foldedQuery in it }

private fun buildGroup(key: String, rules: List<RuleRow>): BuiltGroup {
    val baseRate = key == BASE_RATE_GROUP_KEY
    // The member whose bank has the lowest id names a group the dictionary cannot name.
    val first = rules.minWith(compareBy<RuleRow> { it.bank.id.value }.thenBy { it.ruleId.value })
    val categoryId = if (baseRate) CategoryDictionary.BASE_RATE_ID else first.categoryId
    val category = categoryId?.let { CategoryDictionary.byId(it) }
    val title = category?.displayName ?: first.displayName

    val best = rules.maxOf { it.percent }
    val lines = rules
        .sortedWith(LINE_ORDER)
        .map { OverviewLine(it.ruleId, it.bank, it.percent, it.upTo, it.percent == best, it.source) }

    val searchable = buildList {
        add(title)
        category?.let { addAll(it.aliases) }
        if (categoryId == null) rules.forEach { add(it.displayName) }
    }.map(::searchFold)

    return BuiltGroup(key, CategoryGroup(title, categoryId, baseRate, lines), searchable)
}

/** The base-rate group first, then by title in Russian order, then by group key for stability. */
private val GROUP_ORDER: Comparator<BuiltGroup> =
    compareByDescending<BuiltGroup> { it.group.baseRate }
        .thenBy(RussianOrder) { it.group.title }
        .thenBy { it.key }

/** Percent descending, then bank name in Russian order, then bank id, then rule id. */
private val LINE_ORDER: Comparator<RuleRow> =
    compareByDescending<RuleRow> { it.percent }
        .thenBy(RussianOrder) { it.bank.name }
        .thenBy { it.bank.id.value }
        .thenBy { it.ruleId.value }

/** The order of [CashbackStore.banks]: recency descending, then Russian name order, then id. */
private val BANKS_WITHOUT_RULES_ORDER: Comparator<OverviewRow> =
    compareByDescending<OverviewRow> { it.bank_last_used }
        .thenBy(RussianOrder) { it.bank_name }
        .thenBy { it.bank_id }
