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
 * Derives column regions before any pairing (parser step 6), so that no pairing shape can cross a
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
 *    until it holds a name (a candidate or a self-contained entry) and a percentage (bare or
 *    self-contained); then the region closes. Trailing bands that never complete join the last region.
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
        val blocking = segments.indices.filter { segments[it].kind !is SegmentKind.NameCandidate || it in pairable }
        val loose = segments.indices.filter { segments[it].kind is SegmentKind.NameCandidate && it !in pairable }

        val gutters = if (lineHeight > 0.0) {
            freeStretches(blocking.map { segments[it].rect })
                .filter { (left, right) -> right - left >= lineHeight }
                .mapNotNull { (left, right) -> gutterIn(left, right, segments, loose, lineHeight) }
        } else {
            emptyList()
        }

        val regions = regions(segments, gutters)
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

    private fun gutterIn(left: Double, right: Double, segments: List<Segment>, loose: List<Int>, lineHeight: Double): Gutter? {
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
        if (crossed.size > crossingTolerance(segments.size)) return null

        val others = loose.filter { it !in crossed }.map { segments[it].rect }
        val gutterLeft = others.filter { it.right <= start }.maxOfOrNull { it.right }?.let { max(left, it) } ?: left
        val gutterRight = others.filter { it.left >= start + lineHeight }.minOfOrNull { it.left }?.let { min(right, it) } ?: right
        return Gutter(gutterLeft, gutterRight, crossed)
    }

    private fun regions(segments: List<Segment>, gutters: List<Gutter>): List<Region> {
        val bandCount = gutters.size + 1
        val bandLeft = { band: Int -> if (band == 0) Double.NEGATIVE_INFINITY else gutters[band - 1].right }
        val bandRight = { band: Int -> if (band == gutters.size) Double.POSITIVE_INFINITY else gutters[band].left }
        val hasName = BooleanArray(bandCount)
        val hasPercent = BooleanArray(bandCount)
        for (segment in segments) {
            val band = (0 until bandCount).firstOrNull { segment.rect.left >= bandLeft(it) && segment.rect.right <= bandRight(it) }
                ?: continue
            when (segment.kind) {
                is SegmentKind.Entry -> {
                    hasName[band] = true
                    hasPercent[band] = true
                }
                is SegmentKind.NameCandidate -> hasName[band] = true
                is SegmentKind.BarePercent -> hasPercent[band] = true
                is SegmentKind.Noise -> Unit
            }
        }

        val groups = mutableListOf<IntRange>()
        var first = 0
        var name = false
        var percent = false
        for (band in 0 until bandCount) {
            name = name || hasName[band]
            percent = percent || hasPercent[band]
            if (name && percent) {
                groups += first..band
                first = band + 1
                name = false
                percent = false
            }
        }
        if (first < bandCount) {
            if (groups.isEmpty()) groups += first until bandCount else groups[groups.lastIndex] = groups.last().first until bandCount
        }
        return groups.map { Region(bandLeft(it.first), bandRight(it.last)) }
    }
}
