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
        val application = application as MyCashbackApplication
        // Registered on every creation, before the Activity starts, so a picker result that arrives
        // after a recreation reaches the pick that is still waiting for it.
        application.pickerBridge.register(this)
        // The container belongs to the process, not to this Activity: a recreated Activity reuses it.
        setContent { App(application.container) }
    }
}
