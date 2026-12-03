package io.github.jsprzhng.watisempty.ui

import android.content.Context

/** Remembers the List tab's building chips and the selected one between launches. */
class ListPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("list_tab", Context.MODE_PRIVATE)

    var chips: List<String>
        get() = prefs.getString(KEY_CHIPS, null)?.split(',')?.filter { it.isNotBlank() }
            ?.map(::currentCode)?.distinct() ?: DEFAULT_CHIPS
        set(value) = prefs.edit().putString(KEY_CHIPS, value.joinToString(",")).apply()

    /** Selected building code, or null for "All". */
    var selected: String?
        get() = prefs.getString(KEY_SELECTED, null)?.let(::currentCode)
        set(value) = prefs.edit().putString(KEY_SELECTED, value).apply()

    companion object {
        val DEFAULT_CHIPS = listOf("E5", "PSE", "MC", "DC", "RCH", "PHY", "STC")
        private const val KEY_CHIPS = "chips"
        private const val KEY_SELECTED = "selected"

        /** Old building codes saved by earlier versions -> the code Quest uses now. */
        private val RENAMED = mapOf("E7" to "PSE")   // Engineering 7 -> Pearl Sullivan Engineering
        fun currentCode(code: String) = RENAMED[code] ?: code
    }
}
