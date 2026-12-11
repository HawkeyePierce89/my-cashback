package ws.karmanov.mycashback.core.importing

import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.category.MatchKind.EXACT
import ws.karmanov.mycashback.core.category.MatchKind.UNKNOWN
import ws.karmanov.mycashback.core.parser.fixtures.Fixtures
import ws.karmanov.mycashback.core.parser.fixtures.toOcrPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The six real fixtures (three screenshots × Apple Vision and PaddleOCR) through the whole import
 * pipeline: the canonical category, rate, selection, base-rate flag and match kind of every entry,
 * and the display name shown on the confirmation screen. Both engines must give the same result,
 * although PaddleOCR reads Cyrillic with case noise.
 */
class RealImportTest {

    private data class Row(
        val categoryId: String?,
        val percent: String,
        val selected: Boolean = true,
        val baseRate: Boolean = false,
        val match: MatchKind = EXACT,
    )

    private fun ImportedEntry.row() = Row(categoryId, percent.value, selected, baseRate, match)

    private fun import(vararg shots: String, engine: String): List<ImportedEntry> =
        CashbackImport.entries(shots.map { Fixtures.realInput(it, engine).toOcrPage() })

    private val rowsDark = listOf(
        Row("telecom", "5"),
        Row("pharmacies", "3"),
        Row("restaurants", "4"),
        Row("medicine", "2"),
        Row("clothes", "3"),
    )
    private val rowsDarkNames = listOf("Связь, интернет и ТВ", "Аптеки", "Кафе и рестораны", "Медицина", "Одежда и обувь")

    private val tiles = listOf(
        Row("taxi", "5"),
        Row("restaurants", "5"),
        Row("medicine", "5"),
        Row("clothes", "5"),
    )
    private val tilesNames = listOf("Такси", "Кафе и рестораны", "Медицина", "Одежда и обувь")

    private val rowsSelectable = listOf(
        Row(CategoryDictionary.BASE_RATE_ID, "1", baseRate = true),
        Row(CategoryDictionary.BASE_RATE_ID, "2", selected = false, baseRate = true),
        Row("air_tickets", "5"),
        Row("art", "25", selected = false),
        Row("medicine", "5"),
        Row("clothes", "5"),
        Row("hotels", "5"),
        Row(null, "20", selected = false, match = UNKNOWN),
        Row("photo_video", "5", selected = false),
        Row("jewelry", "5", selected = false),
    )
    private val rowsSelectableNames = listOf(
        "Всё остальное", "Всё остальное", "Авиабилеты", "Искусство", "Медицина",
        "Одежда и обувь", "Отели", "Туту Отели", "Фото и видео", "Ювелирные изделия",
    )

    private fun assertShot(shot: String, rows: List<Row>, names: List<String>) {
        for (engine in Fixtures.ENGINES) {
            val entries = import(shot, engine = engine)
            assertEquals(rows, entries.map { it.row() }, "$shot.$engine")
            assertEquals(names, entries.map { it.displayName }, "$shot.$engine display names")
        }
    }

    @Test
    fun rowsDarkMapsToCanonicalCategories() = assertShot("rows-dark", rowsDark, rowsDarkNames)

    @Test
    fun tilesTwoColumnsMapToCanonicalCategories() = assertShot("tiles-2col", tiles, tilesNames)

    @Test
    fun rowsSelectableMapsToCanonicalCategories() = assertShot("rows-selectable", rowsSelectable, rowsSelectableNames)

    @Test
    fun theUnknownTutuHotelsKeepsItsOwnKey() {
        for (engine in Fixtures.ENGINES) {
            val unknown = import("rows-selectable", engine = engine).single { it.match == UNKNOWN }
            assertEquals("туту отели", unknown.key, engine)
            assertEquals("Туту Отели", unknown.displayName, engine)
            assertEquals(false, unknown.baseRate, engine)
        }
    }

    @Test
    fun rowsDarkAndTilesAsOneImportKeepBothRatesOfSharedCategoriesInPageOrder() {
        for (engine in Fixtures.ENGINES) {
            val entries = import("rows-dark", "tiles-2col", engine = engine)
            assertEquals(rowsDark + tiles, entries.map { it.row() }, "combined.$engine")
            assertEquals(rowsDarkNames + tilesNames, entries.map { it.displayName }, "combined.$engine display names")
            for ((category, percents) in listOf("restaurants" to listOf("4", "5"), "medicine" to listOf("2", "5"), "clothes" to listOf("3", "5"))) {
                assertEquals(
                    percents,
                    entries.filter { it.categoryId == category }.map { it.percent.value },
                    "combined.$engine: $category",
                )
            }
            assertTrue(entries.all { it.selected }, "combined.$engine: every entry is selected")
        }
    }

    @Test
    fun paddleCaseNoiseResolvesToTheSameCategoriesAndKeepsTheEngineText() {
        val cases = listOf(
            Triple("rows-dark", "КАфЕ И РЕСТОРАНЫ", "restaurants"),
            Triple("rows-selectable", "ОтелИ", "hotels"),
            Triple("tiles-2col", "ТаКсИ", "taxi"),
        )
        for ((shot, recognized, category) in cases) {
            val paddle = import(shot, engine = Fixtures.PADDLE).single { it.recognizedName == recognized }
            val vision = import(shot, engine = Fixtures.VISION).single { it.categoryId == category && it.percent == paddle.percent }
            assertEquals(category, paddle.categoryId, "$shot: $recognized")
            assertEquals(EXACT, paddle.match, "$shot: $recognized")
            assertEquals(vision.displayName, paddle.displayName, "$shot: $recognized")
            assertTrue(vision.recognizedName != paddle.recognizedName, "$shot: the engines read $category differently")
        }
    }
}
