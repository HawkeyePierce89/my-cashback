package ws.karmanov.mycashback.core.parser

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
    /** A percentage with its own name on the same line ("5% Такси", "ЖД 3%"). */
    data class Entry(val name: String, val key: String, val percent: Percent, val upTo: Boolean) : SegmentKind

    /** A percentage with no name next to it; geometry pairs it with a [NameCandidate]. */
    data class BarePercent(val percent: Percent, val upTo: Boolean) : SegmentKind

    /** Text with no percentage that may be a category name; geometry pairs it with a [BarePercent]. */
    data class NameCandidate(val name: String, val key: String) : SegmentKind

    /**
     * Text that is never a category name: fewer than [MIN_CANDIDATE_LETTERS] letters (icon fragments,
     * stray digits, punctuation), a badge or logo word, or a heading, button or caption from [NOISE_PHRASES].
     */
    data object Noise : SegmentKind
}

/** A segment with a percentage needs at least this many letters besides it to be a self-contained entry. */
internal const val MIN_ENTRY_LETTERS: Int = 2

/** A standalone name candidate needs at least this many letters; shorter text is an icon fragment. */
internal const val MIN_CANDIDATE_LETTERS: Int = 3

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
    "только по",
    "кроме",
)

/**
 * Separators dropped next to a removed percentage and at the edges of a name: dash, en dash, em dash,
 * colon, bullet, middle dot and whitespace. Other punctuation stays in the display name.
 */
private fun Char.isNameSeparator(): Boolean = this in "-–—:•·" || isWhitespace()

/**
 * Splits sanitised lines into segments and classifies them (parser steps 4 and 5).
 *
 * Splitting: a line with zero or one percentage is one segment. A line with two or more is split
 * into one segment per percentage. When the text before the first percentage has at least two
 * letters, names precede their percentages and each segment ends at its percentage (the last one
 * runs to the end of the line). Otherwise names follow their percentages and each segment runs from
 * its percentage to the next one. A split segment's box is the horizontal slice of the line box
 * proportional to its character offsets, and it inherits the line's confidence and brightness.
 *
 * Classification:
 * - a percentage with at least [MIN_ENTRY_LETTERS] letters besides it is an [SegmentKind.Entry];
 * - a percentage without a name is a [SegmentKind.BarePercent];
 * - any other text is a [SegmentKind.NameCandidate] unless it is [SegmentKind.Noise].
 */
internal object LineClassifier {

    /** Sanitises [page] and returns every non-noise segment in engine line order. */
    fun classify(page: OcrPage): List<Segment> =
        sanitize(page).flatMap(::segmentsOf).filter { it.kind !is SegmentKind.Noise }

    /** All segments of one sanitised line, noise included. */
    fun segmentsOf(line: PageLine): List<Segment> {
        val matches = PercentMatcher.findAll(line.text)
        if (matches.size <= 1) {
            return listOf(Segment(line.text, line.rect, line.confidence, line.brightness, classify(line.text, matches.singleOrNull())))
        }
        val namesPrecede = line.text.substring(0, matches.first().start).count { it.isLetter() } >= MIN_ENTRY_LETTERS
        return matches.mapIndexed { i, match ->
            val rawStart: Int
            val rawEnd: Int
            if (namesPrecede) {
                rawStart = if (i == 0) 0 else matches[i - 1].end
                rawEnd = if (i == matches.lastIndex) line.text.length else match.end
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
            Segment(text, slice(line.rect, start, end, line.text.length), line.confidence, line.brightness, classify(text, local))
        }
    }

    /** Classifies one segment's [text], given the single percentage in it, if any. */
    fun classify(text: String, match: PercentMatch?): SegmentKind {
        if (match != null) {
            val before = text.substring(0, match.start).trimEnd { it.isNameSeparator() }
            val after = text.substring(match.end).trimStart { it.isNameSeparator() }
            val name = stripPercentages(normalizeWhitespace("$before $after")).trim { it.isNameSeparator() }
            return if (name.count { it.isLetter() } >= MIN_ENTRY_LETTERS) {
                SegmentKind.Entry(name, categoryKey(name), match.percent, match.upTo)
            } else {
                SegmentKind.BarePercent(match.percent, match.upTo)
            }
        }
        if (text.count { it.isLetter() } < MIN_CANDIDATE_LETTERS) return SegmentKind.Noise
        val key = categoryKey(text)
        if (isBadge(key)) return SegmentKind.Noise
        if (NOISE_PHRASES.any { key == it || key.startsWith("$it ") }) return SegmentKind.Noise
        return SegmentKind.NameCandidate(text.trim { it.isNameSeparator() }, key)
    }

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

    private fun slice(rect: Rect, start: Int, end: Int, length: Int): Rect {
        // Coerce, because left + width * k / length may overshoot the box edge by a rounding error.
        val left = (rect.left + rect.width * start / length).coerceIn(rect.left, rect.right)
        val right = (rect.left + rect.width * end / length).coerceIn(rect.left, rect.right)
        // Keep a positive width even for a slice that rounds to nothing.
        return if (left < right) rect.copy(left = left, right = right) else rect
    }
}

/** A lowercase-range Latin letter: ASCII or from the Latin-1 Supplement and Latin Extended-A/B blocks. */
private fun Char.isLatinLetter(): Boolean = this in 'a'..'z' || (this in '\u00C0'..'\u024F' && isLetter())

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
