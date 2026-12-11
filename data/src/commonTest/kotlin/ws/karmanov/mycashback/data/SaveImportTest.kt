package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.importing.ImportedEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SaveImportTest {
    private val next = YearMonth(2027, 1)

    @Test
    fun anImportStoresItsEntriesInOrder() = runTest {
        val store = testStore()
        val result = store.saveImport(
            " Альфа ", CURRENT, CURRENT,
            listOf(entry("Все покупкки", "1"), entry("ТаКсИ", "5", upTo = true), entry("Лунные прогулки", "4")),
        )
        val bank = assertIs<StoreResult.Ok<Bank>>(result).value
        assertEquals("Альфа", bank.name)
        assertEquals(listOf(bank), store.banks().first())

        val rules = store.rules(bank.id, CURRENT)
        assertEquals(
            listOf(
                StoredRuleSnapshot(rules[0].id, "id:base_rate", "base_rate", "Всё остальное", "Все покупкки", "1", false, true, RuleSource.IMPORT),
                StoredRuleSnapshot(rules[1].id, "id:taxi", "taxi", "Такси", "ТаКсИ", "5", true, false, RuleSource.IMPORT),
                StoredRuleSnapshot(
                    rules[2].id, "key:лунные прогулки", null, "Лунные прогулки", "Лунные прогулки", "4", false, false,
                    RuleSource.IMPORT,
                ),
            ),
            rules,
        )
    }

    @Test
    fun aReImportReplacesImportAndManualRulesOfThatBankAndMonthOnly() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"), entry("Аптеки", "3"))).ok()
        store.saveManualRule("Альфа", CURRENT, CURRENT, CategoryChoice.FreeText("Лунные прогулки"), pct("4"), false).ok()
        store.saveImport("Альфа", next, CURRENT, listOf(entry("Такси", "7"))).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Аптеки", "2"))).ok()

        val again = store.saveImport("АЛЬФА", CURRENT, CURRENT, listOf(entry("Кафе", "10"))).ok()
        assertEquals(alfa, again)

        assertEquals(listOf("Кафе и рестораны" to "10"), store.ruleSummary(alfa.id, CURRENT))
        assertEquals(listOf("Такси" to "7"), store.ruleSummary(alfa.id, next))
        assertEquals(listOf("Аптеки" to "2"), store.ruleSummary(tinkoff.id, CURRENT))
    }

    @Test
    fun anEmptyImportClearsTheBanksMonth() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        store.saveImport("Альфа", next, CURRENT, listOf(entry("Такси", "7"))).ok()

        assertEquals(StoreResult.Ok(alfa), store.saveImport("Альфа", CURRENT, CURRENT, emptyList()))
        assertEquals(emptyList(), store.rules(alfa.id, CURRENT))
        assertEquals(1, store.rules(alfa.id, next).size)
        assertEquals(listOf(alfa), store.banks().first())
    }

    @Test
    fun forDuplicateIdentitiesTheHigherPercentWins() = runTest {
        val store = testStore()
        val bank = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(
                entry("Рестораны", "1.25"),
                entry("Такси", "9.5"),
                entry("Кафе", "1.5"),
                entry("Такси", "10"),
                entry("Аптеки", "10"),
                entry("Аптека", "9.5"),
            ),
        ).ok()

        // Each identity keeps the position of its first entry.
        assertEquals(
            listOf("Кафе и рестораны" to "1.5", "Такси" to "10", "Аптеки" to "10"),
            store.ruleSummary(bank.id, CURRENT),
        )
    }

    @Test
    fun onATieTheFirstEntryWins() = runTest {
        val store = testStore()
        val bank = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(entry("Рестораны", "5", upTo = true), entry("Кафе", "5"), entry("Лунные прогулки", "3"), entry("ЛУННЫЕ прогулки", "3")),
        ).ok()

        val rules = store.rules(bank.id, CURRENT)
        assertEquals(listOf("Рестораны", "Лунные прогулки"), rules.map { it.recognizedName })
        assertEquals(listOf(true, false), rules.map { it.upTo })
    }

    @Test
    fun aKnownIdAndAnUnknownKeySpelledTheSameAreDifferentRules() = runTest {
        val store = testStore()
        val unknownTaxi = entry("taxi", "3").copy(categoryId = null, displayName = "taxi", key = "taxi", match = MatchKind.UNKNOWN)
        val bank = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"), unknownTaxi)).ok()
        assertEquals(listOf("id:taxi", "key:taxi"), store.rules(bank.id, CURRENT).map { it.identity })
    }

    @Test
    fun aFailedImportIsAtomic() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Аптеки", "3"))).ok()
        val before = Snapshot.of(store, alfa, tinkoff)

        val invalid: List<ImportedEntry> = listOf(
            entry("Кафе", "4").copy(displayName = "  "),
            entry("Лунные прогулки", "4").copy(key = " "),
            entry("Такси", "4").copy(categoryId = "no_such_category"),
        )
        for (bad in invalid) {
            // An existing bank: its old rules survive the delete that ran before the invalid entry.
            assertEquals(
                StoreResult.Err(StoreError.InvalidEntry(1)),
                store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Аптеки", "2"), bad)),
            )
            // A new bank is not created.
            assertEquals(
                StoreResult.Err(StoreError.InvalidEntry(2)),
                store.saveImport("Сбер", CURRENT, CURRENT, listOf(entry("Аптеки", "2"), entry("Такси", "1"), bad)),
            )
            assertEquals(before, Snapshot.of(store, alfa, tinkoff))
        }
    }

    @Test
    fun aRejectedMonthChangesNothing() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Аптеки", "3"))).ok()
        val before = Snapshot.of(store, alfa, tinkoff)

        for (month in listOf(YearMonth(2026, 11), YearMonth(2027, 2))) {
            assertEquals(
                StoreResult.Err(StoreError.MonthNotWritable(month, CURRENT)),
                store.saveImport("Альфа", month, CURRENT, listOf(entry("Кафе", "4"))),
            )
            assertEquals(
                StoreResult.Err(StoreError.MonthNotWritable(month, CURRENT)),
                store.saveImport("Сбер", month, CURRENT, listOf(entry("Кафе", "4"))),
            )
        }
        assertEquals(StoreResult.Err(StoreError.EmptyBankName), store.saveImport("  ", CURRENT, CURRENT, listOf(entry("Кафе", "4"))))
        assertEquals(before, Snapshot.of(store, alfa, tinkoff))
    }

    @Test
    fun anImportMovesTheBankToTheFront() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, emptyList()).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, emptyList()).ok()
        assertEquals(listOf(tinkoff, alfa), store.banks().first())

        store.saveImport("альфа", next, CURRENT, listOf(entry("Такси", "5"))).ok()
        assertEquals(listOf(alfa, tinkoff), store.banks().first())
        assertEquals(3L, store.recencyCounterValue())
        assertEquals(3L, store.lastUsed(alfa.id))
    }

    @Test
    fun theBaseRateFlagComesFromTheCategoryIdNotTheEntry() = runTest {
        val store = testStore()
        val alfa = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(entry("Такси", "5").copy(baseRate = true), entry("Все покупки", "1").copy(baseRate = false)),
        ).ok()
        assertEquals(
            listOf("id:taxi" to false, "id:base_rate" to true),
            store.rules(alfa.id, CURRENT).map { it.identity to it.baseRate },
        )
    }

    @Test
    fun everyGivenEntryIsStoredWhetherSelectedOrNot() = runTest {
        // The caller passes only the entries the user confirmed; the store does not read `selected`.
        val store = testStore()
        val alfa = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(entry("Такси", "5"), entry("Аптеки", "3").copy(selected = false)),
        ).ok()
        assertEquals(listOf("Такси" to "5", "Аптеки" to "3"), store.ruleSummary(alfa.id, CURRENT))
    }
}

/** Everything a failed write must leave unchanged, for two banks. */
data class Snapshot(
    val banks: List<Bank>,
    val counter: Long,
    val lastUsed: List<Long>,
    val rules: List<List<StoredRuleSnapshot>>,
) {
    companion object {
        suspend fun of(store: CashbackStore, vararg banks: Bank): Snapshot = Snapshot(
            banks = store.banks().first(),
            counter = store.recencyCounterValue(),
            lastUsed = banks.map { store.lastUsed(it.id) },
            rules = banks.flatMap { bank -> listOf(CURRENT, YearMonth(2027, 1)).map { store.rules(bank.id, it) } },
        )
    }
}

/** The value of a successful result; fails the test otherwise. */
fun <T> StoreResult<T>.ok(): T = assertIs<StoreResult.Ok<T>>(this).value
