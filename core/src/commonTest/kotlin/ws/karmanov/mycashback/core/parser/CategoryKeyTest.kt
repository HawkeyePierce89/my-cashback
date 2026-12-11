package ws.karmanov.mycashback.core.parser

import kotlin.test.Test
import kotlin.test.assertEquals

class CategoryKeyTest {

    @Test
    fun ignoresCase() {
        assertEquals("кафе и рестораны", categoryKey("КАфе и РеСТОраНы"))
        assertEquals(categoryKey("Кафе и рестораны"), categoryKey("КАфе и РеСТОраНы"))
    }

    @Test
    fun treatsYoAsYe() {
        assertEquals(categoryKey("все"), categoryKey("Всё"))
        assertEquals("все", categoryKey("ВСЁ"))
    }

    @Test
    fun ignoresPunctuation() {
        assertEquals("связь интернет и тв", categoryKey("Связь, Интернет и ТВ"))
        assertEquals(categoryKey("связь интернет и тв"), categoryKey("Связь, Интернет и ТВ"))
    }

    @Test
    fun ignoresTrailingEqualsSign() {
        assertEquals(categoryKey("Только по кредитной карте"), categoryKey("Только по кредитной карте="))
    }

    @Test
    fun collapsesAndTrimsWhitespace() {
        assertEquals("аптеки и здоровье", categoryKey("  Аптеки \t и  здоровье  "))
        assertEquals("", categoryKey(" — "))
    }

    @Test
    fun keepsDigits() {
        assertEquals("кино 3d", categoryKey("Кино 3D"))
    }

    // --- Latin look-alike folding ---

    @Test
    fun foldsLatinLookAlikeInsideCyrillicWord() {
        assertEquals("такси", categoryKey("Такcи"))
    }

    @Test
    fun foldsEveryLookAlikeInBothCases() {
        for ((latin, cyrillic) in LOOK_ALIKE_PAIRS) {
            assertEquals("ж${cyrillic}ж", categoryKey("ж${latin}ж"), "lower $latin")
            assertEquals("ж${cyrillic}ж", categoryKey("Ж${latin.uppercaseChar()}Ж"), "upper $latin")
        }
    }

    @Test
    fun leavesAllLatinWordsUntouched() {
        assertEquals("duty free", categoryKey("Duty Free"))
        assertEquals("tutu", categoryKey("tutu"))
    }

    @Test
    fun foldsOnlyCyrillicWordsInMixedName() {
        assertEquals("кафе tutu", categoryKey("Кaфe tutu"))
    }

    @Test
    fun leavesDigitAndLatinWordsUntouched() {
        assertEquals("кино 3x 5k", categoryKey("Кинo 3x 5K"))
    }

    @Test
    fun wordWithDigitsAndCyrillicIsFolded() {
        assertEquals("такси24", categoryKey("Тaкси24"))
    }

    companion object {
        /** The 12 Latin look-alikes (lower case) and their Cyrillic counterparts (lower case). */
        val LOOK_ALIKE_PAIRS: List<Pair<Char, Char>> = listOf(
            'a' to 'а', 'c' to 'с', 'e' to 'е', 'o' to 'о', 'p' to 'р', 'x' to 'х',
            'y' to 'у', 'k' to 'к', 'm' to 'м', 't' to 'т', 'h' to 'н', 'b' to 'в',
        )
    }
}
