package io.github.jsprzhng.watisempty.ui

import io.github.jsprzhng.watisempty.logic.RoomStatus
import io.github.jsprzhng.watisempty.logic.TORONTO
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val GENERATED = DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a", Locale.US).withZone(TORONTO)

/** "2:30 PM" */
fun formatTime(t: LocalTime): String = TIME.format(t)

fun freeText(s: RoomStatus.Free): String =
    s.until?.let { "Free until ${formatTime(it)}" } ?: "Free for the rest of the day"

fun busyText(s: RoomStatus.Busy): String = "Free at ${formatTime(s.freeAt)}"

/** Bar length for "how much free time is left": full at 4 hours or more. */
fun freeFraction(s: RoomStatus.Free): Float = (s.minutesLeft / 240f).coerceIn(0f, 1f)

/** "Dec 2, 2026, 8:17 PM (3 days ago)" in Waterloo time; the raw text if unparseable. */
fun formatGeneratedAt(iso: String, now: Instant = Instant.now()): String {
    val instant = try { Instant.parse(iso) } catch (e: Exception) { return iso }
    val days = Duration.between(instant, now).toDays()
    val age = when {
        days < 1 -> "today"
        days == 1L -> "1 day ago"
        else -> "$days days ago"
    }
    return "${GENERATED.format(instant)} ($age)"
}
