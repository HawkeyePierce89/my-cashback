package ws.karmanov.mycashback.core.category

import ws.karmanov.mycashback.core.parser.categoryKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class CategoryDictionaryTest {

    private val slug = Regex("^[a-z][a-z0-9]*(_[a-z0-9]+)*$")

    private fun idOf(name: String): String =
        CategoryDictionary.byAliasKey(categoryKey(name))?.id ?: fail("\"$name\" is not an alias")

    // --- data validation ---

    @Test
    fun hasAtLeastSixtyCategories() {
        assertTrue(CategoryDictionary.categories.size >= 60, "${CategoryDictionary.categories.size} categories")
    }

    @Test
    fun versionIsPositive() {
        assertTrue(CategoryDictionary.VERSION >= 1)
    }

    @Test
    fun idsAreUniqueSlugs() {
        val ids = CategoryDictionary.categories.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "duplicate ids: ${ids.groupBy { it }.filter { it.value.size > 1 }.keys}")
        for (id in ids) assertTrue(slug.matches(id), id)
    }

    @Test
    fun noAliasIsEmpty() {
        for (category in CategoryDictionary.categories) {
            assertTrue(category.aliases.isNotEmpty(), category.id)
            for (alias in category.aliases) {
                assertTrue(alias.isNotBlank(), "${category.id}: blank alias")
                assertTrue(categoryKey(alias).isNotEmpty(), "${category.id}: \"$alias\" has an empty key")
            }
        }
    }

    @Test
    fun noAliasKeyBelongsToTwoCategories() {
        val owners = mutableMapOf<String, String>()
        for (category in CategoryDictionary.categories) {
            for (alias in category.aliases) {
                val key = categoryKey(alias)
                val owner = owners.getOrPut(key) { category.id }
                assertEquals(owner, category.id, "key \"$key\" is in $owner and ${category.id}")
            }
        }
    }

    @Test
    fun displayNameIsAnAliasOfItsOwnCategory() {
        for (category in CategoryDictionary.categories) {
            assertTrue(category.displayName in category.aliases, category.id)
        }
    }

    @Test
    fun everyAliasResolvesToItsOwnCategory() {
        for (category in CategoryDictionary.categories) {
            for (alias in category.aliases) {
                assertSame(category, CategoryDictionary.byAliasKey(categoryKey(alias)), "\"$alias\"")
                assertTrue(CategoryDictionary.isAliasKey(categoryKey(alias)), "\"$alias\"")
            }
        }
    }

    // --- lookup API ---

    @Test
    fun byIdFindsCategoriesAndRejectsUnknownIds() {
        assertEquals("Всё остальное", CategoryDictionary.byId(CategoryDictionary.BASE_RATE_ID)?.displayName)
        assertEquals("Такси", CategoryDictionary.byId("taxi")?.displayName)
        assertNull(CategoryDictionary.byId("nope"))
        assertNull(CategoryDictionary.byId(""))
    }

    @Test
    fun aliasLookupIgnoresCaseYoAndPunctuation() {
        assertEquals("restaurants", idOf("КАфе и РеСТОраНы"))
        assertEquals("base_rate", idOf("ВСЁ ОСТАЛЬНОЕ"))
        assertEquals("telecom", idOf("связь,  интернет и тв"))
        assertNull(CategoryDictionary.byAliasKey("ракеты"))
        assertFalse(CategoryDictionary.isAliasKey("ракеты"))
        assertFalse(CategoryDictionary.isAliasKey(""))
    }

    // --- required merges ---

    @Test
    fun restaurantsMerge() {
        for (name in listOf("Рестораны", "Рестораны и кафе", "Кафе", "Кафе и рестораны")) assertEquals("restaurants", idOf(name), name)
    }

    @Test
    fun clothesMerge() {
        for (name in listOf("Магазины одежды", "Одежда", "Одежда и обувь")) assertEquals("clothes", idOf(name), name)
    }

    @Test
    fun medicineMerge() {
        for (name in listOf("Медицинские услуги", "Медицинские клиники", "Здоровье и медицина", "Медицина")) {
            assertEquals("medicine", idOf(name), name)
        }
    }

    @Test
    fun telecomMerge() {
        for (name in listOf("Связь", "Мобильная связь", "Интернет и ТВ", "Связь, интернет и телевидение", "ТВ", "Связь, интернет и ТВ")) {
            assertEquals("telecom", idOf(name), name)
        }
    }

    @Test
    fun supermarketsMerge() {
        for (name in listOf("Продукты", "Продуктовые магазины", "Супермаркеты")) assertEquals("supermarkets", idOf(name), name)
    }

    @Test
    fun fuelMerge() {
        for (name in listOf("Топливо", "Заправки", "АЗС")) assertEquals("fuel", idOf(name), name)
    }

    @Test
    fun railwayMerge() {
        for (name in listOf("ЖД", "Ж/д", "Ж/Д", "ЖД билеты", "Ж/д билеты")) assertEquals("railway_tickets", idOf(name), name)
    }

    // --- required non-merges ---

    @Test
    fun separateCategoriesStaySeparate() {
        val separate = listOf(
            "Фастфуд" to "fast_food",
            "Аптеки" to "pharmacies",
            "Автоуслуги" to "car_services",
            "Автозапчасти" to "car_parts",
            "Отели" to "hotels",
            "Авиабилеты" to "air_tickets",
            "ЖД билеты" to "railway_tickets",
            "Такси" to "taxi",
        )
        for ((name, id) in separate) assertEquals(id, idOf(name), name)
        assertEquals(separate.size, separate.map { it.second }.toSet().size)
        assertNotEquals(idOf("Фастфуд"), idOf("Кафе и рестораны"))
        assertNotEquals(idOf("Аптеки"), idOf("Медицина"))
    }

    // --- stage 3 dictionary gaps ---

    @Test
    fun versionIsTwo() {
        assertEquals(2, CategoryDictionary.VERSION)
    }

    @Test
    fun shortGenericNamesJoinTheirCategories() {
        assertEquals("sport_goods", idOf("Спорт"))
        assertEquals("kids", idOf("Дети"))
        assertEquals("medicine", idOf("Здоровье"))
        assertEquals("public_transport", idOf("Транспорт"))
    }

    @Test
    fun autoIsItsOwnCategory() {
        assertEquals("auto", idOf("Авто"))
        assertEquals("auto", idOf("Автомобиль"))
        for (other in listOf("fuel", "car_services", "car_parts")) assertNotNull(CategoryDictionary.byId(other), other)
        assertEquals(4, setOf(idOf("Авто"), idOf("АЗС"), idOf("Автоуслуги"), idOf("Автозапчасти")).size)
        assertEquals("Авто", CategoryDictionary.byId("auto")?.displayName)
    }

    @Test
    fun electronicsAndAppliancesIsItsOwnCategory() {
        assertEquals("electronics_appliances", idOf("Электроника и бытовая техника"))
        assertEquals("electronics", idOf("Электроника"))
        assertEquals("home_appliances", idOf("Бытовая техника"))
        assertEquals("Электроника и бытовая техника", CategoryDictionary.byId("electronics_appliances")?.displayName)
    }

    @Test
    fun beautyGeneralIsSeparateFromBeautySalons() {
        assertEquals("beauty_general", idOf("Красота"))
        assertEquals("beauty", idOf("Салоны красоты"))
        assertEquals("beauty", idOf("Парикмахерские"))
        assertEquals("Красота", CategoryDictionary.byId("beauty_general")?.displayName)
        assertFalse("Красота" in assertNotNull(CategoryDictionary.byId("beauty")).aliases)
    }

    @Test
    fun combinedNamesAreNotAliases() {
        assertFalse(CategoryDictionary.isAliasKey(categoryKey("Красота и здоровье")))
        assertFalse(CategoryDictionary.isAliasKey(categoryKey("Аптеки и оптика")))
    }

    @Test
    fun tutuHotelsIsNotListed() {
        assertFalse(CategoryDictionary.isAliasKey(categoryKey("Туту Отели")))
    }

    // --- two-letter alias keys ---

    @Test
    fun twoLetterAliasKeys() {
        assertTrue(CategoryDictionary.isAliasKey("жд"))
        assertTrue(CategoryDictionary.isAliasKey("тв"))
        assertEquals("railway_tickets", CategoryDictionary.byAliasKey("жд")?.id)
        assertEquals("telecom", CategoryDictionary.byAliasKey("тв")?.id)
        assertFalse(CategoryDictionary.isAliasKey("жк"))
        assertFalse(CategoryDictionary.isAliasKey("ок"))
    }

    // --- base rate ---

    @Test
    fun baseRateKeysAreTheStageOneSpellings() {
        assertEquals(
            setOf(
                "все покупки", "на все", "на все покупки", "остальные покупки", "все остальное",
                "все остальные покупки", "прочие покупки", "любые покупки",
            ),
            CategoryDictionary.baseRateKeys,
        )
        val baseRate = assertNotNull(CategoryDictionary.byId(CategoryDictionary.BASE_RATE_ID))
        assertEquals("Всё остальное", baseRate.displayName)
    }
}
