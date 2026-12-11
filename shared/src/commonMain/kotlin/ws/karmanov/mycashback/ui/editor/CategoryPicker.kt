package ws.karmanov.mycashback.ui.editor

import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.data.CategoryCatalog
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.CategoryResolution

/**
 * The category input of the rule editor and of an import row: a text field with the matching
 * dictionary categories under it.
 *
 * The suggestions are [CategoryCatalog.search] of the text, the base rate first. A category picked
 * from them is taken as is; typed text is resolved through [CategoryCatalog.resolve], the same path
 * a save takes, so what the picker shows is what the store stores:
 * - a known result, exact or tolerant, is shown as that dictionary category;
 * - "new category" is offered only for [CategoryResolution.New];
 * - [CategoryResolution.Empty] offers nothing and cannot be saved.
 *
 * Instances are immutable; every change returns a new picker. Two pickers are equal when their text
 * and picked category are.
 */
class CategoryPicker private constructor(
    /** The text in the field. */
    val text: String,
    /** The dictionary category picked from the suggestions, or null for typed text. */
    val picked: Category?,
) {
    /** The dictionary categories matching [text], the base rate first, then in Russian order. */
    val suggestions: List<Category> = CategoryCatalog.search(text)

    /** What the field stands for. */
    val resolution: CategoryResolution =
        if (picked != null) CategoryResolution.Known(picked, MatchKind.EXACT) else CategoryCatalog.resolve(text)

    /** The dictionary category the field stands for, exact or tolerant; null for a new or empty one. */
    val category: Category? get() = (resolution as? CategoryResolution.Known)?.category

    /** How a known category was matched; null for a new or empty one. */
    val match: MatchKind? get() = (resolution as? CategoryResolution.Known)?.match

    /** Whether the text names no dictionary category, so "new category" is offered. */
    val offersNew: Boolean get() = resolution is CategoryResolution.New

    /** The display name the rule gets: the dictionary name, the new category's name, or null when empty. */
    val displayName: String?
        get() = when (val r = resolution) {
            is CategoryResolution.Known -> r.category.displayName
            is CategoryResolution.New -> r.displayName
            CategoryResolution.Empty -> null
        }

    /** What a save passes to the store, or null when nothing can be saved. */
    val choice: CategoryChoice?
        get() = when (val r = resolution) {
            is CategoryResolution.Known -> CategoryChoice.Known(r.category.id)
            is CategoryResolution.New -> CategoryChoice.FreeText(text)
            CategoryResolution.Empty -> null
        }

    /** The picker after the user typed [text]; a picked category is dropped. */
    fun onTextChange(text: String): CategoryPicker = CategoryPicker(text, picked = null)

    /** The picker after the user picked [category] from the suggestions. */
    fun pick(category: Category): CategoryPicker = CategoryPicker(category.displayName, category)

    override fun equals(other: Any?): Boolean =
        other is CategoryPicker && other.text == text && other.picked == picked

    override fun hashCode(): Int = 31 * text.hashCode() + (picked?.hashCode() ?: 0)

    override fun toString(): String = "CategoryPicker(text=$text, picked=${picked?.id})"

    companion object {
        /** An empty picker. */
        fun empty(): CategoryPicker = CategoryPicker("", null)

        /** A picker with [text] typed in. */
        fun typed(text: String): CategoryPicker = CategoryPicker(text, null)

        /**
         * A picker preloaded with a stored category: the dictionary category [categoryId] when the
         * dictionary still has it, otherwise [displayName] as typed text.
         */
        fun of(categoryId: String?, displayName: String): CategoryPicker {
            val category = categoryId?.let(CategoryDictionary::byId)
            return if (category != null) CategoryPicker(category.displayName, category) else CategoryPicker(displayName, null)
        }
    }
}
