package dev.nurserylog.app.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit

enum class Appearance { System, Light, Dark }

/** The theme choice in Family, remembered on this device. */
class AppearancePreference(context: Context) {
    private val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val current = mutableStateOf(
        Appearance.entries.find { it.name == preferences.getString("appearance", null) } ?: Appearance.System,
    )

    var value: Appearance
        get() = current.value
        set(value) {
            current.value = value
            preferences.edit { putString("appearance", value.name) }
        }

    val isDark: Boolean
        @Composable get() = when (value) {
            Appearance.System -> isSystemInDarkTheme()
            Appearance.Light -> false
            Appearance.Dark -> true
        }
}
