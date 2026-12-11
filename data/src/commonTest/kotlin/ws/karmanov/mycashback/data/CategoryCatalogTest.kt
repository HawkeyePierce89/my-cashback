package ws.karmanov.mycashback.data

import kotlinx.coroutines.test.runTest
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CategoryCatalogTest {
    private fun ids(query: String) = CategoryCatalog.search(query).map { it.id }

    @Test
    fun searchFindsByDisplayName() {
        assertEquals(listOf("taxi"), ids("такси"))
        assertTrue("restaurants" in ids("рестор"))
    }

    @Test
    fun searchFindsByAlias() {
        // "Продукты" is an alias of "Супермаркеты", not its display name.
        assertTrue("supermarkets" in ids("продукты"))
        assertTrue("pharmacies" in ids("аптека"))
    }

    @Test
    fun searchFoldsCaseYoAndWhitespace() {
        // "Всё для дома" is an alias of home goods; "Всё остальное" is the base rate's display name.
        assertTrue("home_goods" in ids("  ВСЕ   ДЛЯ "))
        assertEquals(listOf(CategoryDictionary.BASE_RATE_ID), ids("все ОСТАЛЬНОЕ"))
        assertEquals(listOf("taxi"), ids("ТАКСИ"))
    }

    @Test
    fun aQueryMatchingNothingGivesNothing() {
        assertEquals(emptyList(), ids("лунные прогулки"))
    }

    @Test
    fun theBaseRateComesFirstThenRussianOrder() {
        val matching = CategoryCatalog.search("все")
        assertEquals(CategoryDictionary.BASE_RATE_ID, matching.first().id)
        assertTrue("home_goods" in matching.map { it.id })

        val all = CategoryCatalog.search("")
        assertEquals(CategoryDictionary.BASE_RATE_ID, all.first().id)
        val rest = all.drop(1).map { it.displayName }
        assertEquals(rest.sortedWith(RussianOrder), rest)
    }

    @Test
    fun aBlankQueryReturnsEveryCategory() {
        for (query in listOf("", "   ", "\t\n")) {
            assertEquals(CategoryDictionary.categories.toSet(), CategoryCatalog.search(query).toSet(), query)
            assertEquals(CategoryDictionary.categories.size, CategoryCatalog.search(query).size, query)
        }
    }

    @Test
    fun resolveExact() {
        val resolution = assertIs<CategoryResolution.Known>(CategoryCatalog.resolve("  кафе  "))
        assertEquals("restaurants", resolution.category.id)
        assertEquals(MatchKind.EXACT, resolution.match)
    }

    @Test
    fun resolveTolerant() {
        val resolution = assertIs<CategoryResolution.Known>(CategoryCatalog.resolve("Медицинскне клиники"))
        assertEquals("medicine", resolution.category.id)
        assertEquals(MatchKind.TOLERANT, resolution.match)
    }

    @Test
    fun resolveUnknownTakesItsKeyFromTheText() {
        assertEquals(
            CategoryResolution.New("Лунные прогулки", "лунные прогулки"),
            CategoryCatalog.resolve("  ЛуННые \t прогулки "),
        )
    }

    @Test
    fun resolveEmpty() {
        for (text in listOf("", "   ", "\t", "!!! —")) {
            assertEquals(CategoryResolution.Empty, CategoryCatalog.resolve(text), text)
        }
    }

    @Test
    fun aManualRuleFromFreeTextGetsTheIdentityResolveGives() = runTest {
        val store = testStore()
        val bank = store.use("Альфа")
        for (text in listOf("кафе", "Медицинскне клиники", "  ЛуННые \t прогулки ")) {
            store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText(text), pct("5"), false).ok()
            val expected = when (val resolution = CategoryCatalog.resolve(text)) {
                is CategoryResolution.Known -> CategoryIdentity.known(resolution.category.id)
                is CategoryResolution.New -> CategoryIdentity.unknown(resolution.key)
                CategoryResolution.Empty -> error("resolves to Empty: $text")
            }
            assertTrue(expected.value in store.rules(bank.id, CURRENT).map { it.identity }, text)
        }
    }
}
