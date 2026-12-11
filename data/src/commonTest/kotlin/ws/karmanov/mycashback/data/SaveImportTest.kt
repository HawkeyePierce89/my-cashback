package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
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
    fun importDuplicatesNamesTheEntriesSaveImportDrops() = runTest {
        val entries = listOf(
            entry("Рестораны", "5", upTo = true), // 0: wins the tie with 1
            entry("Кафе", "5"), // 1
            entry("Такси", "3"), // 2: loses to 4
            null, // 3: an unfinished row
            entry("Такси", "7"), // 4
            ConfirmedEntry(CategoryChoice.FreeText("  "), null, pct("9"), false), // 5: cannot be stored
            ConfirmedEntry(CategoryChoice.FreeText("taxi"), "taxi", pct("1"), false), // 6: a different identity
            entry("Лунные прогулки", "2"), // 7: loses to 8
            entry("ЛУННЫЕ  прогулки", "2.5"), // 8
        )
        assertEquals(mapOf(1 to 0, 2 to 4, 7 to 8), importDuplicates(entries))
        assertEquals(emptyMap(), importDuplicates(listOf(entry("Такси", "3"), entry("Аптеки", "3"))))

        // It agrees with what a save keeps.
        val store = testStore()
        val bank = store.saveImport("Альфа", CURRENT, CURRENT, entries.filterNotNull().filterNot { it.percent == pct("9") }).ok()
        assertEquals(
            listOf("Кафе и рестораны" to "5", "Такси" to "7", "taxi" to "1", "ЛУННЫЕ прогулки" to "2.5"),
            store.ruleSummary(bank.id, CURRENT),
        )
    }

    @Test
    fun aKnownIdAndAnUnknownKeySpelledTheSameAreDifferentRules() = runTest {
        val store = testStore()
        val unknownTaxi = ConfirmedEntry(CategoryChoice.FreeText("taxi"), "taxi", pct("3"), false)
        val bank = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"), unknownTaxi)).ok()
        assertEquals(listOf("id:taxi", "key:taxi"), store.rules(bank.id, CURRENT).map { it.identity })
    }

    @Test
    fun aFailedImportIsAtomic() = runTest {
        val store = testStore()
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        val tinkoff = store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Аптеки", "3"))).ok()
        val before = Snapshot.of(store, alfa, tinkoff)

        val invalid: List<ConfirmedEntry> = listOf(
            entry("Кафе", "4").copy(category = CategoryChoice.FreeText("  ")),
            entry("Лунные прогулки", "4").copy(category = CategoryChoice.FreeText(" !?. ")),
            entry("Такси", "4").copy(category = CategoryChoice.Known("no_such_category")),
            ConfirmedEntry(CategoryChoice.FreeText(""), recognizedName = null, pct("4"), upTo = false),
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
    fun theBaseRateFlagComesFromTheResolvedCategory() = runTest {
        val store = testStore()
        val alfa = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(
                ConfirmedEntry(CategoryChoice.Known("taxi"), "Все покупки", pct("5"), false),
                ConfirmedEntry(CategoryChoice.FreeText("все покупки"), "Такси", pct("1"), false),
            ),
        ).ok()
        assertEquals(
            listOf("id:taxi" to false, "id:base_rate" to true),
            store.rules(alfa.id, CURRENT).map { it.identity to it.baseRate },
        )
    }

    @Test
    fun anEditedUnknownCategoryTakesItsKeyFromTheEditedTextAndKeepsTheRecognisedName() = runTest {
        val store = testStore()
        val edited = ConfirmedEntry(CategoryChoice.FreeText("  Лунные   походы "), "Лунные прогулки", pct("4"), false)
        val bank = store.saveImport("Альфа", CURRENT, CURRENT, listOf(edited)).ok()

        val rule = store.rules(bank.id, CURRENT).single()
        assertEquals(
            StoredRuleSnapshot(rule.id, "key:лунные походы", null, "Лунные походы", "Лунные прогулки", "4", false, false, RuleSource.IMPORT),
            rule,
        )
        // The edited row and an untouched row with the recognised name are different categories.
        store.saveImport("Альфа", CURRENT, CURRENT, listOf(edited, entry("Лунные прогулки", "3"))).ok()
        assertEquals(
            listOf("key:лунные походы", "key:лунные прогулки"),
            store.rules(bank.id, CURRENT).map { it.identity },
        )
    }

    @Test
    fun aKnownCategoryChosenInsteadOfTheRecognisedOneKeepsTheRecognisedName() = runTest {
        val store = testStore()
        val bank = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(ConfirmedEntry(CategoryChoice.Known("pharmacies"), "Лунные прогулки", pct("3"), upTo = true)),
        ).ok()
        val rule = store.rules(bank.id, CURRENT).single()
        assertEquals(
            StoredRuleSnapshot(rule.id, "id:pharmacies", "pharmacies", "Аптеки", "Лунные прогулки", "3", true, false, RuleSource.IMPORT),
            rule,
        )
    }

    @Test
    fun aHandAddedRowHasNoRecognisedName() = runTest {
        val store = testStore()
        val bank = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(
                entry("Такси", "5"),
                ConfirmedEntry(CategoryChoice.Known("pharmacies"), recognizedName = null, pct("3"), upTo = false),
                ConfirmedEntry(CategoryChoice.FreeText("Лунные прогулки"), recognizedName = null, pct("2"), upTo = false),
            ),
        ).ok()
        assertEquals(
            listOf(
                Triple("Такси", "Такси", RuleSource.IMPORT),
                Triple("Аптеки", null, RuleSource.IMPORT),
                Triple("Лунные прогулки", null, RuleSource.IMPORT),
            ),
            store.rules(bank.id, CURRENT).map { Triple(it.displayName, it.recognizedName, it.source) },
        )
    }

    @Test
    fun freeTextThatResolvesToAKnownCategoryGetsThatCategory() = runTest {
        val store = testStore()
        val bank = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(
                // An exact alias and a misspelled name.
                ConfirmedEntry(CategoryChoice.FreeText("аптека"), "Лунные прогулки", pct("3"), false),
                ConfirmedEntry(CategoryChoice.FreeText("Медицинскне клиники"), "Такси", pct("5"), false),
            ),
        ).ok()
        val rules = store.rules(bank.id, CURRENT)
        assertEquals(
            listOf(
                StoredRuleSnapshot(rules[0].id, "id:pharmacies", "pharmacies", "Аптеки", "Лунные прогулки", "3", false, false, RuleSource.IMPORT),
                StoredRuleSnapshot(rules[1].id, "id:medicine", "medicine", "Медицина", "Такси", "5", false, false, RuleSource.IMPORT),
            ),
            rules,
        )
        // The store and the category picker agree on the identity.
        val resolved = assertIs<CategoryResolution.Known>(CategoryCatalog.resolve("Медицинскне клиники"))
        assertEquals("medicine", resolved.category.id)
    }

    @Test
    fun freeTextAndAKnownIdOfTheSameCategoryCollapse() = runTest {
        val store = testStore()
        val bank = store.saveImport(
            "Альфа", CURRENT, CURRENT,
            listOf(
                ConfirmedEntry(CategoryChoice.Known("taxi"), "Такси", pct("5"), false),
                ConfirmedEntry(CategoryChoice.FreeText("такси"), null, pct("7"), false),
            ),
        ).ok()
        assertEquals(listOf("Такси" to "7"), store.ruleSummary(bank.id, CURRENT))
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
