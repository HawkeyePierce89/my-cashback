package ws.karmanov.mycashback.core.parser

import ws.karmanov.mycashback.core.category.CategoryDictionary

/** An axis-aligned rectangle in pixels, top-left origin. The parser does all geometry in this space. */
internal data class Rect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top
}

/** The smallest rectangle holding both [a] and [b]. */
internal fun union(a: Rect, b: Rect): Rect = Rect(
    left = minOf(a.left, b.left),
    top = minOf(a.top, b.top),
    right = maxOf(a.right, b.right),
    bottom = maxOf(a.bottom, b.bottom),
)

/** A sanitised OCR line: normalised text, a valid pixel box, and clamped confidence and brightness. */
internal data class PageLine(
    val text: String,
    val rect: Rect,
    val confidence: Double,
    val brightness: Double?,
)

/**
 * Sanitises a page so that later steps never see odd values:
 * - an image with a zero or negative side yields no lines;
 * - lines with blank text, a non-finite box coordinate or a non-finite confidence are dropped;
 * - box coordinates are clamped to `[0, 1]`, and a box that is inverted or empty after clamping is dropped;
 * - confidence is clamped to `[0, 1]`; brightness is clamped to `[0, 1]`, and a non-finite brightness
 *   is treated as absent (`null`) rather than dropping the line;
 * - text is trimmed and every whitespace run collapses to one space;
 * - the box is converted to pixels (normalised value × image size).
 */
internal fun sanitize(page: OcrPage): List<PageLine> {
    if (page.imageWidth <= 0 || page.imageHeight <= 0) return emptyList()
    val width = page.imageWidth.toDouble()
    val height = page.imageHeight.toDouble()
    return page.lines.mapNotNull { line ->
        val text = normalizeWhitespace(line.text)
        val box = line.box
        when {
            text.isEmpty() -> null
            !(box.left.isFinite() && box.top.isFinite() && box.right.isFinite() && box.bottom.isFinite()) -> null
            !line.confidence.isFinite() -> null
            else -> {
                val left = box.left.coerceIn(0.0, 1.0)
                val top = box.top.coerceIn(0.0, 1.0)
                val right = box.right.coerceIn(0.0, 1.0)
                val bottom = box.bottom.coerceIn(0.0, 1.0)
                val rect = Rect(left * width, top * height, right * width, bottom * height)
                if (!(rect.left < rect.right && rect.top < rect.bottom)) {
                    null
                } else {
                    PageLine(
                        text = text,
                        rect = rect,
                        confidence = line.confidence.coerceIn(0.0, 1.0),
                        brightness = line.brightness?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0),
                    )
                }
            }
        }
    }
}

/** One classified piece of a line: a whole line, or a horizontal slice of a line with several percentages. */
internal data class Segment(
    val text: String,
    val rect: Rect,
    val confidence: Double,
    val brightness: Double?,
    val kind: SegmentKind,
)

internal sealed interface SegmentKind {
    /**
     * A percentage with its own name on the same line ("5% Такси", "ЖД 3%").
     *
     * @property nameRect the horizontal slice of the segment box holding the name part: the side of the
     *   percentage the name is on, or the whole span when the name is on both sides.
     * @property endsWithHyphen whether the name part ends with a [LINE_BREAK_HYPHENS] character right
     *   after a letter ("5% Развле-", "Развле- 5%"), so the name continues on the next line.
     */
    data class Entry(
        val name: String,
        val key: String,
        val percent: Percent,
        val upTo: Boolean,
        val nameRect: Rect,
        val endsWithHyphen: Boolean = false,
    ) : SegmentKind

    /**
     * A percentage with no name next to it (or only [GENERIC_WORDS], a monetary limit or a condition);
     * geometry pairs it with a [NameCandidate].
     */
    data class BarePercent(val percent: Percent, val upTo: Boolean) : SegmentKind

    /**
     * Text with no percentage that may be a category name; geometry pairs it with a [BarePercent].
     *
     * @property endsWithHyphen whether the text ends with a [LINE_BREAK_HYPHENS] character right after a
     *   letter ("Развле-"), so the name continues on the next line.
     */
    data class NameCandidate(val name: String, val key: String, val endsWithHyphen: Boolean = false) : SegmentKind

    /**
     * Text too short to be a name on its own that can still end a word hyphenated on the line above
     * ("Апте-" / "ки"): fewer than [MIN_CANDIDATE_LETTERS] letters, all of them Cyrillic, the first one
     * lower-case. It never pairs, never shapes the column layout and is dropped unless [NameContinuation]
     * joins it under a fragment that ends with a line-break hyphen.
     */
    data class WordTail(val name: String) : SegmentKind

    /**
     * Text that is never a category name: fewer than [MIN_CANDIDATE_LETTERS] letters (icon fragments,
     * stray digits, punctuation) unless it is a two-letter dictionary alias or a [WordTail], a badge or
     * logo word, a heading, button or caption from [NOISE_PHRASES], or a line that is only a monetary limit.
     */
    data object Noise : SegmentKind
}

/** A segment with a percentage needs at least this many letters besides it to be a self-contained entry. */
internal const val MIN_ENTRY_LETTERS: Int = 2

/** A standalone name candidate needs at least this many letters; shorter text is an icon fragment. */
internal const val MIN_CANDIDATE_LETTERS: Int = 3

/**
 * A standalone text with at least this many (and fewer than [MIN_CANDIDATE_LETTERS]) letters is still a
 * name candidate when its key is a dictionary alias ("ЖД", "ТВ"). Protects short real names from the
 * icon-fragment rule while other two-letter fragments ("ЖК", "Ок") stay noise.
 */
internal const val MIN_ALIAS_CANDIDATE_LETTERS: Int = 2

/**
 * Generic words: a percentage whose remaining text consists only of these comparison-key words
 * ("Кэшбэк 5%", "Бонусами на 5%") is a bare percentage, so it pairs with the real name by geometry
 * instead of becoming the entry "Кэшбэк". Matched exactly by key word, never fuzzily, so that a real
 * name that happens to resemble one of them is never lost.
 */
internal val GENERIC_WORDS: Set<String> = setOf(
    "кэшбэк", "кешбэк", "кэшбек", "кешбек", "кэшбэка", "кешбэка", "cashback", "возврат",
    "вернем", "бонусы", "бонусами", "баллы", "баллами", "рублями", "на",
)

/**
 * A monetary limit, matched on lower-cased text: a keyword (`до`, `макс.`, `максимум`, `не более`), an
 * integer with optional single-space groups of three digits, a currency marker (`₽`, `руб.`, `руб` not
 * followed by a letter, `р.`) and an optional `в месяц`, `в мес.` or `/мес` suffix ("до 1 000 ₽ в месяц").
 * Protects names from captions such as "Такси до 3000 ₽". The currency marker is required, so "до 3000"
 * and "Товары до дома" stay in a name; the keyword must start a word, which [removeMonetaryLimits] checks.
 */
internal val MONETARY_LIMIT: Regex = Regex(
    "(?:максимум|макс\\.|не\\s+более|до)\\s*(?:\\d{1,3}(?: \\d{3})+|\\d+)\\s*" +
        "(?:₽|руб\\.|руб(?![a-zа-яё])|р\\.)" +
        "(?:\\s*(?:в\\s+месяц|в\\s+мес\\.|/\\s*мес(?![a-zа-яё])))?",
)

/**
 * Condition phrases, as lower-case whole words: from the first one to the end of a name is a condition
 * ("Такси только по кредитной карте", "Все покупки кроме АЗС") and is removed from the name. A line that
 * starts with one is a caption and already noise through [NOISE_PHRASES].
 */
internal val CONDITION_PHRASES: List<String> = listOf("только по", "кроме")

/**
 * Badge words: a Latin-only word within this edit distance of one of these is noise. Latin letters
 * include accented ones, because OCR reads the badge as "premiÚm" too.
 */
internal val BADGE_WORDS: List<String> = listOf("premium")
internal const val BADGE_MAX_EDIT_DISTANCE: Int = 2

/** Logo words: a Latin-only word equal to one of these is noise. */
internal val LOGO_WORDS: Set<String> = setOf("tutu")

/**
 * Headings, buttons and captions, as comparison-key prefixes. A name candidate whose key equals one
 * of these or starts with one followed by a space is noise.
 */
internal val NOISE_PHRASES: List<String> = listOf(
    "ваши категории",
    "категории",
    "условия",
    "подробнее",
) + CONDITION_PHRASES

/**
 * Separators dropped next to a removed percentage and at the edges of a name: dash, en dash, em dash,
 * colon, bullet, middle dot and whitespace. Other punctuation stays in the display name.
 */
private fun Char.isNameSeparator(): Boolean = this in "-–—:•·" || isWhitespace()

/**
 * Line-break hyphens: hyphen-minus, hyphen and non-breaking hyphen. One of these right after a letter at the
 * end of a name part means the word was broken across lines ("Развле-" / "чения"), so the next line joins
 * the name without a space. A dash after a space ("Кафе -") is a separator, not a line break.
 */
internal const val LINE_BREAK_HYPHENS: String = "-\u2010\u2011"

/**
 * Whether [namePart] (a name slice before separator trimming) ends with a [LINE_BREAK_HYPHENS] character
 * right after a letter, ignoring trailing whitespace and any monetary limit or condition after it.
 */
internal fun endsWithLineBreakHyphen(namePart: String): Boolean {
    val text = removeCondition(removeMonetaryLimits(namePart)).trimEnd()
    return text.length >= 2 && text.last() in LINE_BREAK_HYPHENS && text[text.length - 2].isLetter()
}

/** Punctuation also dropped at the edges of a name from which a limit or condition was removed. */
private fun Char.isQualifierEdge(): Boolean = isNameSeparator() || this in ",;"

/** [text] with every character lower-cased one for one, so indices match the original. */
private fun lowerCharwise(text: String): String = buildString(text.length) { for (char in text) append(char.lowercaseChar()) }

/** Whether the character before [index] in [text] does not continue a word. */
private fun startsWord(text: String, index: Int): Boolean = index == 0 || !text[index - 1].isLetterOrDigit()

/** Removes every [MONETARY_LIMIT] fragment that starts a word from [text], collapsing whitespace. */
internal fun removeMonetaryLimits(text: String): String {
    val lower = lowerCharwise(text)
    val ranges = MONETARY_LIMIT.findAll(lower).map { it.range }.filter { startsWord(lower, it.first) }.toList()
    if (ranges.isEmpty()) return text
    val result = StringBuilder(text.length)
    var from = 0
    for (range in ranges) {
        result.append(text, from, range.first).append(' ')
        from = range.last + 1
    }
    result.append(text, from, text.length)
    return normalizeWhitespace(result.toString())
}

/** Cuts [text] at the first whole-word [CONDITION_PHRASES] occurrence, if any. */
internal fun removeCondition(text: String): String {
    val lower = lowerCharwise(normalizeWhitespace(text))
    val cut = CONDITION_PHRASES.mapNotNull { phrase ->
        var index = lower.indexOf(phrase)
        while (index >= 0) {
            val end = index + phrase.length
            if (startsWord(lower, index) && (end == lower.length || !lower[end].isLetterOrDigit())) break
            index = lower.indexOf(phrase, index + 1)
        }
        index.takeIf { it >= 0 }
    }.minOrNull() ?: return text
    return normalizeWhitespace(text).substring(0, cut)
}

/**
 * Removes monetary limits and a condition suffix from a name and trims its edges. Edge commas and
 * semicolons are dropped too, but only when something was removed.
 */
private fun stripQualifiers(name: String): String {
    val stripped = removeCondition(removeMonetaryLimits(name))
    return if (stripped == name) name.trim { it.isNameSeparator() } else stripped.trim { it.isQualifierEdge() }
}

/** Whether every word of [key] is one of the [GENERIC_WORDS]; `false` for an empty key. */
private fun isGenericOnly(key: String): Boolean {
    val words = key.split(' ').filter { it.isNotEmpty() }
    return words.isNotEmpty() && words.all { it in GENERIC_WORDS }
}

/**
 * Splits sanitised lines into segments and classifies them (parser step 2).
 *
 * Splitting: a line with zero or one percentage is one segment. A line with two or more is split
 * into one segment per percentage. When the text before the first percentage has at least two
 * letters, names precede their percentages and each segment ends at its percentage, so text after
 * the last percentage belongs to no segment. Otherwise names follow their percentages and each
 * segment runs from its percentage to the next one. A split segment's box is the horizontal slice of the line box
 * proportional to its character offsets, and it inherits the line's confidence and brightness.
 *
 * Classification:
 * - monetary limits ([MONETARY_LIMIT]) and a condition suffix ([CONDITION_PHRASES]) are removed from the
 *   name text first (after the percentage, for a segment with one);
 * - a percentage with at least [MIN_ENTRY_LETTERS] letters besides it, not all of them in
 *   [GENERIC_WORDS], is an [SegmentKind.Entry];
 * - any other percentage is a [SegmentKind.BarePercent];
 * - any other text is a [SegmentKind.NameCandidate] unless it is a [SegmentKind.WordTail] or [SegmentKind.Noise].
 */
internal object LineClassifier {

    /** Sanitises [page] and returns every non-noise segment in engine line order. */
    fun classify(page: OcrPage): List<Segment> =
        sanitize(page).flatMap(::segmentsOf).filter { it.kind !is SegmentKind.Noise }

    /** All segments of one sanitised line, noise included. */
    fun segmentsOf(line: PageLine): List<Segment> {
        val matches = PercentMatcher.findAll(line.text)
        if (matches.size <= 1) {
            return listOf(Segment(line.text, line.rect, line.confidence, line.brightness, classify(line.text, matches.singleOrNull(), line.rect)))
        }
        val namesPrecede = line.text.substring(0, matches.first().start).count { it.isLetter() } >= MIN_ENTRY_LETTERS
        return matches.mapIndexed { i, match ->
            val rawStart: Int
            val rawEnd: Int
            if (namesPrecede) {
                rawStart = if (i == 0) 0 else matches[i - 1].end
                rawEnd = match.end
            } else {
                rawStart = match.start
                rawEnd = if (i == matches.lastIndex) line.text.length else matches[i + 1].start
            }
            var start = rawStart
            var end = rawEnd
            while (start < end && line.text[start].isWhitespace()) start++
            while (end > start && line.text[end - 1].isWhitespace()) end--
            val text = line.text.substring(start, end)
            val local = match.copy(start = match.start - start, end = match.end - start)
            val rect = slice(line.rect, start, end, line.text.length)
            Segment(text, rect, line.confidence, line.brightness, classify(text, local, rect))
        }
    }

    /** Classifies one segment's [text] with box [rect], given the single percentage in it, if any. */
    fun classify(text: String, match: PercentMatch?, rect: Rect): SegmentKind {
        if (match != null) {
            val before = text.substring(0, match.start).trimEnd { it.isNameSeparator() }
            val after = text.substring(match.end).trimStart { it.isNameSeparator() }
            val name = stripQualifiers(stripPercentages(normalizeWhitespace("$before $after")).trim { it.isNameSeparator() })
            val key = categoryKey(name)
            return if (name.count { it.isLetter() } >= MIN_ENTRY_LETTERS && !isGenericOnly(key)) {
                val nameBefore = hasNameLetters(before)
                val nameAfter = hasNameLetters(after)
                // The name part: the side(s) of the percentage whose text survives qualifier removal.
                var start = if (nameBefore || !nameAfter) 0 else match.end
                var end = if (nameAfter || !nameBefore) text.length else match.start
                while (start < end && text[start].isNameSeparator()) start++
                while (end > start && text[end - 1].isNameSeparator()) end--
                val tail = if (nameAfter) text.substring(match.end) else text.substring(0, match.start)
                SegmentKind.Entry(name, key, match.percent, match.upTo, slice(rect, start, end, text.length), endsWithLineBreakHyphen(tail))
            } else {
                SegmentKind.BarePercent(match.percent, match.upTo)
            }
        }
        val name = stripQualifiers(text)
        val key = categoryKey(name)
        val letters = name.count { it.isLetter() }
        if (letters < MIN_CANDIDATE_LETTERS && !(letters >= MIN_ALIAS_CANDIDATE_LETTERS && CategoryDictionary.isAliasKey(key))) {
            return if (isWordTail(name)) SegmentKind.WordTail(name) else SegmentKind.Noise
        }
        if (isBadge(key) || isNoisePhrase(key)) return SegmentKind.Noise
        return SegmentKind.NameCandidate(name, key, endsWithLineBreakHyphen(text))
    }

    /** Whether [name], already known to be shorter than a candidate, is a [SegmentKind.WordTail]: Cyrillic letters only, the first one lower-case. */
    private fun isWordTail(name: String): Boolean =
        name.isNotEmpty() && name.all { it.isCyrillicLetter() } && name.first().isLowerCase()

    /** Whether [side], one side of a percentage, keeps any letter once qualifiers and percentages are removed. */
    private fun hasNameLetters(side: String): Boolean = stripQualifiers(stripPercentages(side)).any { it.isLetter() }

    private fun isNoisePhrase(key: String): Boolean = NOISE_PHRASES.any { key == it || key.startsWith("$it ") }

    /** Whether every word of [key] is a Latin-only badge or logo word. */
    private fun isBadge(key: String): Boolean {
        val words = key.split(' ').filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.all { word ->
            word.all { it.isLatinLetter() } &&
                (word in LOGO_WORDS || BADGE_WORDS.any { editDistance(word, it) <= BADGE_MAX_EDIT_DISTANCE })
        }
    }

    /**
     * Removes any percentage that joining the text around a removed one may have formed
     * ("5 5%%" → "5 %"), so that no name ever contains a percentage.
     */
    private fun stripPercentages(text: String): String {
        var current = text
        while (true) {
            val matches = PercentMatcher.findAll(current)
            if (matches.isEmpty()) return current
            val rebuilt = StringBuilder()
            var from = 0
            for (match in matches) {
                rebuilt.append(current, from, match.start).append(' ')
                from = match.end
            }
            rebuilt.append(current, from, current.length)
            current = normalizeWhitespace(rebuilt.toString())
        }
    }

    /** The horizontal slice of [rect] proportional to characters `[start, end)` of a text of [length] characters. */
    fun slice(rect: Rect, start: Int, end: Int, length: Int): Rect {
        // Coerce, because left + width * k / length may overshoot the box edge by a rounding error.
        val left = (rect.left + rect.width * start / length).coerceIn(rect.left, rect.right)
        val right = (rect.left + rect.width * end / length).coerceIn(rect.left, rect.right)
        // Keep a positive width even for a slice that rounds to nothing.
        return if (left < right) rect.copy(left = left, right = right) else rect
    }
}

/** A lowercase-range Latin letter: ASCII or from the Latin-1 Supplement and Latin Extended-A/B blocks. */
private fun Char.isLatinLetter(): Boolean = this in 'a'..'z' || (this in '\u00C0'..'\u024F' && isLetter())

/** A letter from the Cyrillic block. */
private fun Char.isCyrillicLetter(): Boolean = this in '\u0400'..'\u04FF' && isLetter()

/** Trims [text] and collapses every whitespace run to a single space. */
internal fun normalizeWhitespace(text: String): String {
    val result = StringBuilder(text.length)
    var pendingSpace = false
    for (char in text) {
        if (char.isWhitespace()) {
            pendingSpace = result.isNotEmpty()
        } else {
            if (pendingSpace) result.append(' ')
            pendingSpace = false
            result.append(char)
        }
    }
    return result.toString()
}

/** The Levenshtein distance between [a] and [b]. */
internal fun editDistance(a: String, b: String): Int {
    var previous = IntArray(b.length + 1) { it }
    var current = IntArray(b.length + 1)
    for (i in 1..a.length) {
        current[0] = i
        for (j in 1..b.length) {
            val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(previous[j] + 1, current[j - 1] + 1, substitution)
        }
        val swap = previous
        previous = current
        current = swap
    }
    return previous[b.length]
}
