package ws.karmanov.mycashback.core.parser

import ws.karmanov.mycashback.core.category.CategoryDictionary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BaseRateTest {

    @Test
    fun baseRateNamesMatchRegardlessOfCaseAndYo() {
        for (name in listOf("Все покупки", "ВСЕ поКупки", "На всё", "Остальные покупки", "Всё остальное", "На все покупки")) {
            assertTrue(isBaseRate(categoryKey(name)), name)
        }
    }

    @Test
    fun everyDocumentedKeyIsABaseRate() {
        val documented = setOf("все покупки", "на все", "на все покупки", "остальные покупки", "все остальное", "все остальные покупки", "прочие покупки", "любые покупки")
        assertEquals(documented, CategoryDictionary.baseRateKeys)
        for (key in CategoryDictionary.baseRateKeys) {
            assertTrue(isBaseRate(key), key)
        }
    }

    @Test
    fun otherCategoriesAreNotBaseRates() {
        for (name in listOf("Все для дома", "Покупки", "Все", "Такси", "Все покупки в аптеках")) {
            assertFalse(isBaseRate(categoryKey(name)), name)
        }
    }

    @Test
    fun parseFlagsTheBaseRate() {
        val entries = CashbackParser.parse(
            pxPage(
                pxLine("1% ВСЕ поКупки", 40, 100, 400, 130),
                pxLine("5% Все для дома", 40, 200, 400, 230),
                pxLine("Всё остальное", 40, 300, 300, 330), pxLine("2%", 900, 300, 950, 330),
            ),
        )
        assertEquals(listOf("ВСЕ поКупки" to true, "Все для дома" to false, "Всё остальное" to true), entries.map { it.name to it.baseRate })
    }
}
