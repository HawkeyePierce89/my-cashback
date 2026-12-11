package ws.karmanov.mycashback.data

import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.parser.Percent

/** A validated rule about to be inserted for some bank and month. */
internal data class NewRule(
    val identity: CategoryIdentity,
    val categoryId: String?,
    val displayName: String,
    val recognizedName: String?,
    val percent: Percent,
    val upTo: Boolean,
    val baseRate: Boolean,
    val source: RuleSource,
)

/** What a rule stored for a [CategoryChoice] holds about its category. */
private data class ResolvedCategory(
    val identity: CategoryIdentity,
    val categoryId: String?,
    val displayName: String,
    val baseRate: Boolean,
)

private fun Category.resolved() = ResolvedCategory(
    identity = CategoryIdentity.known(id),
    categoryId = id,
    displayName = displayName,
    baseRate = id == CategoryDictionary.BASE_RATE_ID,
)

/**
 * What a rule saved for this choice stores about its category, or the reason no rule can be saved:
 * [StoreError.UnknownCategory] for a [CategoryChoice.Known] id that is not in the dictionary, and
 * [StoreError.EmptyCategoryName] for free text that [CategoryCatalog.resolve] gives
 * [CategoryResolution.Empty]. Free text goes through [CategoryCatalog.resolve], so the store agrees
 * with the category picker.
 */
private fun CategoryChoice.resolve(): StoreResult<ResolvedCategory> = when (this) {
    is CategoryChoice.Known -> CategoryDictionary.byId(categoryId)?.let { StoreResult.Ok(it.resolved()) }
        ?: StoreResult.Err(StoreError.UnknownCategory(categoryId))
    is CategoryChoice.FreeText -> when (val resolution = CategoryCatalog.resolve(text)) {
        is CategoryResolution.Known -> StoreResult.Ok(resolution.category.resolved())
        is CategoryResolution.New -> StoreResult.Ok(
            ResolvedCategory(
                identity = CategoryIdentity.unknown(resolution.key),
                categoryId = null,
                displayName = resolution.displayName,
                baseRate = false,
            ),
        )
        CategoryResolution.Empty -> StoreResult.Err(StoreError.EmptyCategoryName)
    }
}

private fun ResolvedCategory.toNewRule(recognizedName: String?, percent: Percent, upTo: Boolean, source: RuleSource) =
    NewRule(
        identity = identity,
        categoryId = categoryId,
        displayName = displayName,
        recognizedName = recognizedName,
        percent = percent,
        upTo = upTo,
        baseRate = baseRate,
        source = source,
    )

/**
 * The manual rule for this choice, with no recognised name. Rejects with
 * [StoreError.UnknownCategory] or [StoreError.EmptyCategoryName] when no rule can be saved for the
 * choice. Must run inside a [rejectingTransaction].
 */
internal fun CategoryChoice.toNewRule(percent: Percent, upTo: Boolean): NewRule = when (val result = resolve()) {
    is StoreResult.Ok -> result.value.toNewRule(recognizedName = null, percent, upTo, RuleSource.MANUAL)
    is StoreResult.Err -> reject(result.error)
}

/**
 * The identity a rule saved for this choice gets, or null when no rule can be saved for it: a
 * [CategoryChoice.Known] id that is not in the dictionary, or free text that resolves to
 * [CategoryResolution.Empty]. Agrees with [toNewRule].
 */
internal fun CategoryChoice.identityOrNull(): CategoryIdentity? = (resolve() as? StoreResult.Ok)?.value?.identity

/**
 * The imported rule for this confirmed entry, or null when its category cannot be stored (an id not
 * in the dictionary, or free text that resolves to [CategoryResolution.Empty]). The identity and the
 * display name come from [ConfirmedEntry.category]; the recognised name is stored as given.
 */
internal fun ConfirmedEntry.toNewRule(): NewRule? =
    (category.resolve() as? StoreResult.Ok)?.value?.toNewRule(recognizedName, percent, upTo, RuleSource.IMPORT)

/**
 * One rule per identity, in the order the identities first appear. Of rules with the same identity
 * the one with the higher percent wins, and the first one on a tie.
 */
internal fun collapseByIdentity(rules: List<NewRule>): List<NewRule> =
    winnersByIdentity(rules.map { it.identity to it.percent }).values.map { rules[it] }

/**
 * Which of [entries] [CashbackStore.saveImport] drops as duplicates, by index: each dropped entry is
 * mapped to the entry kept for the same category identity (the higher percent wins, the first one on
 * a tie, as in [collapseByIdentity]). Null entries and entries whose category cannot be stored are
 * ignored; an entry that is not a key of the result is saved.
 */
fun importDuplicates(entries: List<ConfirmedEntry?>): Map<Int, Int> {
    val keyed = entries.map { entry -> entry?.category?.identityOrNull()?.let { it to entry.percent } }
    val winners = winnersByIdentity(keyed)
    return buildMap {
        keyed.forEachIndexed { index, key ->
            val winner = key?.let { winners.getValue(it.first) }
            if (winner != null && winner != index) put(index, winner)
        }
    }
}

/**
 * The index of the winning item for each identity, in the order the identities first appear: the
 * higher percent wins, the first one on a tie. Null items are skipped.
 */
private fun winnersByIdentity(items: List<Pair<CategoryIdentity, Percent>?>): Map<CategoryIdentity, Int> {
    val winners = LinkedHashMap<CategoryIdentity, Int>()
    items.forEachIndexed { index, item ->
        if (item == null) return@forEachIndexed
        val (identity, percent) = item
        val current = winners[identity]
        if (current == null || percent > checkNotNull(items[current]).second) winners[identity] = index
    }
    return winners
}

/** Inserts [rule] for bank [bankId] and the month with code [month], and returns its id. */
internal fun OpenDatabase.insertRule(bankId: BankId, month: Long, rule: NewRule): RuleId {
    db.cashbackRuleQueries.insert(
        bankId = bankId.value,
        month = month,
        categoryIdentity = rule.identity.value,
        categoryId = rule.categoryId,
        displayName = rule.displayName,
        recognizedName = rule.recognizedName,
        percent = rule.percent.value,
        upTo = rule.upTo,
        baseRate = rule.baseRate,
        source = rule.source.dbValue,
    )
    return RuleId(db.cashbackRuleQueries.lastInsertedId().executeAsOne())
}
