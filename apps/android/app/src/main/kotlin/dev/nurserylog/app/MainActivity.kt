package dev.nurserylog.app

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import dev.nurserylog.app.theme.DarkPalette
import dev.nurserylog.app.theme.LightPalette
import dev.nurserylog.app.theme.NurseryLogTheme
import dev.nurserylog.app.theme.Palette
import dev.nurserylog.app.ui.AppRoot

class MainActivity : ComponentActivity() {
    private val app: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM) keepContentBehindBars()
        app.start(LaunchHooks.from(intent))
        setContent {
            val dark = app.appearance.isDark
            val darkTop = dark || app.nightOnTop
            DisposableEffect(dark, darkTop) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTop },
                    // Before Android 10 the app has to keep text from showing through the three buttons.
                    navigationBarStyle = SystemBarStyle.auto(LightPalette.veil, DarkPalette.veil) { dark },
                )
                window.setBackgroundDrawable((if (dark) DarkPalette else LightPalette).bg.toArgb().toDrawable())
                onDispose {}
            }
            NurseryLogTheme(dark) { AppRoot(app) }
        }
    }

    /**
     * When `recreate()` reuses the window, Android 15 moves the content in from the system bars and ignores
     * `enableEdgeToEdge()`. Only these old flags still prevent it. Android 16 keeps the content where it was.
     */
    @Suppress("DEPRECATION")
    private fun keepContentBehindBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_TODAY) app.openToday()
    }

    override fun onStart() {
        super.onStart()
        app.enterForeground()
    }

    override fun onStop() {
        app.enterBackground()
        super.onStop()
    }

    private val Palette.veil get() = paper.copy(alpha = .9f).toArgb()

    companion object {
        const val OPEN_TODAY = "dev.nurserylog.app.OPEN_TODAY"
    }
}
