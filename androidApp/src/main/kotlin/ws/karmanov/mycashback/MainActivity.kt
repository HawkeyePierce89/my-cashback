package ws.karmanov.mycashback

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import ws.karmanov.mycashback.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The store belongs to the process, not to this Activity: a recreated Activity reuses it.
        val store = (application as MyCashbackApplication).store
        setContent { App(store) }
    }
}
