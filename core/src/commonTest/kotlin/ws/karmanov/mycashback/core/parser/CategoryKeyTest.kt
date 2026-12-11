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
}
