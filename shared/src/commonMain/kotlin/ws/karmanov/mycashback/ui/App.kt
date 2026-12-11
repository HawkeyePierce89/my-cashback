package ws.karmanov.mycashback.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import ws.karmanov.mycashback.data.CashbackStore

/** Title shown on the placeholder screen and used as the app's display name. */
const val APP_TITLE: String = "My Cashback"

/**
 * Placeholder root screen: the app title centred on a plain background.
 *
 * It runs one read through [store], which opens the database on the store dispatcher, never on
 * the UI thread. The read proves that the app links against the platform SQLite driver.
 */
@Composable
fun App(store: CashbackStore) {
    LaunchedEffect(store) { warmUpStore(store) }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = APP_TITLE,
            style = TextStyle(color = Color.Black, fontSize = 28.sp),
        )
    }
}

/** The single startup read [App] runs: it opens the database and reads the bank list once. */
internal suspend fun warmUpStore(store: CashbackStore) {
    store.banks().first()
}
