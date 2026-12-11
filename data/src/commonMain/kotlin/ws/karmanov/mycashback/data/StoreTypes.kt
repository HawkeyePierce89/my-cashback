package ws.karmanov.mycashback.data

import kotlin.jvm.JvmInline
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent

/** The database id of a [Bank]. Ids are never reused, even after the bank is deleted. */
@JvmInline
value class BankId(val value: Long)

/** The database id of a cashback rule. */
@JvmInline
value class RuleId(val value: Long)

/**
 * A bank the user keeps cashback rules for.
 *
 * @property name the display form of the name: trimmed, with every whitespace run collapsed to one
 *   space. Later imports under the same name keep the first spelling.
 */
data class Bank(
    val id: BankId,
    val name: String,
)

/** Where a cashback rule came from. */
enum class RuleSource(internal val dbValue: String) {
    /** Saved from a screenshot import. */
    IMPORT("import"),

    /** Added or edited by hand. */
    MANUAL("manual"),
    ;

    internal companion object {
        fun fromDb(value: String): RuleSource =
            entries.firstOrNull { it.dbValue == value } ?: error("Unknown rule source: $value")
    }
}

/**
 * A cashback rule as the store holds it.
 *
 * @property categoryId the dictionary id, or null for a category the user named and the dictionary
 *   does not know.
 * @property displayName the dictionary display name of a known category; for an unknown category (or
 *   a known id no longer in the dictionary) the stored display name.
 * @property recognizedName the name OCR read from the screenshot, kept as provenance. Null for a
 *   rule entered by hand and for an import row the user added; an edit that keeps the category
 *   identity keeps it.
 * @property baseRate whether this is the base rate "Всё остальное".
 */
data class StoredRule(
    val id: RuleId,
    val bank: Bank,
    val month: YearMonth,
    val categoryId: String?,
    val displayName: String,
    val recognizedName: String?,
    val percent: Percent,
    val upTo: Boolean,
    val baseRate: Boolean,
    val source: RuleSource,
)

/** The category a manual rule or a confirmed import row applies to. */
sealed class CategoryChoice {
    /** A category from [ws.karmanov.mycashback.core.category.CategoryDictionary], by id. */
    data class Known(val categoryId: String) : CategoryChoice()

    /** A name the user typed; it goes through the category normalizer. */
    data class FreeText(val text: String) : CategoryChoice()
}

/**
 * One import row the user confirmed, as [CashbackStore.saveImport] stores it.
 *
 * @property category what the rule applies to; the rule's identity and display name come from it
 *   (a [CategoryChoice.FreeText] goes through [CategoryCatalog.resolve]), so a category the user
 *   edited is stored as edited.
 * @property recognizedName the name OCR read from the screenshot, kept as provenance only; null for a
 *   row the user added by hand.
 */
data class ConfirmedEntry(
    val category: CategoryChoice,
    val recognizedName: String?,
    val percent: Percent,
    val upTo: Boolean,
)

/** The outcome of a store operation. Expected failures are returned as [Err]; only unexpected driver failures throw. */
sealed class StoreResult<out T> {
    data class Ok<out T>(val value: T) : StoreResult<T>()

    data class Err(val error: StoreError) : StoreResult<Nothing>()
}

/** An expected failure of a store operation. */
sealed class StoreError {
    /** Only the current month and the next one can be written. */
    data class MonthNotWritable(val target: YearMonth, val current: YearMonth) : StoreError()

    /** The bank name is empty after trimming. */
    data object EmptyBankName : StoreError()

    /** Another bank already has this name (compared by match key). */
    data class BankNameTaken(val other: Bank) : StoreError()

    data class BankNotFound(val id: BankId) : StoreError()

    data class RuleNotFound(val id: RuleId) : StoreError()

    /** The category id is not in the dictionary. */
    data class UnknownCategory(val id: String) : StoreError()

    /** A free-text category name is empty after normalization. */
    data object EmptyCategoryName : StoreError()

    /** The import entry at [index] cannot be stored; nothing from the import was saved. */
    data class InvalidEntry(val index: Int) : StoreError()
}
