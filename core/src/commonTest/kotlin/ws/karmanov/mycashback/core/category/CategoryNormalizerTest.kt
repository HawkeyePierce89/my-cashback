package ws.karmanov.mycashback.core.category

import ws.karmanov.mycashback.core.parser.CategoryKeyTest
import ws.karmanov.mycashback.core.parser.categoryKey
import ws.karmanov.mycashback.core.parser.editDistance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CategoryNormalizerTest {

    private fun assertMatch(name: String, id: String, match: MatchKind) {
        val normalized = CategoryNormalizer.normalize(name)
        assertEquals(id, normalized.category?.id, "\"$name\"")
        assertEquals(match, normalized.match, "\"$name\"")
        assertEquals(CategoryDictionary.byId(id)?.displayName, normalized.displayName, "\"$name\"")
        assertEquals(name, normalized.recognizedName, "\"$name\"")
        assertEquals(categoryKey(name), normalized.key, "\"$name\"")
    }

    private fun assertUnknown(name: String): NormalizedName {
        val normalized = CategoryNormalizer.normalize(name)
        assertNull(normalized.category, "\"$name\" matched ${normalized.category?.id}")
        assertEquals(MatchKind.UNKNOWN, normalized.match, "\"$name\"")
        assertEquals(name, normalized.recognizedName)
        assertEquals(categoryKey(name), normalized.key)
        return normalized
    }

    // --- exact matches: required merges and non-merges ---

    @Test
    fun requiredMergesMatchExactly() {
        val merges = mapOf(
            "restaurants" to listOf("Рестораны", "Рестораны и кафе", "Кафе", "Кафе и рестораны", "КАфе и РеСТОраНы"),
            "clothes" to listOf("Магазины одежды", "Одежда"),
            "medicine" to listOf("Медицинские услуги", "Медицинские клиники", "Здоровье и медицина"),
            "telecom" to listOf("Связь", "Мобильная связь", "Интернет и ТВ", "Связь, интернет и телевидение", "ТВ"),
            "supermarkets" to listOf("Продукты", "Продуктовые магазины"),
            "fuel" to listOf("Топливо", "Заправки"),
            "railway_tickets" to listOf("ЖД", "Ж/д", "Ж/Д", "ЖД билеты"),
        )
        for ((id, names) in merges) for (name in names) assertMatch(name, id, MatchKind.EXACT)
    }

    @Test
    fun separateCategoriesStaySeparate() {
        val separate = listOf(
            "Фастфуд" to "fast_food",
            "Кафе и рестораны" to "restaurants",
            "Аптеки" to "pharmacies",
            "Медицина" to "medicine",
            "Автоуслуги" to "car_services",
            "Автозапчасти" to "car_parts",
            "Отели" to "hotels",
            "Авиабилеты" to "air_tickets",
            "ЖД билеты" to "railway_tickets",
            "Такси" to "taxi",
        )
        for ((name, id) in separate) assertMatch(name, id, MatchKind.EXACT)
        assertEquals(separate.size, separate.map { it.second }.toSet().size)
    }

    @Test
    fun stageThreeGapsMatchExactly() {
        val gaps = listOf(
            "Спорт" to "sport_goods",
            "Дети" to "kids",
            "Здоровье" to "medicine",
            "Транспорт" to "public_transport",
            "Авто" to "auto",
            "Автомобиль" to "auto",
            "Электроника и бытовая техника" to "electronics_appliances",
            "Красота" to "beauty_general",
            "Салоны красоты" to "beauty",
            "Парикмахерские" to "beauty",
        )
        for ((name, id) in gaps) assertMatch(name, id, MatchKind.EXACT)
    }

    @Test
    fun autoAndElectronicsStaySeparateFromNeighbours() {
        val ids = listOf("Авто", "АЗС", "Автоуслуги", "Автозапчасти").map { CategoryNormalizer.normalize(it).category?.id }
        assertEquals(listOf("auto", "fuel", "car_services", "car_parts"), ids)
        val electronics = listOf("Электроника и бытовая техника", "Электроника", "Бытовая техника")
            .map { CategoryNormalizer.normalize(it).category?.id }
        assertEquals(listOf("electronics_appliances", "electronics", "home_appliances"), electronics)
    }

    @Test
    fun combinedCategoriesStayUnknown() {
        assertEquals("Красота и здоровье", assertUnknown("Красота и здоровье").displayName)
        assertEquals("Аптеки и оптика", assertUnknown("Аптеки и оптика").displayName)
    }

    @Test
    fun tutuHotelsIsUnknown() {
        val normalized = assertUnknown("Туту Отели")
        assertEquals("Туту Отели", normalized.displayName)
    }

    @Test
    fun yoAndUpperCaseStillMatchExactly() {
        val normalized = CategoryNormalizer.normalize("ВСЕ ДЛЯ ДОМА")
        assertEquals("home_goods", normalized.category?.id)
        assertEquals(MatchKind.EXACT, normalized.match)
        assertEquals("Товары для дома", normalized.displayName)
        assertEquals("ВСЕ ДЛЯ ДОМА", normalized.recognizedName)
        assertEquals("все для дома", normalized.key)
    }

    @Test
    fun baseRateMatchesExactly() {
        assertMatch("Все покупки", CategoryDictionary.BASE_RATE_ID, MatchKind.EXACT)
        assertMatch("На всё", CategoryDictionary.BASE_RATE_ID, MatchKind.EXACT)
    }

    // --- tolerant matches ---

    @Test
    fun ocrErrorsMatchTolerantly() {
        assertMatch("ИсКкусство", "art", MatchKind.TOLERANT)
        assertMatch("Медицинскне клиники", "medicine", MatchKind.TOLERANT)
        assertMatch("Все покупкки", CategoryDictionary.BASE_RATE_ID, MatchKind.TOLERANT)
    }

    @Test
    fun allowanceByLetterCount() {
        assertEquals(0, CategoryNormalizer.allowance(1))
        assertEquals(0, CategoryNormalizer.allowance(CategoryNormalizer.TOLERANCE_SHORT_MAX_LETTERS))
        assertEquals(1, CategoryNormalizer.allowance(CategoryNormalizer.TOLERANCE_SHORT_MAX_LETTERS + 1))
        assertEquals(1, CategoryNormalizer.allowance(CategoryNormalizer.TOLERANCE_MEDIUM_MAX_LETTERS))
        assertEquals(2, CategoryNormalizer.allowance(CategoryNormalizer.TOLERANCE_MEDIUM_MAX_LETTERS + 1))
        assertEquals(2, CategoryNormalizer.allowance(40))
    }

    @Test
    fun fiveLettersRejectOneError() {
        // "такси" has 5 letters.
        assertEquals(1, editDistance("таксн", "такси"))
        assertUnknown("Таксн")
    }

    @Test
    fun sixLettersAcceptOneErrorAndRejectTwo() {
        // "музыка" has 6 letters.
        assertEquals(1, editDistance("музыкя", "музыка"))
        assertMatch("Музыкя", "music", MatchKind.TOLERANT)
        assertEquals(2, editDistance("музнкя", "музыка"))
        assertUnknown("Музнкя")
    }

    @Test
    fun elevenLettersAcceptOneErrorAndRejectTwo() {
        // "электроника" has 11 letters.
        assertEquals(1, editDistance("злектроника", "электроника"))
        assertMatch("Злектроника", "electronics", MatchKind.TOLERANT)
        assertEquals(2, editDistance("злектроннка", "электроника"))
        assertUnknown("Злектроннка")
    }

    @Test
    fun twelveLettersAcceptTwoErrorsAndRejectThree() {
        // "автозапчасти" has 12 letters.
        assertEquals(2, editDistance("авгозапчастн", "автозапчасти"))
        assertMatch("Авгозапчастн", "car_parts", MatchKind.TOLERANT)
        assertEquals(3, editDistance("авгозапчвстн", "автозапчасти"))
        assertUnknown("Авгозапчвстн")
    }

    @Test
    fun allowanceUsesTheShorterSide() {
        // "кафе" has 4 letters, so even a long misreading of it gets no allowance.
        assertUnknown("Кафее")
        assertUnknown("Кафеее")
        // One edit from a 5-letter alias: a longer input ("Таксии", 6) or a longer alias ("музыка", 6) would allow it.
        assertUnknown("Таксии")
        assertUnknown("Музык")
    }

    @Test
    fun missingWordIsUnknown() {
        assertUnknown("Связь интернет")
        assertUnknown("Медицинские")
    }

    @Test
    fun reorderedWordsAreUnknown() {
        assertUnknown("Одежды магазины")
        assertUnknown("Техника бытовая")
    }

    @Test
    fun tieBetweenTwoCategoriesIsUnknown() {
        // "сдма" is two edits from both "дома" (home_goods) and "сада" (garden); both are within the
        // allowance of 2 for 13 letters.
        assertEquals(2, editDistance("сдма", "дома"))
        assertEquals(2, editDistance("сдма", "сада"))
        assertUnknown("Товары для сдма")
        // Without the tie the same allowance accepts.
        assertMatch("Товары для ддма", "home_goods", MatchKind.TOLERANT)
    }

    @Test
    fun shortNamesMatchOnlyExactly() {
        assertMatch("АЗС", "fuel", MatchKind.EXACT)
        assertMatch("Кино", "cinema", MatchKind.EXACT)
        assertUnknown("Кмно")
        assertUnknown("АЗЦ")
        assertUnknown("ЖК")
        assertUnknown("Ок")
    }

    @Test
    fun emptyAndPunctuationOnlyNamesAreUnknown() {
        assertEquals("", assertUnknown("").displayName)
        assertEquals(" - ", assertUnknown(" - ").displayName)
    }

    // --- display of unknown names ---

    @Test
    fun caseNoiseIsRepaired() {
        assertEquals("Такси сервис", assertUnknown("ТаКсИ сЕрвис").displayName)
        assertEquals("ЖКХ и ТВ плюс", assertUnknown("ЖКХ и ТВ ПлюС").displayName)
        assertEquals("Кафе и бар", assertUnknown("КАфЕ И Бар").displayName)
    }

    @Test
    fun namesWithoutCaseNoiseStayAsRecognised() {
        assertEquals("Туту Отели", assertUnknown("Туту Отели").displayName)
        assertEquals("ЗОЛОТОЕ ЯБЛОКО", assertUnknown("ЗОЛОТОЕ ЯБЛОКО").displayName)
        assertEquals("сервис такси", assertUnknown("сервис такси").displayName)
    }

    @Test
    fun repairUsesOnlyLetters() {
        assertEquals("Ж/Д сервис", CategoryNormalizer.repairDisplay("Ж/Д сЕрвис"))
        assertEquals("«Такси» 24", CategoryNormalizer.repairDisplay("«ТаКси» 24"))
        assertEquals("Абвгд еж", CategoryNormalizer.repairDisplay("АБВГД еЖ"))
    }

    // --- Latin look-alike folding ---

    @Test
    fun lookAlikeInKnownNameMatchesExactly() {
        val normalized = CategoryNormalizer.normalize("Такcи")
        assertEquals("taxi", normalized.category?.id)
        assertEquals(MatchKind.EXACT, normalized.match)
        assertEquals("такси", normalized.key)
        assertEquals("Такcи", normalized.recognizedName)
    }

    @Test
    fun displayRepairFoldsEveryLookAlikePreservingCase() {
        for ((latin, cyrillic) in CategoryKeyTest.LOOK_ALIKE_PAIRS) {
            assertEquals("ж${cyrillic}ж", CategoryNormalizer.repairDisplay("ж${latin}ж"), "lower $latin")
            assertEquals(
                "Ж${cyrillic.uppercaseChar()}Ж",
                CategoryNormalizer.repairDisplay("Ж${latin.uppercaseChar()}Ж"),
                "upper $latin",
            )
        }
    }

    @Test
    fun unknownNameWithLookAlikeShowsCyrillicDisplay() {
        assertEquals("Супер бар", assertUnknown("Сyпер бар").displayName)
        assertEquals("СУПЕР бар", assertUnknown("CУПEР бар").displayName)
    }

    @Test
    fun lookAlikeRepairRunsBeforeCaseNoiseRepair() {
        assertEquals("Супер бар", assertUnknown("СyПер бар").displayName)
    }

    @Test
    fun allLatinNamesKeepTheirDisplay() {
        val dutyFree = CategoryNormalizer.normalize("Duty Free")
        assertEquals("duty free", dutyFree.key)
        assertEquals("Duty Free", dutyFree.displayName)
        val tutu = assertUnknown("tutu")
        assertEquals("tutu", tutu.key)
        assertEquals("tutu", tutu.displayName)
    }

    @Test
    fun mixedNameFoldsOnlyTheCyrillicWord() {
        val normalized = assertUnknown("Кaфe tutu")
        assertEquals("кафе tutu", normalized.key)
        assertEquals("Кафе tutu", normalized.displayName)
    }

    @Test
    fun digitAndLatinWordIsNotFoldedInDisplay() {
        assertEquals("Кино 3x 5K", CategoryNormalizer.repairDisplay("Кинo 3x 5K"))
    }
}
