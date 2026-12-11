package ws.karmanov.mycashback.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RussianOrderTest {
    private fun sorted(vararg names: String): List<String> = names.toList().sortedWith(RussianOrder)

    @Test
    fun yoSortsAsYe() {
        assertEquals(0, RussianOrder.compare("ёлка", "елка"))
        assertEquals(listOf("ежик", "ёлка", "енот"), sorted("енот", "ёлка", "ежик"))
        assertEquals(listOf("Ёж", "енот"), sorted("енот", "Ёж"))
    }

    @Test
    fun caseIsIgnored() {
        assertEquals(0, RussianOrder.compare("Альфа", "аЛЬФА"))
        assertEquals(listOf("альфа", "Бета", "вега"), sorted("вега", "Бета", "альфа"))
    }

    @Test
    fun digitsComeBeforeLatinWhichComesBeforeCyrillic() {
        assertEquals(listOf("1 Банк", "alpha", "Zeta", "Альфа", "яндекс"), sorted("яндекс", "Альфа", "Zeta", "alpha", "1 Банк"))
    }

    @Test
    fun equalNamesKeepAStableOrder() {
        assertEquals(listOf("Альфа", "АЛЬФА", "альфа"), sorted("Альфа", "АЛЬФА", "альфа"))
        assertEquals(listOf("альфа", "Альфа", "АЛЬФА"), sorted("альфа", "Альфа", "АЛЬФА"))
    }

    @Test
    fun aPrefixComesFirst() {
        assertEquals(listOf("Альфа", "Альфа Банк"), sorted("Альфа Банк", "Альфа"))
    }

    @Test
    fun comparesByCodePointNotByUtf16Unit() {
        // U+FF21 is below U+1F600 as a code point, although the emoji's high surrogate (U+D83D) is below U+FF21.
        assertTrue(RussianOrder.compare("Ａ", "😀") < 0)
        assertTrue(RussianOrder.compare("😀", "Ａ") > 0)
    }
}
