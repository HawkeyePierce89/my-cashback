package ws.karmanov.mycashback.ui.testing

import kotlinx.datetime.LocalDate
import ws.karmanov.mycashback.ui.app.AppClock

/** An [AppClock] whose date the test sets and moves. */
class FakeClock(var date: LocalDate) : AppClock {
    override fun today(): LocalDate = date
}
