package io.github.jsprzhng.watisempty.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jsprzhng.watisempty.R
import io.github.jsprzhng.watisempty.logic.Availability
import io.github.jsprzhng.watisempty.logic.Booking
import io.github.jsprzhng.watisempty.logic.DAY_END
import io.github.jsprzhng.watisempty.logic.DAY_START
import io.github.jsprzhng.watisempty.logic.DayInfo
import io.github.jsprzhng.watisempty.logic.RoomStatus
import io.github.jsprzhng.watisempty.logic.TORONTO
import io.github.jsprzhng.watisempty.logic.busySpans
import io.github.jsprzhng.watisempty.logic.freeGaps
import io.github.jsprzhng.watisempty.logic.weekOf
import io.github.jsprzhng.watisempty.ui.theme.BusyGrey
import io.github.jsprzhng.watisempty.ui.theme.FreeGold
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY_LABEL = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val DAY_LONG = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
private val HOUR_LABELS = listOf(8 to "8 AM", 10 to "10", 12 to "12 PM", 14 to "2", 16 to "4",
    18 to "6", 20 to "8", 22 to "10 PM")

/** One room: today's (or another day this week's) timeline 8 AM-10 PM and its bookings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomDetailScreen(
    room: String,
    availability: Availability,
    now: ZonedDateTime,
    onBack: () -> Unit,
) {
    val today = now.withZoneSameInstant(TORONTO).toLocalDate()
    val week = remember(today) { weekOf(today) }
    var dateText by rememberSaveable(room) { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(dateText).takeIf { it in week } ?: today
    val isToday = date == today

    val bookings = remember(room, date, availability) { availability.bookings(room, date) }
    val dayInfo = remember(date, availability) { availability.dayInfo(date) }
    val status = if (isToday) availability.status(room, now) else null

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                title = { Text(room, fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            DayPicker(
                label = (if (isToday) "Today · " else "") + DAY_LABEL.format(date),
                canGoBack = date != week.first(),
                canGoForward = date != week.last(),
                onBack = { dateText = date.minusDays(1).toString() },
                onForward = { dateText = date.plusDays(1).toString() },
            )
            Spacer(Modifier.height(12.dp))

            if (dayInfo !is DayInfo.ClassesScheduled) {
                val day = if (isToday) "today" else "on ${DAY_LONG.format(date)}"
                Message("No classes scheduled $day. Rooms may be locked.", (dayInfo as? DayInfo.Closed)?.name)
                return@Column
            }

            if (status != null) NowCard(status)
            Spacer(Modifier.height(20.dp))

            Text("8 AM – 10 PM", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Timeline(bookings, nowTime = if (isToday) now.withZoneSameInstant(TORONTO).toLocalTime() else null)
            Spacer(Modifier.height(8.dp))
            Legend()

            Spacer(Modifier.height(24.dp))
            Text(if (isToday) "Today's bookings" else "Bookings", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            if (bookings.isEmpty()) {
                Text("No scheduled class in this room ${if (isToday) "today" else "on ${DAY_LONG.format(date)}"}.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp))
            } else {
                bookings.forEachIndexed { i, b ->
                    if (i > 0) HorizontalDivider()
                    BookingRow(b)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DayPicker(label: String, canGoBack: Boolean, canGoForward: Boolean, onBack: () -> Unit, onForward: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = canGoBack) {
            Icon(painterResource(R.drawable.ic_chevron_left), contentDescription = "Previous day")
        }
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton(onClick = onForward, enabled = canGoForward) {
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = "Next day")
        }
    }
}

@Composable
private fun NowCard(status: RoomStatus) {
    val free = status as? RoomStatus.Free
    Surface(
        color = if (free != null) FreeGold.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(if (free != null) FreeGold else BusyGrey)
            Spacer(Modifier.width(12.dp))
            Column {
                when (status) {
                    is RoomStatus.Free -> {
                        Text("No scheduled class now", style = MaterialTheme.typography.titleMedium)
                        Text(freeText(status), style = MaterialTheme.typography.bodyMedium)
                    }
                    is RoomStatus.Busy -> {
                        val c = status.current.first()
                        Text("Class now · ${c.course} ${c.component}", style = MaterialTheme.typography.titleMedium)
                        Text(busyText(status), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/** Horizontal 8 AM-10 PM bar: grey = class, gold = no scheduled class, a line at the current time. */
@Composable
private fun Timeline(bookings: List<Booking>, nowTime: LocalTime?) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val nowColor = MaterialTheme.colorScheme.error
    val spans = remember(bookings) { busySpans(bookings) }
    val gaps = remember(bookings) { freeGaps(bookings) }
    val total = (DAY_END.toSecondOfDay() - DAY_START.toSecondOfDay()).toFloat()
    fun frac(t: LocalTime) = ((t.toSecondOfDay() - DAY_START.toSecondOfDay()) / total).coerceIn(0f, 1f)

    val description = if (spans.isEmpty()) "No scheduled class from 8 AM to 10 PM"
        else "Classes " + spans.joinToString { "${formatTime(it.start)} to ${formatTime(it.end)}" }

    Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
        val barTop = 6.dp.toPx(); val barH = 30.dp.toPx(); val r = CornerRadius(6.dp.toPx())
        drawRoundRect(track, Offset(0f, barTop), Size(size.width, barH), r)
        for (g in gaps) {
            val x0 = frac(g.start) * size.width; val x1 = frac(g.end) * size.width
            drawRoundRect(FreeGold.copy(alpha = 0.85f), Offset(x0, barTop), Size(x1 - x0, barH), r)
        }
        for (s in spans) {
            val x0 = frac(s.start) * size.width; val x1 = frac(s.end) * size.width
            drawRoundRect(BusyGrey, Offset(x0, barTop), Size(maxOf(x1 - x0, 2f), barH), r)
        }
        // Hour ticks every 2 hours with labels.
        for ((h, text) in HOUR_LABELS) {
            val x = frac(LocalTime.of(h, 0)) * size.width
            drawLine(labelStyle.color, Offset(x, barTop + barH), Offset(x, barTop + barH + 4.dp.toPx()), 1.dp.toPx())
            val layout = measurer.measure(text, labelStyle)
            val tx = (x - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(tx, barTop + barH + 6.dp.toPx()))
        }
        if (nowTime != null && !nowTime.isBefore(DAY_START) && nowTime.isBefore(DAY_END)) {
            val x = frac(nowTime) * size.width
            drawLine(nowColor, Offset(x, 0f), Offset(x, barTop + barH + 4.dp.toPx()), 2.5f.dp.toPx())
            drawCircle(nowColor, 4.dp.toPx(), Offset(x, 2.dp.toPx()))
        }
    }
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(FreeGold, "No scheduled class")
        LegendItem(BusyGrey, "Class")
        LegendItem(MaterialTheme.colorScheme.error, "Now")
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(color = color, shape = RoundedCornerShape(3.dp), modifier = Modifier.size(12.dp)) {}
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BookingRow(b: Booking) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${formatTime(b.start)} – ${formatTime(b.end)}", style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f))
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
            Text(b.component, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(b.course, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
