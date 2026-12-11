package ws.karmanov.mycashback.data

import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.CategoryNormalizer
import ws.karmanov.mycashback.core.importing.ImportedEntry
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

/**
 * The rule this import entry is stored as, or null when it cannot be stored: its display name is
 * blank, it is unknown with a blank key, or its category id is not in the dictionary. The base-rate
 * flag comes from the category id, not from [ImportedEntry.baseRate].
 */
internal fun ImportedEntry.toNewRule(): NewRule? {
    if (displayName.isBlank()) return null
    val id = categoryId
    val identity = when {
        id == null -> if (key.isBlank()) return null else CategoryIdentity.unknown(key)
        CategoryDictionary.byId(id) == null -> return null
        else -> CategoryIdentity.known(id)
    }
    return NewRule(
        identity = identity,
        categoryId = id,
        displayName = displayName,
        recognizedName = recognizedName,
        percent = percent,
        upTo = upTo,
        baseRate = id == CategoryDictionary.BASE_RATE_ID,
        source = RuleSource.IMPORT,
    )
}

/**
 * The manual rule for this choice. A [CategoryChoice.Known] id must be in the dictionary
 * ([StoreError.UnknownCategory] otherwise). [CategoryChoice.FreeText] is collapsed and normalized;
 * it rejects with [StoreError.EmptyCategoryName] when nothing comparable is left. Must run inside a
 * [rejectingTransaction].
 */
internal fun CategoryChoice.toNewRule(percent: Percent, upTo: Boolean): NewRule = when (this) {
    is CategoryChoice.Known -> {
        val category = CategoryDictionary.byId(categoryId) ?: reject(StoreError.UnknownCategory(categoryId))
        knownManualRule(category, percent, upTo)
    }
    is CategoryChoice.FreeText -> {
        val normalized = CategoryNormalizer.normalize(collapseWhitespace(text))
        val category = normalized.category
        when {
            category != null -> knownManualRule(category, percent, upTo)
            normalized.key.isBlank() || normalized.displayName.isBlank() -> reject(StoreError.EmptyCategoryName)
            else -> NewRule(
                identity = CategoryIdentity.unknown(normalized.key),
                categoryId = null,
                displayName = normalized.displayName,
                recognizedName = null,
                percent = percent,
                upTo = upTo,
                baseRate = false,
                source = RuleSource.MANUAL,
            )
        }
    }
}

private fun knownManualRule(category: Category, percent: Percent, upTo: Boolean) = NewRule(
    identity = CategoryIdentity.known(category.id),
    categoryId = category.id,
    displayName = category.displayName,
    recognizedName = null,
    percent = percent,
    upTo = upTo,
    baseRate = category.id == CategoryDictionary.BASE_RATE_ID,
    source = RuleSource.MANUAL,
)

/**
 * One rule per identity, in the order the identities first appear. Of rules with the same identity
 * the one with the higher percent wins, and the first one on a tie.
 */
internal fun collapseByIdentity(rules: List<NewRule>): List<NewRule> {
    val winners = LinkedHashMap<CategoryIdentity, NewRule>()
    for (rule in rules) {
        val current = winners[rule.identity]
        if (current == null || rule.percent > current.percent) winners[rule.identity] = rule
    }
    return winners.values.toList()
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
