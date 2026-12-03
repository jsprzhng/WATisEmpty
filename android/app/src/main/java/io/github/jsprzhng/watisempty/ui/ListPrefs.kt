package io.github.jsprzhng.watisempty.ui

import android.content.Context

/** Remembers the List tab's building chips and the selected one between launches. */
class ListPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("list_tab", Context.MODE_PRIVATE)

    var chips: List<String>
        get() = prefs.getString(KEY_CHIPS, null)?.split(',')?.filter { it.isNotBlank() } ?: DEFAULT_CHIPS
        set(value) = prefs.edit().putString(KEY_CHIPS, value.joinToString(",")).apply()

    /** Selected building code, or null for "All". */
    var selected: String?
        get() = prefs.getString(KEY_SELECTED, null)
        set(value) = prefs.edit().putString(KEY_SELECTED, value).apply()

    companion object {
        val DEFAULT_CHIPS = listOf("E5", "E7", "MC", "DC", "RCH", "PHY", "STC")
        private const val KEY_CHIPS = "chips"
        private const val KEY_SELECTED = "selected"
    }
}
