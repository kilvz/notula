package id.notula.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import id.notula.app.overlay.OverlayState
import id.notula.app.ui.AppRoot
import id.notula.app.ui.NotulaBackground
import id.notula.app.ui.theme.NotulaTheme

class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        OverlayState.appVisible.value = true
    }

    override fun onResume() {
        super.onResume()
        OverlayState.appVisible.value = true
        // Bahasa perangkat bisa berubah saat aplikasi di latar belakang.
        id.notula.app.core.UiStrings.refreshLocale()
    }

    // onStop, bukan onPause: saat multi-window/dialog izin, activity paused
    // tapi masih terlihat — bubble overlay tidak boleh muncul menutupinya.
    override fun onStop() {
        OverlayState.appVisible.value = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Latar aplikasi selalu gelap: paksa ikon bar sistem terang di semua API.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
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
