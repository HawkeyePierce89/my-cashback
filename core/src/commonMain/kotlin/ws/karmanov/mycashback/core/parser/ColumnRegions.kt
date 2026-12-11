package ws.karmanov.mycashback.core.parser

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A vertical strip of empty space between columns, in pixels.
 *
 * @property crossing indices of the segments that cross the strip; only name candidates with no
 *   pairable percentage ever do.
 */
internal data class Gutter(val left: Double, val right: Double, val crossing: List<Int>)

/** A column region: the x-range between two boundary gutters, open to infinity at the page edges. */
internal data class Region(val left: Double, val right: Double) {
    fun contains(rect: Rect): Boolean = rect.left >= left && rect.right <= right
}

/**
 * The column structure of a page.
 *
 * @property gutters every gutter, left to right; some separate regions, others separate bands inside one region.
 * @property regions the regions, left to right.
 * @property regionOf for each segment, its index in [regions], or `-1` when it crosses a region boundary.
 * @property pairable indices of the name candidates that satisfy a pairing shape with some bare percentage.
 */
internal data class ColumnLayout(
    val gutters: List<Gutter>,
    val regions: List<Region>,
    val regionOf: List<Int>,
    val pairable: Set<Int>,
)

/**
 * Derives column regions before any pairing (parser step 3), so that no pairing shape can cross a
 * tile boundary.
 *
 * 1. Pairable names: a name candidate is pairable when some bare percentage satisfies a
 *    [LinePairing] shape with it anywhere on the page.
 * 2. Gutters: a gutter is a vertical strip at least one line height wide that no percentage-bearing
 *    segment and no pairable name crosses, and that at most [crossingTolerance] other segments
 *    (name candidates with no pairable percentage, such as a full-width heading) cross. Each stretch
 *    of space between the blocking segments yields at most one gutter: the strip of one line height
 *    crossed by the fewest segments (nearest the stretch's centre on a tie), widened until it meets
 *    the nearest segment that does not cross it.
 * 3. Regions: the bands between gutters are walked left to right and merged into the current region
 *    until it holds a name (a pairable candidate or a self-contained entry) and a percentage (a bare
 *    one that satisfies a pairing shape with some candidate, or a self-contained one); then the region
 *    closes. Candidates and percentages that cannot pair with anything do not count, so stray text
 *    never closes a region early. Trailing bands that never complete join the last region.
 *
 *    In a single row of side-by-side tiles, an incomplete tile would merge into its neighbour and
 *    hand it the wrong counterpart. So the walk is also run for each tile order (name first,
 *    percentage first), where a band holding only the second kind of line cannot open a region (bands
 *    holding only lines that cannot pair open nothing, so the first occupied band opens it) and
 *    an incomplete tail is a region of its own; such regions pair nothing. The order whose walk
 *    closes more regions wins, unless the plain walk closes more than either. When the two orders
 *    close equally many regions but partition the bands differently (one line missing at a row's
 *    edge, or in the middle of two tiles, reads the same mirrored), the order whose closed regions
 *    keep their lines closer together in total wins (measured between consecutive bands holding
 *    countable lines, so a band of stray lines between them widens the distance), since a tile's own
 *    lines sit closer together than a neighbour's; the totals must differ by at least half a line height. Otherwise the reading is
 *    ambiguous and the bands are split wherever either order splits them, so nothing is paired
 *    across a boundary that either reading draws. When both orders give the same partition, the
 *    plain walk is kept.
 *
 * A segment that crosses a region boundary belongs to no region; by construction it can only be a
 * name candidate with no pairable percentage.
 */
internal object ColumnRegions {

    /** The crossing tolerance never drops below this many segments. */
    const val MIN_CROSSING_TOLERANCE: Int = 2

    /** The crossing tolerance is this share of the page's segments when that is larger. */
    const val CROSSING_TOLERANCE_SHARE: Double = 0.1

    /** At most this many non-pairable name candidates may cross a gutter on a page with [segmentCount] segments. */
    fun crossingTolerance(segmentCount: Int): Int =
        max(MIN_CROSSING_TOLERANCE, (segmentCount * CROSSING_TOLERANCE_SHARE).toInt())

    fun layout(segments: List<Segment>, lineHeight: Double): ColumnLayout {
        val pairable = LinePairing.pairableNames(segments, lineHeight)
        val pairablePercents = LinePairing.pairablePercents(segments, lineHeight)
        // A word tail is a line-break remnant of the name above it and never shapes the layout.
        val counted = segments.indices.filter { segments[it].kind !is SegmentKind.WordTail }
        val blocking = counted.filter { segments[it].kind !is SegmentKind.NameCandidate || it in pairable }
        val loose = counted.filter { segments[it].kind is SegmentKind.NameCandidate && it !in pairable }

        // lineHeight is 0 only without segments other than word tails, and then there are no free stretches either.
        val gutters = freeStretches(blocking.map { segments[it].rect })
            .filter { (left, right) -> right - left >= lineHeight }
            .mapNotNull { (left, right) -> gutterIn(left, right, segments, loose, crossingTolerance(counted.size), lineHeight) }

        val regions = regions(segments, gutters, pairable, pairablePercents, lineHeight)
        val regionOf = segments.map { segment -> regions.indexOfFirst { it.contains(segment.rect) } }
        return ColumnLayout(gutters, regions, regionOf, pairable)
    }

    /** The x-stretches between the union of [rects], excluding the space beyond the outermost ones. */
    private fun freeStretches(rects: List<Rect>): List<Pair<Double, Double>> {
        val sorted = rects.sortedBy { it.left }
        if (sorted.isEmpty()) return emptyList()
        val stretches = mutableListOf<Pair<Double, Double>>()
        var reach = sorted.first().right
        for (rect in sorted.drop(1)) {
            if (rect.left > reach) stretches += reach to rect.left
            reach = max(reach, rect.right)
        }
        return stretches
    }

    private fun gutterIn(
        left: Double,
        right: Double,
        segments: List<Segment>,
        loose: List<Int>,
        tolerance: Int,
        lineHeight: Double,
    ): Gutter? {
        val lastStart = right - lineHeight
        fun crossing(start: Double): List<Int> =
            loose.filter { segments[it].rect.left < start + lineHeight && segments[it].rect.right > start }

        val starts = buildList {
            add(left)
            add(lastStart)
            for (i in loose) {
                add(segments[i].rect.right)
                add(segments[i].rect.left - lineHeight)
            }
        }.filter { it in left..lastStart }.distinct()
        val centre = (left + right) / 2
        val start = starts.minWithOrNull(
            compareBy({ crossing(it).size }, { abs(it + lineHeight / 2 - centre) }, { it }),
        ) ?: return null
        val crossed = crossing(start)
        if (crossed.size > tolerance) return null

        val others = loose.filter { it !in crossed }.map { segments[it].rect }
        val gutterLeft = others.filter { it.right <= start }.maxOfOrNull { it.right }?.let { max(left, it) } ?: left
        val gutterRight = others.filter { it.left >= start + lineHeight }.minOfOrNull { it.left }?.let { min(right, it) } ?: right
        return Gutter(gutterLeft, gutterRight, crossed)
    }

    /** Which kind of line a side-by-side tile starts with, left to right. */
    private enum class TileOrder { NAME_FIRST, PERCENT_FIRST }

    /** A partition of the bands into groups, and the groups among them that hold both a name and a percentage. */
    private class Walk(val groups: List<IntRange>, val completeGroups: List<IntRange>) {
        val complete: Int get() = completeGroups.size
    }

    /**
     * Two tile orders whose walks close equally many regions are told apart only when their tiles'
     * inner separations differ in total by at least this share of a line height.
     */
    private const val ORDER_GAP_MARGIN: Double = 0.5

    private fun regions(
        segments: List<Segment>,
        gutters: List<Gutter>,
        pairable: Set<Int>,
        pairablePercents: Set<Int>,
        lineHeight: Double,
    ): List<Region> {
        val bandCount = gutters.size + 1
        val bandLeft = { band: Int -> if (band == 0) Double.NEGATIVE_INFINITY else gutters[band - 1].right }
        val bandRight = { band: Int -> if (band == gutters.size) Double.POSITIVE_INFINITY else gutters[band].left }
        val hasName = BooleanArray(bandCount)
        val hasPercent = BooleanArray(bandCount)
        for ((i, segment) in segments.withIndex()) {
            val band = (0 until bandCount).firstOrNull { segment.rect.left >= bandLeft(it) && segment.rect.right <= bandRight(it) }
                ?: continue
            when (segment.kind) {
                is SegmentKind.Entry -> {
                    hasName[band] = true
                    hasPercent[band] = true
                }
                // A candidate or a percentage that cannot pair with anything never completes a region.
                is SegmentKind.NameCandidate -> if (i in pairable) hasName[band] = true
                is SegmentKind.BarePercent -> if (i in pairablePercents) hasPercent[band] = true
                is SegmentKind.WordTail, is SegmentKind.Noise -> Unit
            }
        }

        val greedy = walk(hasName, hasPercent, order = null)
        val nameFirst = walk(hasName, hasPercent, TileOrder.NAME_FIRST)
        val percentFirst = walk(hasName, hasPercent, TileOrder.PERCENT_FIRST)
        val groups = when {
            greedy.complete > max(nameFirst.complete, percentFirst.complete) -> greedy.groups
            nameFirst.complete > percentFirst.complete -> nameFirst.groups
            percentFirst.complete > nameFirst.complete -> percentFirst.groups
            nameFirst.groups == percentFirst.groups -> greedy.groups
            else -> {
                // Mirrored readings of one row: a tile's own lines sit closer than its neighbour's.
                val occupied = BooleanArray(bandCount) { hasName[it] || hasPercent[it] }
                val nameFirstGap = innerSeparation(nameFirst, occupied, gutters)
                val percentFirstGap = innerSeparation(percentFirst, occupied, gutters)
                val margin = ORDER_GAP_MARGIN * lineHeight
                when {
                    nameFirstGap + margin <= percentFirstGap -> nameFirst.groups
                    percentFirstGap + margin <= nameFirstGap -> percentFirst.groups
                    else -> commonRefinement(nameFirst.groups, percentFirst.groups)
                }
            }
        }
        return groups.map { Region(bandLeft(it.first), bandRight(it.last)) }
    }

    /**
     * The total horizontal separation between the countable lines inside the complete groups of
     * [walk]: for each two consecutive [occupied] bands in a group, the distance from the first one's
     * right edge to the second one's left edge. Empty bands between them (lines that cannot pair)
     * count as separation; empty bands before a group's first occupied band do not.
     */
    private fun innerSeparation(walk: Walk, occupied: BooleanArray, gutters: List<Gutter>): Double =
        walk.completeGroups.sumOf { group ->
            group.filter { occupied[it] }.zipWithNext { a, b -> gutters[b - 1].right - gutters[a].left }.sum()
        }

    /**
     * The coarsest partition that refines both [a] and [b]: a band range stays whole only where both
     * partitions keep it whole, so no region spans lines that either reading assigns to different tiles.
     */
    private fun commonRefinement(a: List<IntRange>, b: List<IntRange>): List<IntRange> {
        val starts = (a.map { it.first } + b.map { it.first }).distinct().sorted()
        val end = max(a.last().last, b.last().last)
        return starts.mapIndexed { i, start -> start..(if (i == starts.lastIndex) end else starts[i + 1] - 1) }
    }

    /**
     * Walks the bands left to right, merging them into the current group until it holds a name and
     * a percentage. With no [order], trailing bands that never complete join the last group. With an
     * [order], a band that holds only the second kind of line cannot open a group: it closes, together
     * with any empty bands before it, a group of its own. Trailing bands that never complete form a
     * group of their own too; such groups pair nothing. Empty bands (only lines that cannot pair)
     * never open a group, so they cannot shield a second-kind-only band behind them.
     */
    private fun walk(hasName: BooleanArray, hasPercent: BooleanArray, order: TileOrder?): Walk {
        val bandCount = hasName.size
        val groups = mutableListOf<IntRange>()
        val completeGroups = mutableListOf<IntRange>()
        var first = 0
        var name = false
        var percent = false
        for (band in 0 until bandCount) {
            // Bands holding no countable line open nothing: the group opens at its first occupied band.
            if (!name && !percent && order != null) {
                val secondKindOnly = when (order) {
                    TileOrder.NAME_FIRST -> hasPercent[band] && !hasName[band]
                    TileOrder.PERCENT_FIRST -> hasName[band] && !hasPercent[band]
                }
                if (secondKindOnly) {
                    groups += first..band
                    first = band + 1
                    continue
                }
            }
            name = name || hasName[band]
            percent = percent || hasPercent[band]
            if (name && percent) {
                groups += first..band
                completeGroups += first..band
                first = band + 1
                name = false
                percent = false
            }
        }
        if (first < bandCount) {
            if (order == null && groups.isNotEmpty()) {
                groups[groups.lastIndex] = groups.last().first until bandCount
            } else {
                groups += first until bandCount
            }
        }
        return Walk(groups, completeGroups)
    }
}
