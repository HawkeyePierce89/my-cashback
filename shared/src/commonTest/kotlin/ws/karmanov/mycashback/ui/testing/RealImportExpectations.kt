package ws.karmanov.mycashback.ui.testing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ws.karmanov.mycashback.core.importing.ImportedEntry
import kotlin.test.fail

// The expected import entries of the real screenshots, `core/fixtures/real/<shot>.import.json`
// (docs/parser-input.md), and the comparison RealImportTest in :core makes with them.

/**
 * One expected entry of `<shot>.import.json`. A known category is identified by [categoryId] and
 * has no [key]; an unknown one has no [categoryId] and is identified by its comparison [key].
 * [match] is a `MatchKind` name.
 */
@Serializable
data class ExpectedImportEntry(
    val categoryId: String?,
    val key: String?,
    val percent: String,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
    val match: String,
)

@Serializable
private class ExpectedImport(val entries: List<ExpectedImportEntry>)

private val expectedJson = Json { ignoreUnknownKeys = false }

/** The expected entries of the real screenshot [shot], parsed from the embedded `real/<shot>.import.json`. */
fun realImportExpected(shot: String): List<ExpectedImportEntry> {
    val path = "real/$shot.import.json"
    val text = EmbeddedFixtures.files[path] ?: error("no embedded fixture $path")
    return expectedJson.decodeFromString(ExpectedImport.serializer(), text).entries
}

/** The bytes of the real screenshot [shot], the embedded `core/fixtures/real/<shot>.jpg`. */
fun realScreenshot(shot: String): ByteArray {
    val path = "real/$shot.jpg"
    return EmbeddedFixtures.binaries[path] ?: error("no embedded screenshot $path")
}

/**
 * [this] entry in the shape of `<shot>.import.json`: a known category by its id, an unknown one by
 * its comparison key (`categoryKey` of the recognised name).
 */
fun ImportedEntry.toExpected(): ExpectedImportEntry = ExpectedImportEntry(
    categoryId = categoryId,
    key = if (categoryId == null) key else null,
    percent = percent.value,
    upTo = upTo,
    selected = selected,
    baseRate = baseRate,
    match = match.name,
)

/**
 * Asserts that [entries] are exactly the expected entries of the real screenshot [shot]: every
 * expected entry present, none extra, in order. [where] names the comparison in the failure message.
 */
fun assertMatchesRealImport(shot: String, entries: List<ImportedEntry>, where: String = shot) {
    assertMatchesExpected(realImportExpected(shot), entries, where)
}

/** Asserts that [entries] are exactly [expected], in order; the failure lists both, one entry per line. */
fun assertMatchesExpected(expected: List<ExpectedImportEntry>, entries: List<ImportedEntry>, where: String) {
    val actual = entries.map { it.toExpected() }
    if (actual == expected) return
    val missing = expected.filter { it !in actual }
    val extra = actual.filter { it !in expected }
    fail(
        buildString {
            append("$where: the imported entries differ from the expected ones")
            if (missing.isEmpty() && extra.isEmpty()) append(" (order or count)")
            append("\nmissing: ").append(missing.joinToString())
            append("\nextra: ").append(extra.joinToString())
            append("\nexpected:\n").append(expected.joinToString("\n") { "  $it" })
            append("\nactual:\n").append(actual.joinToString("\n") { "  $it" })
        },
    )
}
