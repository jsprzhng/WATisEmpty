package io.github.jsprzhng.watisempty.ui

import androidx.compose.foundation.layout.Column

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import io.github.jsprzhng.watisempty.data.BuildingShape
import io.github.jsprzhng.watisempty.data.BuildingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight

import androidx.compose.ui.unit.dp
import io.github.jsprzhng.watisempty.R
import io.github.jsprzhng.watisempty.data.LoadedRooms
import io.github.jsprzhng.watisempty.logic.Availability
import java.time.ZonedDateTime

private enum class Tab(val label: String, val icon: Int) {
    Map("Map", R.drawable.ic_map),
    List("List", R.drawable.ic_list),
}

/** App shell: top bar, sample-data banner, bottom navigation. [now] ticks every minute. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatIsEmptyApp(loaded: LoadedRooms, now: ZonedDateTime) {
    val availability = remember(loaded) { Availability(loaded.data) }
    val statuses = remember(availability, now) { availability.statuses(now) }
    val dayInfo = remember(availability, now.toLocalDate()) { availability.dayInfo(now.toLocalDate()) }
    var tab by rememberSaveable { mutableStateOf(Tab.Map) }
    val context = LocalContext.current
    val buildings by produceState(emptyList<BuildingShape>()) {
        value = withContext(Dispatchers.IO) {
            runCatching { BuildingsRepository.load(context.applicationContext) }.getOrDefault(emptyList())
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = {
                    Column {
                        Text("WATisEmpty", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Data from ${formatGeneratedAt(loaded.data.generatedAt, now.toInstant())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                })
                if (loaded.isSample) SampleDataBanner()
            }
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        val content = Modifier.padding(padding)
        when (tab) {
            Tab.Map -> MapScreen(
                buildings = buildings,
                statuses = statuses,
                dayInfo = dayInfo,
                onRoomClick = null,      // Room detail arrives at checkpoint 3
                modifier = content,
            )
            Tab.List -> ListScreen(
                availability = availability,
                statuses = statuses,
                dayInfo = dayInfo,
                onRoomClick = null,      // Room detail arrives at checkpoint 3
                modifier = content,
            )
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
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            fontWeight = FontWeight.Bold,
        )
    }
}
