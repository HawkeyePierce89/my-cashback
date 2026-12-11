package ws.karmanov.mycashback.core.parser

import ws.karmanov.mycashback.core.category.CategoryNormalizer
import ws.karmanov.mycashback.core.category.MatchKind
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The segments of a page after [NameContinuation.merge].
 *
 * @property segments the merged segments: each chain replaced by one segment at the position of its top fragment.
 * @property regionOf for each merged segment, its column region (a chain inherits the region its fragments share).
 */
internal data class Continuation(val segments: List<Segment>, val regionOf: List<Int>)

/**
 * Joins names wrapped onto two or three lines (parser step 4).
 *
 * A fragment is a [SegmentKind.NameCandidate], a [SegmentKind.Entry] or a [SegmentKind.WordTail]; bare
 * percentages and noise never take part. A word tail is only ever the lower fragment of a link whose upper
 * fragment ends with a line-break hyphen ("Апте-" / "ки"), and is dropped when it links to nothing.
 * An upper and a lower fragment link when all of these hold:
 * - the lower one is below the upper one, with a vertical gap in `[0, MAX_CONTINUATION_GAP_SHARE × larger height]`;
 * - the larger height is at most [MAX_CONTINUATION_HEIGHT_RATIO] times the smaller one;
 * - their left edges or horizontal centres differ by at most [MAX_CONTINUATION_ALIGN_SHARE] × the larger
 *   height; an Entry is measured by its box and also by its [SegmentKind.Entry.nameRect];
 * - their brightness differs by at most [MAX_CONTINUATION_BRIGHTNESS_DIFF] when both have one;
 * - both are in the same column region, which is not negative;
 * - the first word of the lower one would not have fitted on the upper line (the lower one is not wider
 *   than the upper one plus that word), which tells a subtitle under a row from a wrapped name; the lower
 *   one is measured by its extracted name alone, the upper one by all of its text, or by its
 *   [SegmentKind.Entry.nameRect] when the lower one aligns only with that slice.
 *
 * Links are taken greedily by the smallest gap, then the smallest alignment offset, then segment order,
 * as long as each fragment has at most one fragment above and one below, a chain has at most
 * [MAX_CONTINUATION_LINES] lines and no two of its fragments own different percentages. A fragment owns
 * a percentage when it is an Entry, or a name candidate on the same row as a bare percentage of its
 * region; two such fragments are separate list rows set tightly, not one wrapped name.
 *
 * A chain becomes one segment: the extracted names top to bottom joined with one space, or with none
 * after a fragment that ends with a line-break hyphen (keeping the hyphen when only the hyphenated
 * spelling is a known category, "Онлайн-" / "кинотеатры"); the percentage and the upTo flag of its
 * percentage-bearing fragment, if any; the union of the boxes; the minimum confidence and the mean of the
 * brightness values present.
 */
internal object NameContinuation {

    /** The taller fragment may be at most this many times the shorter one; protects against joining a heading with a name. */
    const val MAX_CONTINUATION_HEIGHT_RATIO: Double = 1.25

    /** The vertical gap may be at most this share of the larger height; protects against joining separate list rows. */
    const val MAX_CONTINUATION_GAP_SHARE: Double = 0.5

    /** Left edges or centres may differ by at most this share of the larger height; protects against joining neighbouring tiles. */
    const val MAX_CONTINUATION_ALIGN_SHARE: Double = 0.5

    /** Brightness may differ by at most this much; protects against joining a dimmed caption with a name. */
    const val MAX_CONTINUATION_BRIGHTNESS_DIFF: Double = 0.10

    /** A chain holds at most this many lines; protects against swallowing a whole column of names. */
    const val MAX_CONTINUATION_LINES: Int = 3

    /** Slack in every comparison, so that a value exactly on a boundary is not lost to floating-point rounding. */
    private const val EPSILON: Double = 1e-6

    private class Link(val upper: Int, val lower: Int, val gap: Double, val offset: Double)

    /** Merges wrapped names in [segments], whose column regions are [regionOf]. */
    fun merge(segments: List<Segment>, regionOf: List<Int>): Continuation {
        val fragments = segments.indices.filter { isFragment(segments[it].kind) && regionOf[it] >= 0 }
        val links = fragments.flatMap { upper ->
            fragments.mapNotNull { lower ->
                if (upper == lower || regionOf[upper] != regionOf[lower]) null else link(segments, upper, lower)
            }
        }.sortedWith(compareBy({ it.gap }, { it.offset }, { it.upper }, { it.lower }))

        val owned = ownPercents(segments, regionOf)
        val next = IntArray(segments.size) { -1 }
        val previous = IntArray(segments.size) { -1 }
        for (link in links) {
            if (next[link.upper] >= 0 || previous[link.lower] >= 0) continue
            val chain = chainFrom(head(link.upper, previous), next) + chainFrom(link.lower, next)
            if (chain.size > MAX_CONTINUATION_LINES) continue
            if (holdsTwoPercents(chain, owned)) continue
            next[link.upper] = link.lower
            previous[link.lower] = link.upper
        }

        val merged = mutableListOf<Segment>()
        val mergedRegions = mutableListOf<Int>()
        for (i in segments.indices) {
            when {
                previous[i] >= 0 -> continue
                segments[i].kind is SegmentKind.WordTail -> continue
                next[i] < 0 -> merged += segments[i]
                else -> merged += join(chainFrom(i, next).map { segments[it] })
            }
            mergedRegions += regionOf[i]
        }
        return Continuation(merged, mergedRegions)
    }

    /**
     * For each fragment, the percentages that belong to its own row: an [SegmentKind.Entry] owns its own
     * percentage (keyed by its own index); a [SegmentKind.NameCandidate] owns every bare percentage of its
     * region on the same row ([LinePairing.sameRow]). Other segments own nothing.
     */
    private fun ownPercents(segments: List<Segment>, regionOf: List<Int>): List<Set<Int>> {
        val percents = segments.indices.filter { segments[it].kind is SegmentKind.BarePercent && regionOf[it] >= 0 }
        return segments.indices.map { i ->
            when (segments[i].kind) {
                is SegmentKind.Entry -> setOf(i)
                is SegmentKind.NameCandidate -> percents.filterTo(mutableSetOf()) { p ->
                    regionOf[p] == regionOf[i] && LinePairing.sameRow(segments[i].rect, segments[p].rect)
                }
                else -> emptySet()
            }
        }
    }

    /**
     * Whether two fragments of [chain] own different percentages: each line is then a separate row with its
     * own percentage ("Такси 5%" / "Аптеки 3%" set tightly), not one wrapped name, which carries at most one.
     */
    private fun holdsTwoPercents(chain: List<Int>, owned: List<Set<Int>>): Boolean {
        for ((i, f) in chain.withIndex()) {
            for (g in chain.drop(i + 1)) {
                if (owned[f].any { a -> owned[g].any { b -> a != b } }) return true
            }
        }
        return false
    }

    /** Whether [upper] and [lower] satisfy every pairwise continuation condition, as a [Link], or `null`. */
    private fun link(segments: List<Segment>, upper: Int, lower: Int): Link? {
        val a = segments[upper]
        val b = segments[lower]
        if (a.kind is SegmentKind.WordTail) return null
        if (b.kind is SegmentKind.WordTail && !endsWithHyphen(a.kind)) return null
        val larger = max(a.rect.height, b.rect.height)
        if (larger > MAX_CONTINUATION_HEIGHT_RATIO * min(a.rect.height, b.rect.height) + EPSILON) return null
        val gap = b.rect.top - a.rect.bottom
        if (gap < -EPSILON || gap > MAX_CONTINUATION_GAP_SHARE * larger + EPSILON) return null
        val limit = MAX_CONTINUATION_ALIGN_SHARE * larger + EPSILON
        val offset = alignmentOffset(measuringRects(a), measuringRects(b))
        if (offset > limit) return null
        if (firstWordWouldFit(a, b, limit)) return null
        val brightnessA = a.brightness
        val brightnessB = b.brightness
        if (brightnessA != null && brightnessB != null && abs(brightnessA - brightnessB) > MAX_CONTINUATION_BRIGHTNESS_DIFF + EPSILON) {
            return null
        }
        return Link(upper, lower, max(0.0, gap), offset)
    }

    /**
     * Whether the first word of [lower] would have fitted on the line of [upper]: the lower line is wider than
     * the upper line plus that word, so the text box was wide enough and the lower line is not a wrap but a
     * separate line, such as a subtitle under a list row ("Все покупки" / "По кредитной карте").
     *
     * Each line is measured by what it shares with the other one's text box. The lower line is measured by its
     * extracted name alone, at its line's average character width: a percentage or a qualifier that
     * classification removed ("5% и ТВ", "интернет до 3000 ₽") was set beside the name, so it neither widens
     * the line nor is its first word. The upper line is measured by everything on it, because a wrap happens
     * after all of it, percentage included ("до 5% Связь, интернет" / "и телевидение"); only when the lower line
     * aligns with an upper Entry's [SegmentKind.Entry.nameRect] and not with its whole box does the percentage
     * stand outside the shared text box, and the upper line is measured by that slice.
     */
    private fun firstWordWouldFit(upper: Segment, lower: Segment, limit: Double): Boolean {
        val name = fragmentName(lower.kind)
        val firstWord = name.indexOfFirst { it.isWhitespace() }
        if (firstWord < 0) return false
        val lowerWidth = lower.rect.width * name.length / lower.text.length
        val firstWordWidth = lowerWidth * firstWord / name.length
        val upperKind = upper.kind
        val upperWidth = if (upperKind is SegmentKind.Entry && alignmentOffset(listOf(upper.rect), measuringRects(lower)) > limit) {
            upperKind.nameRect.width
        } else {
            upper.rect.width
        }
        return upperWidth + firstWordWidth < lowerWidth - EPSILON
    }

    /** The smallest left-edge or centre difference between any box of [a] and any box of [b]. */
    private fun alignmentOffset(a: List<Rect>, b: List<Rect>): Double {
        var best = Double.POSITIVE_INFINITY
        for (x in a) {
            for (y in b) {
                best = minOf(best, abs(x.left - y.left), abs((x.left + x.right) - (y.left + y.right)) / 2)
            }
        }
        return best
    }

    private fun measuringRects(segment: Segment): List<Rect> {
        val kind = segment.kind
        return if (kind is SegmentKind.Entry) listOf(segment.rect, kind.nameRect) else listOf(segment.rect)
    }

    /** The extracted name of a fragment's [kind]. */
    private fun fragmentName(kind: SegmentKind): String = when (kind) {
        is SegmentKind.Entry -> kind.name
        is SegmentKind.NameCandidate -> kind.name
        is SegmentKind.WordTail -> kind.name
        else -> error("not a fragment: $kind")
    }

    private fun isFragment(kind: SegmentKind) =
        kind is SegmentKind.NameCandidate || kind is SegmentKind.Entry || kind is SegmentKind.WordTail

    private fun head(index: Int, previous: IntArray): Int {
        var current = index
        while (previous[current] >= 0) current = previous[current]
        return current
    }

    private fun chainFrom(head: Int, next: IntArray): List<Int> {
        val chain = mutableListOf(head)
        while (next[chain.last()] >= 0) chain += next[chain.last()]
        return chain
    }

    /** One segment for a chain of fragments, top to bottom. */
    private fun join(chain: List<Segment>): Segment {
        val names = mutableListOf<String>()
        val hyphenAfter = mutableListOf<Boolean>()
        var text = ""
        var nameRect: Rect? = null
        var percentKind: SegmentKind.Entry? = null
        for (segment in chain) {
            val kind = segment.kind
            val fragmentNameRect: Rect
            names += fragmentName(kind)
            if (kind is SegmentKind.Entry) {
                percentKind = kind
                fragmentNameRect = kind.nameRect
            } else {
                fragmentNameRect = segment.rect
            }
            hyphenAfter += endsWithHyphen(kind)
            text = if (text.isEmpty()) segment.text else "$text ${segment.text}"
            nameRect = nameRect?.let { union(it, fragmentNameRect) } ?: fragmentNameRect
        }
        val hyphenAbove = hyphenAfter.last()
        val joinedName = joinNames(names, hyphenAfter)
        val key = categoryKey(joinedName)
        val kind: SegmentKind = percentKind?.let {
            SegmentKind.Entry(joinedName, key, it.percent, it.upTo, nameRect!!, hyphenAbove)
        } ?: SegmentKind.NameCandidate(joinedName, key, hyphenAbove)
        val brightness = chain.mapNotNull { it.brightness }
        return Segment(
            text = text,
            rect = chain.map { it.rect }.reduce(::union),
            confidence = chain.minOf { it.confidence },
            brightness = if (brightness.isEmpty()) null else brightness.average(),
            kind = kind,
        )
    }

    /**
     * The fragment [names] joined top to bottom: with one space, or at a line-break hyphen with no space and
     * no hyphen ("Развле-" / "чения" gives "Развлечения"). A hyphen can also be a compound name's own one
     * ("Онлайн-" / "кинотеатры"), so the hyphen is kept instead when only that spelling is a known category.
     */
    private fun joinNames(names: List<String>, hyphenAfter: List<Boolean>): String {
        val broken = joinNames(names, hyphenAfter, keepHyphen = false)
        if (hyphenAfter.dropLast(1).none { it } || isKnownCategory(broken)) return broken
        val compound = joinNames(names, hyphenAfter, keepHyphen = true)
        return if (isKnownCategory(compound)) compound else broken
    }

    private fun joinNames(names: List<String>, hyphenAfter: List<Boolean>, keepHyphen: Boolean): String {
        val name = StringBuilder()
        for ((i, fragment) in names.withIndex()) {
            if (i > 0) {
                if (hyphenAfter[i - 1]) {
                    // The hyphen-minus is already trimmed from the extracted name as a separator; the others are not.
                    while (name.isNotEmpty() && name.last() in LINE_BREAK_HYPHENS) name.setLength(name.length - 1)
                    if (keepHyphen) name.append('-')
                } else {
                    name.append(' ')
                }
            }
            name.append(fragment)
        }
        return name.toString()
    }

    private fun isKnownCategory(name: String) = CategoryNormalizer.normalize(name).match != MatchKind.UNKNOWN

    private fun endsWithHyphen(kind: SegmentKind) = when (kind) {
        is SegmentKind.Entry -> kind.endsWithHyphen
        is SegmentKind.NameCandidate -> kind.endsWithHyphen
        else -> false
    }
}
