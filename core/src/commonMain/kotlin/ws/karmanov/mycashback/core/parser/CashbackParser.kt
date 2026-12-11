package ws.karmanov.mycashback.core.parser

import ws.karmanov.mycashback.core.category.CategoryDictionary

/**
 * Turns one OCR pass over a cashback screenshot into cashback entries.
 *
 * The pipeline, in order:
 * 1. sanitise the input and normalise whitespace (see [sanitize]);
 * 2. find percentages, split lines with several of them, and classify each segment as a
 *    self-contained entry, a bare percentage, a name candidate or noise (see [LineClassifier]);
 * 3. derive column regions so that no pairing crosses a tile boundary (see [ColumnRegions]);
 * 4. join names wrapped onto two or three lines inside one region into one name candidate or entry
 *    (see [NameContinuation]); the merged segments keep the regions of step 3;
 * 5. pair name candidates with bare percentages inside each region (see [LinePairing]); unpaired
 *    lines are dropped, which removes headings, buttons and captions;
 * 6. flag the base rate (see [isBaseRate]);
 * 7. sort into reading order (see [readingOrder]);
 * 8. concatenate the pages of one import in page order (see [parsePages]);
 * 9. mark selection from brightness once over every entry of the import: dimmed entries are kept but
 *    not selected (see [SelectionClassifier]). A page holding only dimmed rows is therefore told
 *    apart from a page holding only selected ones;
 * 10. for a single page ([parse]), remove duplicates: identity is `(key, percent)`, and the first
 *    entry in reading order wins together with its flags and display name.
 *
 * Nothing throws: odd input yields an empty list or a partial result.
 */
internal object CashbackParser {

    /** The cashback entries on [page], in reading order, without duplicates. */
    fun parse(page: OcrPage): List<CashbackEntry> =
        parsePages(listOf(page)).distinctBy { it.key to it.percent }

    /**
     * The cashback entries of every page of one import: each page in reading order, the pages in
     * the given order, duplicates included. Selection is decided once over all of them, so the
     * brightness of every screenshot of the import counts.
     */
    fun parsePages(pages: List<OcrPage>): List<CashbackEntry> {
        val entries = pages.flatMap { page ->
            val segments = LineClassifier.classify(page)
            val lineHeight = medianLineHeight(segments)
            readingOrder(parsedEntries(segments, lineHeight), lineHeight)
        }
        val selected = SelectionClassifier.selected(entries.map { it.brightness })
        return entries.zip(selected, ParsedEntry::toEntry)
    }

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

/** Pipeline steps 3–6 over classified [classified] segments: every entry, in no particular order, duplicates included. */
internal fun parsedEntries(classified: List<Segment>, lineHeight: Double): List<ParsedEntry> {
    val layout = ColumnRegions.layout(classified, lineHeight)
    val continuation = NameContinuation.merge(classified, layout.regionOf)
    val segments = continuation.segments
    val pairing = LinePairing.pair(segments, continuation.regionOf, lineHeight)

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
    return selfContained + paired
}

/** The median height of [segments], or 0 when there are none. */
internal fun medianLineHeight(segments: List<Segment>): Double {
    if (segments.isEmpty()) return 0.0
    val heights = segments.map { it.rect.height }.sorted()
    val middle = heights.size / 2
    return if (heights.size % 2 == 1) heights[middle] else (heights[middle - 1] + heights[middle]) / 2
}

/**
 * Sorts [entries] into reading order by the top-left anchor of their boxes. Entries whose anchor tops
 * lie within half [lineHeight] of the first entry of a row form that row; rows run top to bottom
 * and entries within a row left to right. Equal anchors keep their input order.
 */
internal fun readingOrder(entries: List<ParsedEntry>, lineHeight: Double): List<ParsedEntry> {
    val byTop = entries.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
    val rows = mutableListOf<MutableList<ParsedEntry>>()
    var rowTop = 0.0
    for (entry in byTop) {
        val top = entry.rect.top
        if (rows.isEmpty() || top - rowTop > lineHeight / 2) {
            rows += mutableListOf(entry)
            rowTop = top
        } else {
            rows.last() += entry
        }
    }
    return rows.flatMap { row -> row.sortedBy { it.rect.left } }
}

private fun union(a: Rect, b: Rect) = Rect(
    left = minOf(a.left, b.left),
    top = minOf(a.top, b.top),
    right = maxOf(a.right, b.right),
    bottom = maxOf(a.bottom, b.bottom),
)

/**
 * Whether the category with comparison key [key] is the base rate (parser step 6): one of the alias
 * keys of [CategoryDictionary.BASE_RATE_ID]. "Все покупки", "ВСЕ поКупки" and "На всё" match;
 * "Все для дома" does not.
 */
internal fun isBaseRate(key: String): Boolean = key in CategoryDictionary.baseRateKeys
