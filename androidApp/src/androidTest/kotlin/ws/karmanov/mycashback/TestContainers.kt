package ws.karmanov.mycashback

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Box
import ws.karmanov.mycashback.core.parser.OcrLine
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.data.db.CashbackDatabase
import ws.karmanov.mycashback.ui.app.AppClock
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.importing.PickResult
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.Screenshot
import ws.karmanov.mycashback.ui.importing.ScreenshotSource
import kotlin.test.assertIs

/**
 * A store on a fresh in-memory database (`name = null`), with foreign keys on as in the app. Each
 * call opens its own database, so tests never share data.
 */
fun inMemoryStore(context: Context = InstrumentationRegistry.getInstrumentation().targetContext): CashbackStore =
    createCashbackStore(
        openDriver = {
            AndroidSqliteDriver(
                schema = CashbackDatabase.Schema,
                context = context,
                name = null,
                callback = object : AndroidSqliteDriver.Callback(CashbackDatabase.Schema) {
                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        super.onConfigure(db)
                        db.setForeignKeyConstraintsEnabled(true)
                    }
                },
            )
        },
        dispatcher = Dispatchers.IO,
    )

/** An [AppClock] whose date the test sets and moves. */
class TestClock(var date: LocalDate) : AppClock {
    override fun today(): LocalDate = date
}

/** A screenshot of the [TestScreenshotSource], recognised as [page]. */
class TestScreenshot(val page: OcrPage) : Screenshot

/**
 * A [ScreenshotSource] whose picker always returns one screenshot per page of [pages] at once and
 * recognises each as its page, so the real import session reads the entries and keeps them in
 * [AppContainer.pendingImports] for the confirmation.
 */
class TestScreenshotSource(private val pages: List<OcrPage>) : ScreenshotSource {
    override suspend fun pickScreenshots(limit: Int): PickResult = PickResult.Picked(pages.map(::TestScreenshot))

    override suspend fun recognise(screenshot: Screenshot): RecognitionResult =
        RecognitionResult.Page((screenshot as TestScreenshot).page)

    override val delivered: Flow<List<Screenshot>> = emptyFlow()
}

/** A container on [store] and [clock], with [source] as the screenshot source (none hides the import). */
fun testContainer(store: CashbackStore, clock: AppClock, source: ScreenshotSource? = null): AppContainer =
    AppContainer(store, clock, screenshotSource = source)

/** A 1000 × 2000 px page with one self-contained line per row, 100 px apart, as a screenshot would give. */
fun ocrPage(vararg texts: String): OcrPage =
    OcrPage(
        imageWidth = 1000,
        imageHeight = 2000,
        lines = texts.mapIndexed { row, text ->
            OcrLine(
                text = text,
                box = Box(left = 0.04, top = (100 + row * 100) / 2000.0, right = 0.4, bottom = (130 + row * 100) / 2000.0),
                confidence = 0.99,
                brightness = 0.8,
            )
        },
    )

/** Saves a 5% taxi rule of [bank] for [month], with [current] as the current month. */
fun CashbackStore.saveTaxiRule(bank: String, month: YearMonth, current: YearMonth) = runBlocking {
    val result = saveManualRule(bank, month, current, CategoryChoice.Known("taxi"), Percent.parse("5")!!, upTo = false)
    assertIs<StoreResult.Ok<*>>(result)
}
