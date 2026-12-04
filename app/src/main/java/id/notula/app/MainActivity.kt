package id.notula.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import id.notula.app.overlay.OverlayState
import id.notula.app.ui.AppRoot
import id.notula.app.ui.NotulaBackground
import id.notula.app.ui.theme.NotulaTheme

class MainActivity : ComponentActivity() {

    override fun onResume() {
        super.onResume()
        OverlayState.appVisible.value = true
    }

    override fun onPause() {
        OverlayState.appVisible.value = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NotulaTheme {
                NotulaBackground {
                    AppRoot(onKeepScreenOn = { keep ->
                        if (keep) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    })
                }
            }
        }
    }
}
