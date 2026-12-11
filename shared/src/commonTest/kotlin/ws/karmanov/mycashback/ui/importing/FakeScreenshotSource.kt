package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import ws.karmanov.mycashback.core.parser.OcrPage

/** A screenshot handle of the [FakeScreenshotSource]: recognised as [page] unless the test says otherwise. */
class FakeScreenshot(val name: String, val page: OcrPage = blankPage()) : Screenshot {
    override fun toString(): String = "FakeScreenshot($name)"
}

/** A page with no lines, as a screenshot without text gives. */
fun blankPage(): OcrPage = OcrPage(imageWidth = 1080, imageHeight = 2400, lines = emptyList())

/** One screenshot per page of [pages], named after its position. */
fun screenshotsOf(pages: List<OcrPage>): List<Screenshot> = pages.mapIndexed { i, page -> FakeScreenshot("page-$i", page) }

/**
 * A [ScreenshotSource] the test scripts:
 *
 * - each pick takes the next queued answer ([queuePick], [queuePickFailure]), or [defaultPick] when
 *   the queue is empty;
 * - each [recognise] answers with what the test set for that screenshot ([answer], [answerFailure]),
 *   or the [FakeScreenshot.page] of the screenshot;
 * - any answer can be held on a [CompletableDeferred] until the test completes it;
 * - [deliver] offers screenshots through a real [ScreenshotInbox].
 *
 * [pickLimits] and [recognised] record the calls.
 */
class FakeScreenshotSource(var defaultPick: PickResult = PickResult.Cancelled) : ScreenshotSource {
    private class Answer<T>(val hold: CompletableDeferred<Unit>?, val produce: () -> T)

    private val picks = ArrayDeque<Answer<PickResult>>()
    private val recognitions = mutableMapOf<Screenshot, Answer<RecognitionResult>>()
    private val inbox = ScreenshotInbox()

    /** The limit of every pick, in call order. */
    val pickLimits: MutableList<Int> = mutableListOf()

    /** Every screenshot [recognise] was called with, in call order (also calls still held). */
    val recognised: MutableList<Screenshot> = mutableListOf()

    /** Picks so far. */
    val picksMade: Int get() = pickLimits.size

    /** The next pick returns [result], once [hold] (when given) completes. */
    fun queuePick(result: PickResult, hold: CompletableDeferred<Unit>? = null) {
        picks.addLast(Answer(hold) { result })
    }

    /** The next pick throws [failure]. */
    fun queuePickFailure(failure: Exception) {
        picks.addLast(Answer(null) { throw failure })
    }

    /** Recognising [screenshot] returns [result], once [hold] (when given) completes. */
    fun answer(screenshot: Screenshot, result: RecognitionResult, hold: CompletableDeferred<Unit>? = null) {
        recognitions[screenshot] = Answer(hold) { result }
    }

    /** Recognising [screenshot] waits for [hold] and then returns its page. */
    fun hold(screenshot: FakeScreenshot, hold: CompletableDeferred<Unit>) = answer(screenshot, RecognitionResult.Page(screenshot.page), hold)

    /** Recognising [screenshot] throws [failure]. */
    fun answerFailure(screenshot: Screenshot, failure: Exception) {
        recognitions[screenshot] = Answer(null) { throw failure }
    }

    override suspend fun pickScreenshots(limit: Int): PickResult {
        pickLimits += limit
        val answer = picks.removeFirstOrNull() ?: return defaultPick
        answer.hold?.await()
        return answer.produce()
    }

    override suspend fun recognise(screenshot: Screenshot): RecognitionResult {
        recognised += screenshot
        val answer = recognitions[screenshot]
            ?: return RecognitionResult.Page((screenshot as FakeScreenshot).page)
        answer.hold?.await()
        return answer.produce()
    }

    override val delivered: Flow<List<Screenshot>> = inbox.delivered

    /** Delivers [screenshots] as one import from outside the app. */
    fun deliver(screenshots: List<Screenshot>) = inbox.offer(screenshots)

    companion object {
        /** A source whose every pick returns one screenshot per page of [pages]. */
        fun ofPages(pages: List<OcrPage>): FakeScreenshotSource = FakeScreenshotSource(PickResult.Picked(screenshotsOf(pages)))
    }
}
