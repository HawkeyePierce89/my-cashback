package ws.karmanov.mycashback.core.parser

/**
 * Turns one OCR pass over a cashback screenshot into cashback entries.
 *
 * The pipeline, in order:
 * 1. sanitise the input and normalise whitespace (see [sanitize]);
 * 2. find percentages, split lines with several of them, and classify each segment as a
 *    self-contained entry, a bare percentage, a name candidate or noise (see [LineClassifier]);
 * 3. derive column regions so that no pairing crosses a tile boundary (see [ColumnRegions]);
 * 4. pair name candidates with bare percentages inside each region (see [LinePairing]); unpaired
 *    lines are dropped, which removes headings, buttons and captions;
 * 5. flag the base rate (see [BASE_RATE_KEYS]);
 * 6. sort into reading order (see [readingOrder]);
 * 7. remove duplicates: identity is `(key, percent)`, and the first entry in reading order wins
 *    together with its flags and display name.
 *
 * Nothing throws: odd input yields an empty list or a partial result.
 */
object CashbackParser {

    /** The cashback entries on [page], in reading order, without duplicates. Every entry is reported as selected. */
    fun parse(page: OcrPage): List<CashbackEntry> = parseEntries(page).map { it.toEntry(selected = true) }

    /**
     * Merges the entries of several screenshots of one import: the pages are concatenated in order
     * and only the first entry of each `(key, percent)` identity is kept, with its flags.
     */
    fun mergeImports(pages: List<List<CashbackEntry>>): List<CashbackEntry> =
        pages.flatten().distinctBy { it.key to it.percent }
}

/**
 * An entry before selection is decided.
 *
 * @property rect the union of its lines' boxes, in pixels.
 * @property brightness the brightness of each of its lines that has one.
 */
internal data class ParsedEntry(
    val name: String,
    val key: String,
    val percent: Percent,
    val upTo: Boolean,
    val baseRate: Boolean,
    val rect: Rect,
    val brightness: List<Double>,
) {
    fun toEntry(selected: Boolean) = CashbackEntry(name, key, percent, upTo, selected, baseRate)
}

/** Parser steps 1–8, 10 and 11: every entry on [page] in reading order, duplicates removed. */
internal fun parseEntries(page: OcrPage): List<ParsedEntry> {
    val segments = LineClassifier.classify(page)
    if (segments.isEmpty()) return emptyList()
    val lineHeight = medianLineHeight(segments)
    val layout = ColumnRegions.layout(segments, lineHeight)
    val pairing = LinePairing.pair(segments, layout.regionOf, lineHeight)

    val selfContained = segments.mapNotNull { segment ->
        val kind = segment.kind as? SegmentKind.Entry ?: return@mapNotNull null
        ParsedEntry(kind.name, kind.key, kind.percent, kind.upTo, isBaseRate(kind.key), segment.rect, listOfNotNull(segment.brightness))
    }
    val paired = pairing.pairs.map { pair ->
        val nameSegment = segments[pair.name]
        val percentSegment = segments[pair.percent]
        val name = nameSegment.kind as SegmentKind.NameCandidate
        val percent = percentSegment.kind as SegmentKind.BarePercent
        ParsedEntry(
            name = name.name,
            key = name.key,
            percent = percent.percent,
            upTo = percent.upTo,
            baseRate = isBaseRate(name.key),
            rect = union(nameSegment.rect, percentSegment.rect),
            brightness = listOfNotNull(nameSegment.brightness, percentSegment.brightness),
        )
    }
    return readingOrder(selfContained + paired, lineHeight) { it.rect }.distinctBy { it.key to it.percent }
}

/** The median height of [segments], or 0 when there are none. */
internal fun medianLineHeight(segments: List<Segment>): Double {
    if (segments.isEmpty()) return 0.0
    val heights = segments.map { it.rect.height }.sorted()
    val middle = heights.size / 2
    return if (heights.size % 2 == 1) heights[middle] else (heights[middle - 1] + heights[middle]) / 2
}

/**
 * Sorts [items] into reading order by the top-left anchor of their boxes. Items whose anchor tops
 * lie within half [lineHeight] of the first item of a row form that row; rows run top to bottom
 * and items within a row left to right. Equal anchors keep their input order.
 */
internal fun <T> readingOrder(items: List<T>, lineHeight: Double, rectOf: (T) -> Rect): List<T> {
    val byTop = items.sortedWith(compareBy({ rectOf(it).top }, { rectOf(it).left }))
    val rows = mutableListOf<MutableList<T>>()
    var rowTop = 0.0
    for (item in byTop) {
        val top = rectOf(item).top
        if (rows.isEmpty() || top - rowTop > lineHeight / 2) {
            rows += mutableListOf(item)
            rowTop = top
        } else {
            rows.last() += item
        }
    }
    return rows.flatMap { row -> row.sortedBy { rectOf(it).left } }
}

private fun union(a: Rect, b: Rect) = Rect(
    left = minOf(a.left, b.left),
    top = minOf(a.top, b.top),
    right = maxOf(a.right, b.right),
    bottom = maxOf(a.bottom, b.bottom),
)
