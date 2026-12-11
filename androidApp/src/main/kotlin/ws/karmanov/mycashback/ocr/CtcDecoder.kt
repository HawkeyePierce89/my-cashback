package ws.karmanov.mycashback.ocr

import kotlin.math.round

/** The text of one recognised line and its confidence, the mean probability of its characters. */
internal data class CtcResult(val text: String, val confidence: Double)

/**
 * Greedy CTC decoding of the recognition model's output, as rapidocr's `CTCLabelDecode` does it.
 *
 * The classes are: 0 the CTC blank, then [characters] in order, then a space. At each time step the
 * most probable class is taken; a class repeated at the next step and the blank are skipped.
 */
internal class CtcDecoder(characters: List<String>) {
    /** Every class of the model output: the blank, the characters, the space. */
    val classes: List<String> = buildList {
        add(BLANK)
        addAll(characters)
        add(" ")
    }

    /**
     * Decodes one line from [probs], `steps × classes.size` values of that line starting at
     * [offset], row-major by step.
     *
     * The confidence is the mean of the kept characters' probabilities, each rounded to 5 decimals
     * as the reference rounds them; 0 when no character is kept.
     */
    fun decode(probs: FloatArray, offset: Int, steps: Int): CtcResult {
        val classCount = classes.size
        require(offset >= 0 && offset + steps * classCount <= probs.size) { "the output does not hold $steps steps" }
        val text = StringBuilder()
        var sum = 0.0
        var kept = 0
        var previous = -1
        for (t in 0 until steps) {
            val base = offset + t * classCount
            var best = 0
            var bestProb = probs[base]
            for (c in 1 until classCount) {
                // Strictly greater: the first maximum wins, as numpy's argmax.
                if (probs[base + c] > bestProb) {
                    best = c
                    bestProb = probs[base + c]
                }
            }
            if (best != previous && best != BLANK_INDEX) {
                text.append(classes[best])
                sum += round5(bestProb.toDouble())
                kept++
            }
            previous = best
        }
        val confidence = if (kept == 0) 0.0 else round5(sum / kept)
        return CtcResult(text.toString(), confidence)
    }

    companion object {
        private const val BLANK = "blank"
        private const val BLANK_INDEX = 0

        /**
         * The character list of the model metadata value `character`: one character per line, split
         * like Python's `str.splitlines()` on `\n`, `\r\n` and `\r`, with no empty entry after a
         * trailing line break.
         */
        fun parseCharacters(metadata: String): List<String> {
            val lines = metadata.split("\r\n", "\n", "\r")
            return if (lines.isNotEmpty() && lines.last().isEmpty()) lines.dropLast(1) else lines
        }

        private fun round5(value: Double): Double = round(value * 100_000) / 100_000
    }
}
