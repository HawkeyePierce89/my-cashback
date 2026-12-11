package ws.karmanov.mycashback.core.importing

import ws.karmanov.mycashback.core.category.MatchKind.EXACT
import ws.karmanov.mycashback.core.category.MatchKind.UNKNOWN
import ws.karmanov.mycashback.core.parser.fixtures.Fixtures
import ws.karmanov.mycashback.core.parser.fixtures.RealImportEntry
import ws.karmanov.mycashback.core.parser.fixtures.toOcrPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The six real fixtures (three screenshots × Apple Vision and PaddleOCR) through the whole import
 * pipeline: every entry compared with the expected rows of `real/<shot>.import.json` (the canonical
 * category, or the key of an unknown one, the rate, selection, base-rate flag and match kind), and
 * the display name shown on the confirmation screen. Both engines must give the same result,
 * although PaddleOCR reads Cyrillic with case noise.
 */
class RealImportTest {

    /** An entry in the shape of `real/<shot>.import.json`: the key only for an unknown category. */
    private fun ImportedEntry.row() = RealImportEntry(
        categoryId = categoryId,
        key = if (categoryId == null) key else null,
        percent = percent.value,
        upTo = upTo,
        selected = selected,
        baseRate = baseRate,
        match = match.name,
    )

    private fun import(vararg shots: String, engine: String): List<ImportedEntry> =
        CashbackImport.entries(shots.map { Fixtures.realInput(it, engine).toOcrPage() })

    private val rowsDark = Fixtures.realImport("rows-dark").entries
    private val rowsDarkNames = listOf("Связь, интернет и ТВ", "Аптеки", "Кафе и рестораны", "Медицина", "Одежда и обувь")

    private val tiles = Fixtures.realImport("tiles-2col").entries
    private val tilesNames = listOf("Такси", "Кафе и рестораны", "Медицина", "Одежда и обувь")

    private val rowsSelectable = Fixtures.realImport("rows-selectable").entries
    private val rowsSelectableNames = listOf(
        "Всё остальное", "Всё остальное", "Авиабилеты", "Искусство", "Медицина",
        "Одежда и обувь", "Отели", "Туту Отели", "Фото и видео", "Ювелирные изделия",
    )

    private fun assertShot(shot: String, rows: List<RealImportEntry>, names: List<String>) {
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
