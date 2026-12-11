package ws.karmanov.mycashback.ocr

import android.content.ComponentCallbacks2
import kotlin.test.Test
import kotlin.test.assertEquals

@Suppress("DEPRECATION")
class MemoryPressureTest {
    @Test
    fun everyTrimLevelAgainstShouldRelease() {
        val expected = mapOf(
            "TRIM_MEMORY_RUNNING_MODERATE" to (ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE to false),
            "TRIM_MEMORY_RUNNING_LOW" to (ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW to true),
            "TRIM_MEMORY_RUNNING_CRITICAL" to (ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL to true),
            "TRIM_MEMORY_UI_HIDDEN" to (ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN to false),
            "TRIM_MEMORY_BACKGROUND" to (ComponentCallbacks2.TRIM_MEMORY_BACKGROUND to true),
            "TRIM_MEMORY_MODERATE" to (ComponentCallbacks2.TRIM_MEMORY_MODERATE to true),
            "TRIM_MEMORY_COMPLETE" to (ComponentCallbacks2.TRIM_MEMORY_COMPLETE to true),
        )
        for ((name, levelAndRelease) in expected) {
            val (level, release) = levelAndRelease
            assertEquals(release, MemoryPressure.shouldRelease(level), "$name ($level)")
        }
    }

    @Test
    fun theTrimConstantsAreTheDocumentedLevels() {
        // The rule compares levels, so it relies on their order.
        assertEquals(
            listOf(5, 10, 15, 20, 40, 60, 80),
            listOf(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
                ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
                ComponentCallbacks2.TRIM_MEMORY_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            ),
        )
    }
}
