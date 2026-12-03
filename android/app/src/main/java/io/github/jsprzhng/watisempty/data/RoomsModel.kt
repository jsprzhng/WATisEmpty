package io.github.jsprzhng.watisempty.data

// Plain Kotlin model of rooms.json (pipeline/build_rooms.py). No Android imports,
// so the free/busy logic and its unit tests can use it directly.

/** One scheduled meeting in a room. Times are 24h "HH:mm"; dates are ISO, America/Toronto. */
data class Meeting(
    val days: List<String>,      // "Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"
    val start: String,
    val end: String,
    val startDate: String,
    val endDate: String,
    val component: String,
    val course: String,
)

data class ClosedDate(val date: String, val name: String)

data class RoomsData(
    val generatedAt: String,
    val termCode: String,
    val closedDates: List<ClosedDate>,
    val rooms: Map<String, List<Meeting>>,
)

data class LoadedRooms(val data: RoomsData, val isSample: Boolean)
