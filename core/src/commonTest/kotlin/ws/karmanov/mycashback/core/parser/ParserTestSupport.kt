package ws.karmanov.mycashback.core.parser

import ws.karmanov.mycashback.core.parser.fixtures.Fixtures
import ws.karmanov.mycashback.core.parser.fixtures.toOcrPage
import kotlin.test.assertTrue

/** Test pages are 1000 × 2000 px, like the synthetic fixtures; coordinates below are in pixels. */
internal const val PAGE_WIDTH = 1000
internal const val PAGE_HEIGHT = 2000

internal fun pxLine(text: String, left: Int, top: Int, right: Int, bottom: Int, brightness: Double? = 0.8) = OcrLine(
    text = text,
    box = Box(left / PAGE_WIDTH.toDouble(), top / PAGE_HEIGHT.toDouble(), right / PAGE_WIDTH.toDouble(), bottom / PAGE_HEIGHT.toDouble()),
    confidence = 0.99,
    brightness = brightness,
)

internal fun pxPage(lines: List<OcrLine>) = OcrPage(PAGE_WIDTH, PAGE_HEIGHT, lines)

internal fun pxPage(vararg lines: OcrLine) = pxPage(lines.toList())

internal fun syntheticPage(case: String): OcrPage =
    (Fixtures.synthetic()[case] ?: error("no synthetic fixture $case")).toOcrPage()

/** The classified segments of a page together with its line height and column layout. */
internal class PageAnalysis(page: OcrPage) {
    val segments: List<Segment> = LineClassifier.classify(page)
    val lineHeight: Double = medianLineHeight(segments)
    val layout: ColumnLayout = ColumnRegions.layout(segments, lineHeight)

    fun index(text: String): Int {
        val matches = segments.indices.filter { segments[it].text == text }
        assertTrue(matches.size == 1, "expected exactly one segment \"$text\", found ${matches.size}")
        return matches.single()
    }

    fun rect(text: String): Rect = segments[index(text)].rect

    fun region(text: String): Int = layout.regionOf[index(text)]

    fun crossesGutter(text: String): Boolean = layout.gutters.any { index(text) in it.crossing }

    fun pairing(): Pairing = LinePairing.pair(segments, layout.regionOf, lineHeight)

    /** Pairs as (name text, percentage text). */
    fun pairTexts(): Set<Pair<String, String>> =
        pairing().pairs.mapTo(mutableSetOf()) { segments[it.name].text to segments[it.percent].text }
}

internal fun names(entries: List<CashbackEntry>): List<String> = entries.map { it.name }

internal fun namesAndPercents(entries: List<CashbackEntry>): List<Pair<String, String>> =
    entries.map { it.name to it.percent.value }
