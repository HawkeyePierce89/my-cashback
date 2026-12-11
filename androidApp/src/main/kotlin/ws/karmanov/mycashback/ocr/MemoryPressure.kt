package ws.karmanov.mycashback.ocr

import android.content.ComponentCallbacks2

/** When the app gives back the memory of the OCR models. */
object MemoryPressure {
    /**
     * Whether a `onTrimMemory(level)` notification should free the model sessions
     * ([PaddleOcrEngine.release]): when the system runs low on memory while the app is in the
     * foreground ([ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW], [ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL]),
     * and at every level from [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND] up, when the app is in the
     * LRU list. Not for [ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE], nor for
     * [ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN]: the user may come straight back to an import.
     */
    @Suppress("DEPRECATION") // The RUNNING_* levels are still delivered to apps targeting API 34 and older devices.
    fun shouldRelease(level: Int): Boolean =
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
}
