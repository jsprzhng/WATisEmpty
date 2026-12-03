package io.github.jsprzhng.watisempty

import android.os.Bundle
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.jsprzhng.watisempty.data.LoadedRooms
import io.github.jsprzhng.watisempty.data.RoomsRepository
import io.github.jsprzhng.watisempty.logic.TORONTO
import io.github.jsprzhng.watisempty.ui.ThemePrefs
import io.github.jsprzhng.watisempty.ui.WatIsEmptyApp
import io.github.jsprzhng.watisempty.ui.theme.WATisEMPTYTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

class MainActivity : ComponentActivity() {

    /** Current Waterloo time; updated on every minute boundary and whenever the app comes back. */
    private val now = mutableStateOf(ZonedDateTime.now(TORONTO))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val t = ZonedDateTime.now(TORONTO)
                    now.value = t
                    delay(60_000L - (t.second * 1000L + t.nano / 1_000_000))
                }
            }
        }

        val themePrefs = ThemePrefs(this)
        val themeMode = mutableStateOf(themePrefs.mode)

        setContent {
            val dark = themeMode.value.isDark(isSystemInDarkTheme())
            // Status/navigation bar icons follow the app's theme, not just the phone's.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            WATisEMPTYTheme(darkTheme = dark) {
                val state by produceState<Result<LoadedRooms>?>(null) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { RoomsRepository.load(applicationContext) }
                    }
                }
                val result = state
                when {
                    result == null -> Centered("Loading rooms…")
                    result.isFailure -> Centered("Couldn't read room data: ${result.exceptionOrNull()?.message}")
                    else -> WatIsEmptyApp(
                        loaded = result.getOrThrow(),
                        now = now.value,
                        themeMode = themeMode.value,
                        onThemeChange = { themeMode.value = it; themePrefs.mode = it },
                    )
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun Centered(text: String) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
