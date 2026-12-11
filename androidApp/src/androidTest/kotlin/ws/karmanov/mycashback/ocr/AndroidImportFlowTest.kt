package ws.karmanov.mycashback.ocr

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.TestClock
import ws.karmanov.mycashback.inMemoryStore
import ws.karmanov.mycashback.testContainer
import ws.karmanov.mycashback.ui.App
import ws.karmanov.mycashback.ui.importing.ImportDialogTags
import ws.karmanov.mycashback.ui.importing.ImportTags
import ws.karmanov.mycashback.ui.importing.MAX_SCREENSHOTS
import ws.karmanov.mycashback.ui.importing.PickResult
import ws.karmanov.mycashback.ui.importing.ScreenshotInbox
import ws.karmanov.mycashback.ui.overview.OverviewTags
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFails

/**
 * The screenshot import end to end in the app's UI on Android: the real [AndroidScreenshotSource]
 * with the bundled engine, reading a real screenshot through a content URI, with only the system
 * picker stubbed. Nothing is written to the app's storage on the way.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AndroidImportFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** A picker that returns the given URIs at once and records the limits it was asked for. */
    private class StubPicker(private val shots: List<UriScreenshot>) : ScreenshotPicker {
        val limits = mutableListOf<Int>()

        override suspend fun pick(limit: Int): PickResult {
            limits += limit
            return PickResult.Picked(shots)
        }
    }

    /** Every file under the app's files and cache dirs, relative to them. */
    private fun storedFiles(): Set<String> = listOf(context.filesDir, context.cacheDir).flatMapTo(sortedSetOf()) { dir ->
        dir.walkTopDown().filter(File::isFile).map { "${dir.name}/${it.relativeTo(dir).path}" }.toList()
    }

    @Test
    fun aPickedScreenshotIsRecognisedWithProgressAndConfirmed() {
        // Each open of the screenshot waits, so the progress stays up long enough to be seen.
        val picker = StubPicker(listOf(UriScreenshot(screenshotUri(SHOT, delayMs = 700))))
        val source = AndroidScreenshotSource(picker, bundledEngine(), context.contentResolver, ScreenshotInbox())
        val container = testContainer(inMemoryStore(), TestClock(LocalDate(2026, 12, 11)), source)
        val expected = expectedEntries(SHOT)
        val before = storedFiles()

        runAndroidComposeUiTest<ComponentActivity> {
            setContent { App(container) }
            awaitNode(hasTestTag(OverviewTags.ADD))
            onNodeWithTag(OverviewTags.ADD).performClick()
            awaitNode(hasText(FROM_SCREENSHOTS))
            onNodeWithText(FROM_SCREENSHOTS).performClick()

            awaitNode(hasTestTag(ImportDialogTags.PROGRESS))
            awaitNode(hasText("Распознаём скриншот 1 из 1"))

            awaitNode(hasText(CONFIRMATION))
            awaitGone(hasTestTag(ImportDialogTags.PROGRESS))
            for ((row, entry) in expected.withIndex()) {
                val id = row.toLong()
                onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(ImportTags.check(id)))
                val check = onNodeWithTag(ImportTags.check(id))
                if (entry.selected) check.assertIsOn() else check.assertIsOff()
                onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(ImportTags.percent(id)))
                onNodeWithTag(ImportTags.percent(id)).assert(hasText(entry.percent))
            }
            // The list scrolls to any row it has, so a row after the expected ones does not exist.
            assertFails("no extra row") {
                onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(ImportTags.check(expected.size.toLong())))
            }
        }

        assertEquals(listOf(MAX_SCREENSHOTS), picker.limits)
        assertEquals(before, storedFiles(), "the import writes no file to the app's storage")
    }

    private fun AndroidComposeUiTest<*>.count(matcher: SemanticsMatcher): Int =
        onAllNodes(matcher).fetchSemanticsNodes().size

    private fun AndroidComposeUiTest<*>.awaitNode(matcher: SemanticsMatcher) =
        waitUntil(timeoutMillis = 20_000) { count(matcher) > 0 }

    private fun AndroidComposeUiTest<*>.awaitGone(matcher: SemanticsMatcher) =
        waitUntil(timeoutMillis = 20_000) { count(matcher) == 0 }

    private companion object {
        const val SHOT = "rows-dark"
        const val FROM_SCREENSHOTS = "Из скриншотов"
        const val CONFIRMATION = "Проверьте категории"
    }
}
