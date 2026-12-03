package io.github.jsprzhng.watisempty

import io.github.jsprzhng.watisempty.ui.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {
    @Test
    fun modesResolveAgainstPhoneSetting() {
        // (phone is dark?) -> app is dark?
        assertEquals(listOf(false, true), listOf(false, true).map { ThemeMode.System.isDark(it) })
        assertEquals(listOf(false, false), listOf(false, true).map { ThemeMode.Light.isDark(it) })
        assertEquals(listOf(true, true), listOf(false, true).map { ThemeMode.Dark.isDark(it) })
    }
}
