package io.github.jsprzhng.watisempty.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jsprzhng.watisempty.R
import io.github.jsprzhng.watisempty.logic.Availability
import io.github.jsprzhng.watisempty.logic.DayInfo
import io.github.jsprzhng.watisempty.logic.RoomStatus
import io.github.jsprzhng.watisempty.ui.theme.BusyGrey
import io.github.jsprzhng.watisempty.ui.theme.FreeGold
import io.github.jsprzhng.watisempty.ui.theme.OnFreeGold

/**
 * List tab: rooms with no scheduled class right now, longest free first, plus a
 * collapsed "Busy now" section. [statuses] and [dayInfo] are recomputed every minute.
 */
@Composable
fun ListScreen(
    availability: Availability,
    statuses: List<RoomStatus>,
    dayInfo: DayInfo,
    onRoomClick: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = remember { ListPrefs(context) }
    var chips by remember { mutableStateOf(prefs.chips) }
    var selected by remember { mutableStateOf(prefs.selected?.takeIf { it in prefs.chips }) }
    var query by rememberSaveable { mutableStateOf("") }
    var busyExpanded by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }

    val needle = query.normalizeRoom()
    val shown = statuses.filter {
        (selected == null || it.building == selected) &&
            (needle.isEmpty() || it.room.normalizeRoom().contains(needle))
    }
    val free = shown.filterIsInstance<RoomStatus.Free>().sortedWith(Availability.FREE_ORDER)
    val busy = shown.filterIsInstance<RoomStatus.Busy>().sortedWith(Availability.BUSY_ORDER)

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BuildingChips(
                chips = chips,
                selected = selected,
                onSelect = { selected = it; prefs.selected = it },
                onEdit = { editing = true },
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search rooms, e.g. MC 4020") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear search") } }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        when {
            dayInfo !is DayInfo.ClassesScheduled -> item {
                Message(
                    title = "No classes scheduled today. Rooms may be locked.",
                    body = (dayInfo as? DayInfo.Closed)?.name,
                )
            }
            shown.isEmpty() -> item {
                Message(
                    title = if (needle.isNotEmpty()) "No rooms match \"$query\"" else "No room data for ${selected ?: "this filter"}",
                    body = if (selected != null) "Try All or another building." else null,
                )
            }
            else -> {
                item {
                    SectionHeader("No scheduled class right now", free.size)
                }
                if (free.isEmpty()) item {
                    Message(
                        title = "Every room ${selected?.let { "in $it " } ?: ""}has a class right now.",
                        body = if (selected != null) "Try another building, or check “Busy now” for what frees up next."
                               else "Check “Busy now” for what frees up next.",
                    )
                }
                items(free, key = { "free-${it.room}" }) { s ->
                    FreeRow(s, onClick = onRoomClick?.let { { it(s.room) } })
                }
                if (busy.isNotEmpty()) {
                    item {
                        BusyHeader(busy.size, busyExpanded) { busyExpanded = !busyExpanded }
                    }
                    if (busyExpanded) items(busy, key = { "busy-${it.room}" }) { s ->
                        BusyRow(s, onClick = onRoomClick?.let { { it(s.room) } })
                    }
                }
            }
        }
    }

    if (editing) {
        EditChipsDialog(
            allBuildings = (availability.buildings + chips).distinct().sorted(),
            current = chips,
            onDismiss = { editing = false },
            onSave = { newChips ->
                chips = newChips; prefs.chips = newChips
                if (selected != null && selected !in newChips) { selected = null; prefs.selected = null }
                editing = false
            },
        )
    }
}

private fun String.normalizeRoom() = filterNot(Char::isWhitespace).lowercase()

@Composable
private fun BuildingChips(chips: List<String>, selected: String?, onSelect: (String?) -> Unit, onEdit: () -> Unit) {
    val colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = FreeGold, selectedLabelColor = OnFreeGold)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(selected = selected == null, onClick = { onSelect(null) },
                label = { Text("All") }, colors = colors)
        }
        items(chips) { code ->
            FilterChip(selected = selected == code, onClick = { onSelect(code) },
                label = { Text(code) }, colors = colors)
        }
        item {
            AssistChip(onClick = onEdit, label = { Text("Edit") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp)) })
        }
    }
}

@Composable
private fun SectionHeader(text: String, count: Int) {
    Text(
        "$text · $count",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
internal fun FreeRow(s: RoomStatus.Free, onClick: (() -> Unit)?) {
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(FreeGold)
            Spacer(Modifier.width(12.dp))
            Text(s.room, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        Text(freeText(s), style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 22.dp))
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { freeFraction(s) },
            color = FreeGold,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            strokeCap = StrokeCap.Round,
            drawStopIndicator = {},
            gapSize = 0.dp,
            modifier = Modifier.fillMaxWidth().padding(start = 22.dp).height(4.dp),
        )
    }
}

@Composable
private fun BusyHeader(count: Int, expanded: Boolean, onToggle: () -> Unit) {
    Column {
        HorizontalDivider(Modifier.padding(top = 12.dp))
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Busy now · $count", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun BusyRow(s: RoomStatus.Busy, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(BusyGrey)
        Spacer(Modifier.width(12.dp))
        Text(s.room, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        Text(busyText(s), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Dot(color: androidx.compose.ui.graphics.Color) {
    Surface(color = color, shape = CircleShape, modifier = Modifier.size(10.dp)) {}
}

@Composable
internal fun Message(title: String, body: String?) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (body != null) {
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EditChipsDialog(
    allBuildings: List<String>,
    current: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    var picked by remember { mutableStateOf(current.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buildings to show as chips") },
        text = {
            Box(Modifier.heightIn(max = 400.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    allBuildings.forEach { code ->
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                .clickable { picked = if (code in picked) picked - code else picked + code },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = code in picked, onCheckedChange = null,
                                modifier = Modifier.padding(8.dp))
                            Text(code, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            // Keep the user's existing order; new picks are added alphabetically at the end.
            TextButton(onClick = {
                onSave(current.filter { it in picked } + (picked - current.toSet()).sorted())
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
