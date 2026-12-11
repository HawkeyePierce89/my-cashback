package ws.karmanov.mycashback.core.category

import ws.karmanov.mycashback.core.parser.categoryKey
import ws.karmanov.mycashback.core.parser.editDistance
import ws.karmanov.mycashback.core.parser.foldLookAlikes

/** How a recognised name was mapped to a canonical category. */
enum class MatchKind {
    /** The comparison key equals the key of a dictionary alias. */
    EXACT,

    /** The name is within the OCR-error allowance of exactly one category's aliases. */
    TOLERANT,

    /** No category matched; the name stays as the user's own category. */
    UNKNOWN,
}

/**
 * The result of [CategoryNormalizer.normalize].
 *
 * [category] is null when [match] is [MatchKind.UNKNOWN]. [displayName] is the dictionary display
 * name for a known category and the (case-repaired) recognised name otherwise. [recognizedName] is
 * the input exactly as recognised, and [key] is its [categoryKey].
 */
data class NormalizedName(
    val category: Category?,
    val displayName: String,
    val recognizedName: String,
    val key: String,
    val match: MatchKind,
)

/**
 * Maps a recognised category name to a canonical [Category] of [CategoryDictionary].
 *
 * A name matches exactly when its [categoryKey] is an alias key. Otherwise it matches tolerantly
 * when it is within a few OCR errors of the aliases of exactly one category: words are compared
 * position by position, so a missing or reordered word never matches. Anything else is unknown,
 * and its displayed name gets the case-noise repair.
 */
object CategoryNormalizer {

    /**
     * Names (the shorter of the input and the alias, in letters) up to this length get no edit
     * allowance: one OCR error in a short word too often turns it into another real word.
     */
    internal const val TOLERANCE_SHORT_MAX_LETTERS = 5

    /** Names longer than [TOLERANCE_SHORT_MAX_LETTERS] and up to this length get [TOLERANCE_MEDIUM_ALLOWANCE]. */
    internal const val TOLERANCE_MEDIUM_MAX_LETTERS = 11

    /** Allowance for names of at most [TOLERANCE_SHORT_MAX_LETTERS] letters: exact match only. */
    internal const val TOLERANCE_SHORT_ALLOWANCE = 0

    /** Allowance for medium names: one OCR error, so that a single misread letter still matches. */
    internal const val TOLERANCE_MEDIUM_ALLOWANCE = 1

    /**
     * Allowance for names longer than [TOLERANCE_MEDIUM_MAX_LETTERS]: two OCR errors. Kept small so
     * that a different long category name is never pulled in.
     */
    internal const val TOLERANCE_LONG_ALLOWANCE = 2

    /**
     * Abbreviations kept in upper case by the display repair have between these many letters
     * ("ТВ", "ЖКХ", "МВИДЕО" is too long). A single capital letter is not an abbreviation.
     */
    private const val ABBREVIATION_MIN_LETTERS = 2

    /** See [ABBREVIATION_MIN_LETTERS]. */
    private const val ABBREVIATION_MAX_LETTERS = 4

    /** Maps [recognized] to a canonical category, or marks it unknown. Never throws. */
    fun normalize(recognized: String): NormalizedName {
        val key = categoryKey(recognized)
        CategoryDictionary.byAliasKey(key)?.let { return known(it, recognized, key, MatchKind.EXACT) }
        tolerantMatch(key)?.let { return known(it, recognized, key, MatchKind.TOLERANT) }
        return NormalizedName(null, repairDisplay(recognized), recognized, key, MatchKind.UNKNOWN)
    }

    private fun known(category: Category, recognized: String, key: String, match: MatchKind) =
        NormalizedName(category, category.displayName, recognized, key, match)

    /** The edit allowance for names whose shorter side has [letters] letters. */
    internal fun allowance(letters: Int): Int = when {
        letters <= TOLERANCE_SHORT_MAX_LETTERS -> TOLERANCE_SHORT_ALLOWANCE
        letters <= TOLERANCE_MEDIUM_MAX_LETTERS -> TOLERANCE_MEDIUM_ALLOWANCE
        else -> TOLERANCE_LONG_ALLOWANCE
    }

    /**
     * The single category closest to [key], or null.
     *
     * Every alias with the same word count is scored by the sum of per-position word edit
     * distances. A category's score is its best alias score; it is within allowance when one of its
     * aliases with that score is within that alias's own allowance. The match is accepted only when
     * exactly one category has the smallest score and that category is within allowance.
     */
    private fun tolerantMatch(key: String): Category? {
        if (key.isEmpty()) return null
        val words = key.split(' ')
        val inputLetters = key.count { it.isLetter() }
        val best = mutableMapOf<Category, Pair<Int, Boolean>>()
        for (category in CategoryDictionary.categories) {
            for (alias in category.aliases) {
                val aliasKey = categoryKey(alias)
                val aliasWords = aliasKey.split(' ')
                if (aliasWords.size != words.size) continue
                val score = words.indices.sumOf { editDistance(words[it], aliasWords[it]) }
                val within = score <= allowance(minOf(inputLetters, aliasKey.count { it.isLetter() }))
                val current = best[category]
                best[category] = when {
                    current == null || score < current.first -> score to within
                    score == current.first -> score to (current.second || within)
                    else -> current
                }
            }
        }
        val smallest = best.values.minOfOrNull { it.first } ?: return null
        val leaders = best.filterValues { it.first == smallest }
        val (category, scored) = leaders.entries.singleOrNull() ?: return null
        return category.takeIf { scored.second }
    }

    /**
     * The displayed form of an unknown name.
     *
     * First, Latin look-alikes inside Cyrillic words become Cyrillic, keeping their case ("Сyпер"
     * with a Latin `y` becomes "Супер"); this runs whether or not the name has case noise. Then,
     * without case noise the name is returned as is. With case noise (a word with an uppercase
     * letter after its first letter that is not all uppercase, as in "ТаКсИ"), every word is
     * lower-cased except all-uppercase words of 2–4 letters, then the first letter of the name is
     * capitalised. Only letters decide the casing.
     */
    internal fun repairDisplay(name: String): String {
        val folded = foldLookAlikes(name)
        val words = folded.split(' ')
        if (words.none(::hasCaseNoise)) return folded
        val repaired = words.joinToString(" ") { word -> if (isAbbreviation(word)) word else word.lowercase() }
        val first = repaired.indexOfFirst { it.isLetter() }
        if (first < 0) return repaired
        return repaired.substring(0, first) + repaired[first].uppercase() + repaired.substring(first + 1)
    }

    private fun hasCaseNoise(word: String): Boolean {
        val letters = word.filter { it.isLetter() }
        if (letters.length < 2) return false
        val upperAfterFirst = letters.drop(1).any { it.isUpperCase() }
        return upperAfterFirst && !letters.all { it.isUpperCase() }
    }

    private fun isAbbreviation(word: String): Boolean {
        val letters = word.filter { it.isLetter() }
        return letters.length in ABBREVIATION_MIN_LETTERS..ABBREVIATION_MAX_LETTERS && letters.all { it.isUpperCase() }
    }
}
