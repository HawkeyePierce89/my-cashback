package ws.karmanov.mycashback

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import ws.karmanov.mycashback.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The app draws behind the system bars; the screens pad for the safe-drawing insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The container belongs to the process, not to this Activity: a recreated Activity reuses it.
        val container = (application as MyCashbackApplication).container
        setContent { App(container) }
    }
}
