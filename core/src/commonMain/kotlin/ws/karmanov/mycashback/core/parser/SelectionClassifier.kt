package ws.karmanov.mycashback.core.parser

/**
 * Decides which entries are selected (shown normally) and which are not (dimmed), from the
 * brightness of their lines. Brightness is the contrast of the text against its own background
 * (see [OcrLine.brightness]), so dimmed rows form the low group on dark and light themes alike.
 *
 * The rule (parser step 9):
 * - an entry's brightness is the mean over its lines that have a value;
 * - if any entry has no brightness, or there are fewer than 2 entries, every entry is selected;
 * - otherwise the values are sorted and split at the largest gap between neighbours. There are two
 *   groups when that gap is at least [MIN_GAP] and is also larger than the spread (max − min) inside
 *   each group. Entries in the low group are not selected; with a single group all are selected.
 *
 * Entries are never dropped here; only their `selected` flag is decided.
 */
internal object SelectionClassifier {

    /**
     * The smallest brightness gap that separates selected from unselected entries. Contrast of
     * normal and dimmed text on the real fixtures differs by far more than this, while the spread of
     * one group (anti-aliasing, icons inside the box, OCR box padding) stays well below it.
     */
    const val MIN_GAP = 0.15

    /**
     * Whether each entry is selected, given the brightness values of each entry's lines (only those
     * lines that have one). The result has the same size and order as [lineBrightness].
     */
    fun selected(lineBrightness: List<List<Double>>): List<Boolean> {
        val all = List(lineBrightness.size) { true }
        if (lineBrightness.size < 2 || lineBrightness.any { it.isEmpty() }) return all
        val values = lineBrightness.map { it.average() }
        val threshold = lowGroupMax(values) ?: return all
        return values.map { it > threshold }
    }

    /** The largest value of the low group when [values] split into two groups, else `null`. */
    internal fun lowGroupMax(values: List<Double>): Double? {
        val sorted = values.sorted()
        if (sorted.size < 2) return null
        val split = (1 until sorted.size).maxBy { sorted[it] - sorted[it - 1] }
        val gap = sorted[split] - sorted[split - 1]
        val lowSpread = sorted[split - 1] - sorted[0]
        val highSpread = sorted.last() - sorted[split]
        val twoGroups = gap >= MIN_GAP && gap > lowSpread && gap > highSpread
        return if (twoGroups) sorted[split - 1] else null
    }
}
