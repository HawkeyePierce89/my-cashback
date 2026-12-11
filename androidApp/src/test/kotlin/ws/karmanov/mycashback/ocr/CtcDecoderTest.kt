package ws.karmanov.mycashback.ocr

import kotlin.test.Test
import kotlin.test.assertEquals

class CtcDecoderTest {

    // Classes: 0 blank, 1 "а", 2 "б", 3 "в", 4 " ".
    private val decoder = CtcDecoder(listOf("а", "б", "в"))

    /** One time step per entry: the winning class gets [prob], the others share the rest evenly. */
    private fun steps(vararg winners: Pair<Int, Float>): FloatArray {
        val classes = decoder.classes.size
        val out = FloatArray(winners.size * classes)
        winners.forEachIndexed { t, (winner, prob) ->
            val rest = (1 - prob) / (classes - 1)
            for (c in 0 until classes) out[t * classes + c] = if (c == winner) prob else rest
        }
        return out
    }

    @Test
    fun theClassesAreBlankCharactersAndASpace() {
        assertEquals(listOf("blank", "а", "б", "в", " "), decoder.classes)
    }

    @Test
    fun repeatsCollapseAndBlanksSeparate() {
        val probs = steps(1 to 0.9f, 1 to 0.8f, 0 to 0.99f, 1 to 0.7f, 2 to 0.6f, 4 to 0.95f, 4 to 0.9f)
        val result = decoder.decode(probs, 0, 7)
        // а (0.9), а repeated (skipped), blank, а again (0.7), б (0.6), space (0.95), space repeated.
        assertEquals("ааб ", result.text)
        assertEquals((0.9 + 0.7 + 0.6 + 0.95) / 4, result.confidence, 1e-5)
    }

    @Test
    fun onlyBlanksGiveAnEmptyLineWithZeroConfidence() {
        val result = decoder.decode(steps(0 to 0.9f, 0 to 0.8f), 0, 2)
        assertEquals(CtcResult("", 0.0), result)
    }

    @Test
    fun aTieGoesToTheFirstClass() {
        val probs = floatArrayOf(0.1f, 0.4f, 0.4f, 0.05f, 0.05f)
        assertEquals("а", decoder.decode(probs, 0, 1).text)
    }

    @Test
    fun probabilitiesAreRoundedToFiveDecimals() {
        val probs = floatArrayOf(0f, 0.123456f, 0f, 0f, 0f)
        assertEquals(0.12346, decoder.decode(probs, 0, 1).confidence, 1e-12)
    }

    @Test
    fun aLineIsReadFromItsOffsetInTheBatch() {
        val first = steps(1 to 0.9f, 0 to 0.9f)
        val second = steps(3 to 0.8f, 2 to 0.7f)
        val batch = first + second
        assertEquals("а", decoder.decode(batch, 0, 2).text)
        val result = decoder.decode(batch, first.size, 2)
        assertEquals("вб", result.text)
        assertEquals(0.75, result.confidence, 1e-5)
    }

    @Test
    fun theCharacterListIsSplitIntoLines() {
        assertEquals(listOf("а", "б", "в"), CtcDecoder.parseCharacters("а\nб\nв\n"))
        assertEquals(listOf("а", "б"), CtcDecoder.parseCharacters("а\r\nб"))
        assertEquals(listOf("а", "б"), CtcDecoder.parseCharacters("а\rб"))
        assertEquals(emptyList(), CtcDecoder.parseCharacters(""))
    }
}
