package dev.nurserylog.app

import android.content.Intent
import dev.nurserylog.app.theme.Appearance

/**
 * Test controls, read from intent extras in debug builds only:
 * `--ez nl-reset true`, `--ez nl-demo true`, `--es nl-appearance light|dark`.
 */
class LaunchHooks(val reset: Boolean = false, val demo: Boolean = false, val appearance: Appearance? = null) {
    companion object {
        fun from(intent: Intent) = if (!BuildConfig.DEBUG) LaunchHooks() else LaunchHooks(
            reset = intent.getBooleanExtra("nl-reset", false),
            demo = intent.getBooleanExtra("nl-demo", false),
            appearance = Appearance.entries.find { it.name.equals(intent.getStringExtra("nl-appearance"), ignoreCase = true) },
        )
    }
}
