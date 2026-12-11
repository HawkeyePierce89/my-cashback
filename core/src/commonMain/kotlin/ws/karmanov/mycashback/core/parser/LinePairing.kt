package ws.karmanov.mycashback.core.parser

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A name candidate paired with a bare percentage, as indices into the segment list. */
internal data class LinePair(val name: Int, val percent: Int)

/** Which way names and percentages stack when they are on different rows. */
internal enum class StackDirection { NAME_ABOVE, PERCENT_ABOVE }

/**
 * The result of geometric pairing.
 *
 * @property pairs every pair, same-row pairs first, then stacked pairs.
 * @property direction the stacking direction chosen for the page.
 */
internal data class Pairing(val pairs: List<LinePair>, val direction: StackDirection)

/**
 * Geometric pairing of standalone name candidates with bare percentages (parser step 5).
 *
 * The shape predicates [sameRow] and [stacks] are also used by [ColumnRegions] to decide which name
 * candidates are pairable before regions exist; they are defined only here.
 *
 * All lengths are in pixels. "Line height" is the page's median line height.
 */
internal object LinePairing {

    /** Two boxes are on the same row when they overlap vertically by at least this share of the smaller height. */
    const val MIN_ROW_OVERLAP: Double = 0.5

    /** Two boxes may stack when the vertical gap between them is at most this many line heights. */
    const val MAX_STACK_GAP_LINES: Double = 1.5

    /** Two boxes that do not overlap horizontally may still stack when their left edges differ by at most this many line heights. */
    const val MAX_LEFT_OFFSET_LINES: Double = 1.0

    /** Whether [a] and [b] overlap vertically by at least [MIN_ROW_OVERLAP] of the smaller height. */
    fun sameRow(a: Rect, b: Rect): Boolean {
        val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
        return overlap >= MIN_ROW_OVERLAP * min(a.height, b.height)
    }

    /**
     * Whether [upper] stacks directly above [lower]: its centre is higher, the two overlap
     * horizontally or their left edges are within [MAX_LEFT_OFFSET_LINES] line heights, and the
     * vertical gap is at most [MAX_STACK_GAP_LINES] line heights.
     */
    fun stacks(upper: Rect, lower: Rect, lineHeight: Double): Boolean {
        if (upper.top + upper.bottom >= lower.top + lower.bottom) return false
        val overlapsHorizontally = min(upper.right, lower.right) > max(upper.left, lower.left)
        val leftAligned = abs(upper.left - lower.left) <= MAX_LEFT_OFFSET_LINES * lineHeight
        return (overlapsHorizontally || leftAligned) && verticalGap(upper, lower) <= MAX_STACK_GAP_LINES * lineHeight
    }

    /** Whether a name at [name] and a percentage at [percent] satisfy any pairing shape, in either order. */
    fun canPair(name: Rect, percent: Rect, lineHeight: Double): Boolean =
        sameRow(name, percent) || stacks(name, percent, lineHeight) || stacks(percent, name, lineHeight)

    /** The horizontal distance between two boxes, 0 when they overlap horizontally. */
    fun horizontalGap(a: Rect, b: Rect): Double = max(0.0, max(a.left, b.left) - min(a.right, b.right))

    /** The vertical distance from [upper]'s bottom to [lower]'s top, 0 when they overlap vertically. */
    fun verticalGap(upper: Rect, lower: Rect): Double = max(0.0, lower.top - upper.bottom)

    /**
     * Indices of the name candidates in [segments] that satisfy some pairing shape with at least one
     * bare percentage anywhere on the page, regardless of regions.
     */
    fun pairableNames(segments: List<Segment>, lineHeight: Double): Set<Int> {
        val percents = segments.filter { it.kind is SegmentKind.BarePercent }
        return segments.indices.filterTo(mutableSetOf()) { i ->
            val segment = segments[i]
            segment.kind is SegmentKind.NameCandidate && percents.any { canPair(segment.rect, it.rect, lineHeight) }
        }
    }

    /**
     * Indices of the bare percentages in [segments] that satisfy some pairing shape with at least one
     * name candidate anywhere on the page, regardless of regions.
     */
    fun pairablePercents(segments: List<Segment>, lineHeight: Double): Set<Int> {
        val names = segments.filter { it.kind is SegmentKind.NameCandidate }
        return segments.indices.filterTo(mutableSetOf()) { i ->
            val segment = segments[i]
            segment.kind is SegmentKind.BarePercent && names.any { canPair(it.rect, segment.rect, lineHeight) }
        }
    }

    /**
     * Pairs name candidates with bare percentages inside one region only. A segment whose
     * [regionOf] value is negative belongs to no region and is never paired; each name and each
     * percentage is used at most once.
     *
     * 1. Same row: every same-region (name, percentage) on the same row, in either horizontal order,
     *    taken greedily by the smallest horizontal gap.
     * 2. Vertical stack, among the rest: a greedy matching by the smallest vertical gap is built for
     *    names above percentages and another for percentages above names. The page keeps the one
     *    with more pairs, then the smaller total gap, then names above.
     *
     * Ties in the greedy steps go to the earlier name, then the earlier percentage, in [segments] order.
     */
    fun pair(segments: List<Segment>, regionOf: List<Int>, lineHeight: Double): Pairing {
        val names = segments.indices.filter { segments[it].kind is SegmentKind.NameCandidate && regionOf[it] >= 0 }
        val percents = segments.indices.filter { segments[it].kind is SegmentKind.BarePercent && regionOf[it] >= 0 }
        val candidates = names.flatMap { n -> percents.filter { p -> regionOf[n] == regionOf[p] }.map { p -> LinePair(n, p) } }

        val rowPairs = greedy(
            candidates.filter { sameRow(segments[it.name].rect, segments[it.percent].rect) },
            usedNames = emptySet(),
            usedPercents = emptySet(),
        ) { horizontalGap(segments[it.name].rect, segments[it.percent].rect) }

        val usedNames = rowPairs.pairs.mapTo(mutableSetOf()) { it.name }
        val usedPercents = rowPairs.pairs.mapTo(mutableSetOf()) { it.percent }
        val nameAbove = greedy(
            candidates.filter { stacks(segments[it.name].rect, segments[it.percent].rect, lineHeight) },
            usedNames,
            usedPercents,
        ) { verticalGap(segments[it.name].rect, segments[it.percent].rect) }
        val percentAbove = greedy(
            candidates.filter { stacks(segments[it.percent].rect, segments[it.name].rect, lineHeight) },
            usedNames,
            usedPercents,
        ) { verticalGap(segments[it.percent].rect, segments[it.name].rect) }

        val percentAboveWins = percentAbove.pairs.size > nameAbove.pairs.size ||
            (percentAbove.pairs.size == nameAbove.pairs.size && percentAbove.totalGap < nameAbove.totalGap)
        return if (percentAboveWins) {
            Pairing(rowPairs.pairs + percentAbove.pairs, StackDirection.PERCENT_ABOVE)
        } else {
            Pairing(rowPairs.pairs + nameAbove.pairs, StackDirection.NAME_ABOVE)
        }
    }

    private class Matching(val pairs: List<LinePair>, val totalGap: Double)

    private fun greedy(
        candidates: List<LinePair>,
        usedNames: Set<Int>,
        usedPercents: Set<Int>,
        gap: (LinePair) -> Double,
    ): Matching {
        val names = usedNames.toMutableSet()
        val percents = usedPercents.toMutableSet()
        val pairs = mutableListOf<LinePair>()
        var total = 0.0
        val ordered = candidates.map { it to gap(it) }
            .sortedWith(compareBy({ it.second }, { it.first.name }, { it.first.percent }))
        for ((pair, pairGap) in ordered) {
            if (pair.name in names || pair.percent in percents) continue
            names += pair.name
            percents += pair.percent
            pairs += pair
            total += pairGap
        }
        return Matching(pairs, total)
    }
}
