package ws.karmanov.mycashback

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ui.App

class MainActivity : ComponentActivity() {
    // Only captures the application context; the database is opened by the screen's first read,
    // on the store dispatcher. No database I/O happens in onCreate.
    private val store: CashbackStore by lazy { createCashbackStore(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { App(store) }
    }
}
