package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OverviewSearchTest {
    /**
     * Альфа: Всё остальное 1, Кафе и рестораны 7, Супермаркеты 5, Ёлочные игрушки 4.
     * Тинькофф: Кафе и рестораны 6, "Ёлочные Игрушки" (an unknown name under the same key) 3.
     * Сбер: no rules.
     */
    private suspend fun TestScope.seededStore(): CashbackStore {
        val store = testStore()
        val alfa = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(entry("Все покупки", "1"), entry("Кафе и рестораны", "7"), entry("Супермаркеты", "5")),
        ).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Рестораны", "6"))).ok()
        store.saveImport("Сбер", CURRENT, CURRENT, emptyList()).ok()
        store.insertRawRule(tinkoff.id, CURRENT, "key:елочные игрушки", null, "Игрушки на ёлку", "3")
        store.insertRawRule(alfa.id, CURRENT, "key:елочные игрушки", null, "Ёлочные игрушки", "4")
        return store
    }

    private val allTitles = listOf("Всё остальное", "Ёлочные игрушки", "Кафе и рестораны", "Супермаркеты")

    @Test
    fun aQueryFindsAGroupByItsTitle() = runTest {
        val store = seededStore()
        assertEquals(
            listOf("Кафе и рестораны: Альфа 7*, Тинькофф 6"),
            store.overview(CURRENT, "кафе").first().summary(),
        )
        assertEquals(listOf("Кафе и рестораны"), store.overview(CURRENT, "РЕСТОРАН").first().titles())
    }

    @Test
    fun aQueryFindsAGroupByADictionaryAlias() = runTest {
        val store = seededStore()
        assertEquals(listOf("Супермаркеты"), store.overview(CURRENT, "продукты").first().titles())
    }

    @Test
    fun aQueryFindsTheBaseRateGroupByItsAliases() = runTest {
        val store = seededStore()
        assertEquals(listOf("Всё остальное"), store.overview(CURRENT, "все покупки").first().titles())
    }

    @Test
    fun theQueryIsFoldedLikeTheTitles() = runTest {
        val store = seededStore()
        // Upper case and "Ё" fold to "е"; the title "Ёлочные игрушки" folds the same way.
        assertEquals(listOf("Ёлочные игрушки"), store.overview(CURRENT, "ЁЛ").first().titles())
        assertEquals(listOf("Ёлочные игрушки"), store.overview(CURRENT, "елочные").first().titles())
        // Whitespace is trimmed and collapsed.
        assertEquals(listOf("Кафе и рестораны"), store.overview(CURRENT, "  кафе \t  и ").first().titles())
    }

    @Test
    fun aQueryMatchingOneMembersNameKeepsTheWholeUnknownGroup() = runTest {
        val store = seededStore()
        // Only Тинькофф's stored name says "на ёлку"; the group's title is Альфа's name.
        assertEquals(
            listOf("Ёлочные игрушки: Альфа 4*, Тинькофф 3"),
            store.overview(CURRENT, "на елку").first().summary(),
        )
    }

    @Test
    fun aMatchingGroupIsKeptWhole() = runTest {
        val store = seededStore()
        assertEquals(
            listOf("Кафе и рестораны: Альфа 7*, Тинькофф 6"),
            store.overview(CURRENT, "кафе").first().summary(),
        )
    }

    @Test
    fun anEmptyOrBlankQueryMeansNoFilter() = runTest {
        val store = seededStore()
        assertEquals(allTitles, store.overview(CURRENT).first().titles())
        assertEquals(allTitles, store.overview(CURRENT, "").first().titles())
        assertEquals(allTitles, store.overview(CURRENT, "  \t ").first().titles())
    }

    @Test
    fun aQueryWithNoMatchGivesNoGroupsButKeepsBanksWithoutRules() = runTest {
        val store = seededStore()
        val overview = store.overview(CURRENT, "авиабилеты").first()
        assertEquals(emptyList(), overview.groups)
        assertEquals(listOf("Сбер"), overview.banksWithoutRules.map { it.name })
    }

    @Test
    fun foldSearchLowerCasesFoldsYoAndCollapsesWhitespace() {
        assertEquals("елка и кафе", foldSearch("  ЁЛКА \n и\tКафе "))
        assertEquals("", foldSearch(" \t "))
    }
}
