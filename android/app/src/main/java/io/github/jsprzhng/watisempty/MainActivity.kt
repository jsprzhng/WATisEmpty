package io.github.jsprzhng.watisempty

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.jsprzhng.watisempty.data.ClosedDate
import io.github.jsprzhng.watisempty.data.LoadedRooms
import io.github.jsprzhng.watisempty.data.RoomsData
import io.github.jsprzhng.watisempty.data.RoomsRepository
import io.github.jsprzhng.watisempty.ui.theme.WATisEMPTYTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WATisEMPTYTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    RoomsScreen(Modifier.padding(innerPadding))
                }
            }
        }
    }
}

private sealed interface LoadState {
    data object Loading : LoadState
    data class Loaded(val rooms: LoadedRooms) : LoadState
    data class Failed(val message: String) : LoadState
}

@Composable
fun RoomsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by produceState<LoadState>(LoadState.Loading) {
        value = withContext(Dispatchers.IO) {
            try {
                LoadState.Loaded(RoomsRepository.load(context.applicationContext))
            } catch (e: Exception) {
                LoadState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        when (val s = state) {
            LoadState.Loading -> Text("Loading rooms…", Modifier.padding(16.dp))
            is LoadState.Failed -> Text(
                "Couldn't read room data: ${s.message}",
                Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error,
            )
            is LoadState.Loaded -> {
                if (s.rooms.isSample) SampleDataBanner()
                DataSummary(s.rooms.data)
            }
        }
    }
}

@Composable
fun SampleDataBanner() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "Sample data — run the scraper",
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun DataSummary(data: RoomsData) {
    Column(Modifier.padding(16.dp)) {
        Text("Data generated ${formatGeneratedAt(data.generatedAt)}",
            style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(4.dp))
        Text("Term ${data.termCode} · ${data.rooms.size} rooms · " +
                "${data.rooms.values.sumOf { it.size }} scheduled meetings",
            style = MaterialTheme.typography.bodyMedium)
    }
}

/** "Dec 2, 2026, 8:08 PM (3 days ago)" in the phone's time zone; raw text if unparseable. */
fun formatGeneratedAt(iso: String, now: Instant = Instant.now()): String {
    val instant = try { Instant.parse(iso) } catch (e: Exception) { return iso }
    val local = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withZone(ZoneId.systemDefault())
        .format(instant)
    val days = Duration.between(instant, now).toDays()
    val age = when {
        days < 1 -> "today"
        days == 1L -> "1 day ago"
        else -> "$days days ago"
    }
    return "$local ($age)"
}

@Preview(showBackground = true)
@Composable
fun SamplePreview() {
    WATisEMPTYTheme {
        Column {
            SampleDataBanner()
            DataSummary(RoomsData("2000-01-01T00:00:00Z", "0000",
                listOf(ClosedDate("2000-01-03", "FAKE")), emptyMap()))
        }
    }
}
