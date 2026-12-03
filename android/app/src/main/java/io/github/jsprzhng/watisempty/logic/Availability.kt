package io.github.jsprzhng.watisempty.logic

import io.github.jsprzhng.watisempty.data.RoomsData
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

// Free/busy logic shared by the map, list and detail screens.
// Plain Kotlin + java.time only (no Android imports), so it is unit-tested on the JVM.

/** All schedule times are Waterloo local time, regardless of the phone's time zone. */
val TORONTO: ZoneId = ZoneId.of("America/Toronto")

/** The app's "day" for free-time purposes (also the Room detail timeline range). */
val DAY_START: LocalTime = LocalTime.of(8, 0)
val DAY_END: LocalTime = LocalTime.of(22, 0)

/** A meeting that happens in a room on a specific date. */
data class Booking(
    val start: LocalTime,
    val end: LocalTime,
    val course: String,
    val component: String,
)

sealed interface RoomStatus {
    val room: String
    val building: String get() = buildingOf(room)

    /**
     * No scheduled class right now.
     * [until] is the start of the next class today, or null if there are no more today.
     * [minutesLeft] counts to [until], or to [DAY_END] when [until] is null (never negative).
     */
    data class Free(override val room: String, val until: LocalTime?, val minutesLeft: Long) : RoomStatus

    /** A class is on. [freeAt] is when the room next has no scheduled class (back-to-back classes are followed). */
    data class Busy(override val room: String, val freeAt: LocalTime, val current: List<Booking>) : RoomStatus
}

/** What kind of day it is across the whole campus. */
sealed interface DayInfo {
    data object ClassesScheduled : DayInfo
    /** A reading week / holiday / closure date from rooms.json. */
    data class Closed(val name: String) : DayInfo
    /** No class anywhere that day (weekend, or outside the term). */
    data class NoClassesScheduled(val weekend: Boolean) : DayInfo
}

fun buildingOf(room: String): String = room.trim().substringBefore(' ')

/** A span of time within one day, [start, end). */
data class TimeRange(val start: LocalTime, val end: LocalTime) {
    val minutes: Long get() = Duration.between(start, end).toMinutes()
}

/** Bookings merged into continuous busy spans (overlapping or back-to-back classes join). */
fun busySpans(bookings: List<Booking>): List<TimeRange> {
    val out = mutableListOf<TimeRange>()
    for (b in bookings.sortedBy { it.start }) {
        val last = out.lastOrNull()
        if (last != null && !b.start.isAfter(last.end)) {
            if (b.end.isAfter(last.end)) out[out.lastIndex] = last.copy(end = b.end)
        } else out += TimeRange(b.start, b.end)
    }
    return out
}

/** Times between [from] and [to] with no scheduled class (the timeline's free gaps). */
fun freeGaps(bookings: List<Booking>, from: LocalTime = DAY_START, to: LocalTime = DAY_END): List<TimeRange> {
    val gaps = mutableListOf<TimeRange>()
    var cursor = from
    for (span in busySpans(bookings)) {
        if (span.start.isAfter(cursor)) gaps += TimeRange(cursor, minOf(span.start, to))
        if (span.end.isAfter(cursor)) cursor = span.end
        if (!cursor.isBefore(to)) break
    }
    if (cursor.isBefore(to)) gaps += TimeRange(cursor, to)
    return gaps.filter { it.start.isBefore(it.end) }
}

/** Monday..Sunday of the week containing [date] (the Room detail day picker's range). */
fun weekOf(date: LocalDate): List<LocalDate> {
    val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
    return List(7) { monday.plusDays(it.toLong()) }
}

/** Per-building counts for the map colours and badges. */
data class BuildingSummary(val code: String, val free: Int, val busy: Int) {
    val hasFreeRoom: Boolean get() = free > 0
}

/** Counts free/busy rooms per building code. Buildings with no rooms in the data are absent. */
fun summarizeBuildings(statuses: List<RoomStatus>): Map<String, BuildingSummary> =
    statuses.groupBy { it.building }.mapValues { (code, list) ->
        val free = list.count { it is RoomStatus.Free }
        BuildingSummary(code, free = free, busy = list.size - free)
    }

/** A building's rooms for the map's bottom sheet: free first (by "free until"), then busy (by "free at"). */
fun roomsInBuilding(statuses: List<RoomStatus>, code: String): Pair<List<RoomStatus.Free>, List<RoomStatus.Busy>> {
    val mine = statuses.filter { it.building == code }
    return mine.filterIsInstance<RoomStatus.Free>().sortedWith(Availability.FREE_ORDER) to
        mine.filterIsInstance<RoomStatus.Busy>().sortedWith(Availability.BUSY_ORDER)
}

class Availability(data: RoomsData) {

    private class ParsedMeeting(
        val days: Set<DayOfWeek>,
        val start: LocalTime,
        val end: LocalTime,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val course: String,
        val component: String,
    )

    private val closed: Map<LocalDate, String> =
        data.closedDates.associate { LocalDate.parse(it.date) to it.name }

    private val meetings: Map<String, List<ParsedMeeting>> = data.rooms.mapValues { (_, list) ->
        list.mapNotNull { m ->
            val days = m.days.mapNotNull(DAY_CODES::get).toSet()
            if (days.isEmpty()) null else ParsedMeeting(
                days = days,
                start = LocalTime.parse(m.start),
                end = LocalTime.parse(m.end),
                startDate = LocalDate.parse(m.startDate),
                endDate = LocalDate.parse(m.endDate),
                course = m.course,
                component = m.component,
            )
        }
    }

    /** Every room in the data, sorted ("MC 2034" before "MC 4020"). */
    val rooms: List<String> = meetings.keys.sortedWith(ROOM_ORDER)

    /** Building codes that have at least one room, sorted. */
    val buildings: List<String> = rooms.map(::buildingOf).distinct().sorted()

    fun closedReason(date: LocalDate): String? = closed[date]

    /** The room's classes on [date], sorted by start time. Empty on closed dates. */
    fun bookings(room: String, date: LocalDate): List<Booking> {
        if (date in closed) return emptyList()
        val dow = date.dayOfWeek
        return (meetings[room] ?: emptyList())
            .filter { dow in it.days && !date.isBefore(it.startDate) && !date.isAfter(it.endDate) }
            .map { Booking(it.start, it.end, it.course, it.component) }
            .distinct()
            .sortedWith(compareBy({ it.start }, { it.end }, { it.course }))
    }

    fun dayInfo(date: LocalDate): DayInfo {
        closed[date]?.let { return DayInfo.Closed(it) }
        val any = rooms.any { bookings(it, date).isNotEmpty() }
        return if (any) DayInfo.ClassesScheduled
        else DayInfo.NoClassesScheduled(weekend = date.dayOfWeek in WEEKEND)
    }

    /** Status of [room] at [now]; [now] is converted to Toronto time first. */
    fun status(room: String, now: ZonedDateTime): RoomStatus {
        val local = now.withZoneSameInstant(TORONTO)
        val date = local.toLocalDate()
        val t = local.toLocalTime().withSecond(0).withNano(0)
        val today = bookings(room, date)

        // A class covers [start, end): ending exactly now = free, starting exactly now = busy.
        val current = today.filter { !t.isBefore(it.start) && t.isBefore(it.end) }
        if (current.isNotEmpty()) {
            var freeAt = current.maxOf { it.end }
            do {
                val next = today.filter { !freeAt.isBefore(it.start) && freeAt.isBefore(it.end) }
                if (next.isNotEmpty()) freeAt = next.maxOf { it.end }
            } while (next.isNotEmpty())
            return RoomStatus.Busy(room, freeAt, current)
        }

        val until = today.filter { !it.start.isBefore(t) }.minOfOrNull { it.start }
        val horizon = until ?: DAY_END
        val minutes = if (t.isBefore(horizon)) Duration.between(t, horizon).toMinutes() else 0L
        return RoomStatus.Free(room, until, minutes)
    }

    fun statuses(now: ZonedDateTime, rooms: Collection<String> = this.rooms): List<RoomStatus> =
        rooms.map { status(it, now) }

    companion object {
        private val DAY_CODES = mapOf(
            "Mo" to DayOfWeek.MONDAY, "Tu" to DayOfWeek.TUESDAY, "We" to DayOfWeek.WEDNESDAY,
            "Th" to DayOfWeek.THURSDAY, "Fr" to DayOfWeek.FRIDAY, "Sa" to DayOfWeek.SATURDAY,
            "Su" to DayOfWeek.SUNDAY,
        )
        private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

        /** Building, then room number compared naturally (so "MC 1056" < "MC 2017" < "MC 4020"). */
        val ROOM_ORDER: Comparator<String> = compareBy<String>({ buildingOf(it) })
            .thenBy { it.substringAfter(' ').takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE }
            .thenBy { it }

        /** Free rooms first, longest "no scheduled class" first ("rest of the day" on top). */
        val FREE_ORDER: Comparator<RoomStatus.Free> =
            compareBy<RoomStatus.Free> { it.until != null }
                .thenByDescending { it.minutesLeft }
                .thenComparing({ it.room }, ROOM_ORDER)

        /** Busy rooms, soonest free first. */
        val BUSY_ORDER: Comparator<RoomStatus.Busy> =
            compareBy<RoomStatus.Busy> { it.freeAt }.thenComparing({ it.room }, ROOM_ORDER)
    }
}
