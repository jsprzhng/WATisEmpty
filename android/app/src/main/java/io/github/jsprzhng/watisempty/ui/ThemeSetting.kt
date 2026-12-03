package io.github.jsprzhng.watisempty.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import io.github.jsprzhng.watisempty.R

/** Light/dark choice. [System] follows the phone's setting. */
enum class ThemeMode(val label: String, val icon: Int) {
    System("System default", R.drawable.ic_brightness_auto),
    Light("Light", R.drawable.ic_light_mode),
    Dark("Dark", R.drawable.ic_dark_mode);

    fun isDark(systemDark: Boolean) = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }
}

/** Remembers the theme choice between launches. */
class ThemePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var mode: ThemeMode
        get() = prefs.getString(KEY, null)?.let { s -> ThemeMode.entries.firstOrNull { it.name == s } }
            ?: ThemeMode.System
        set(value) = prefs.edit().putString(KEY, value.name).apply()

    private companion object { const val KEY = "theme" }
}

/** Top-bar button showing the current mode; opens a menu to pick System / Light / Dark. */
@Composable
fun ThemeMenuButton(mode: ThemeMode, onChange: (ThemeMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(mode.icon), contentDescription = "Theme: ${mode.label}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ThemeMode.entries.forEach { m ->
                DropdownMenuItem(
                    text = { Text(m.label) },
                    leadingIcon = { Icon(painterResource(m.icon), contentDescription = null) },
                    trailingIcon = { RadioButton(selected = m == mode, onClick = null) },
                    onClick = { onChange(m); open = false },
                )
            }
        }
    }
}
