package ws.karmanov.mycashback.ui.app

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The app's only date source. Tests substitute a fake with a date they control. */
fun interface AppClock {
    /** Today's date in the device's time zone. */
    fun today(): LocalDate
}

/** The device clock in the device's current time zone. No other code reads the system clock. */
object SystemAppClock : AppClock {
    override fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())
}
