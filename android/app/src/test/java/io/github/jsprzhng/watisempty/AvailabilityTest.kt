package io.github.jsprzhng.watisempty

import io.github.jsprzhng.watisempty.data.ClosedDate
import io.github.jsprzhng.watisempty.data.Meeting
import io.github.jsprzhng.watisempty.data.RoomsData
import io.github.jsprzhng.watisempty.logic.Availability
import io.github.jsprzhng.watisempty.logic.DayInfo
import io.github.jsprzhng.watisempty.logic.RoomStatus
import io.github.jsprzhng.watisempty.logic.TORONTO
import io.github.jsprzhng.watisempty.logic.Booking
import io.github.jsprzhng.watisempty.logic.TimeRange
import io.github.jsprzhng.watisempty.logic.busySpans
import io.github.jsprzhng.watisempty.logic.freeGaps
import io.github.jsprzhng.watisempty.logic.weekOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class AvailabilityTest {

    private fun m(days: String, start: String, end: String, course: String = "TEST 100",
                  comp: String = "LEC", from: String = "2026-09-09", to: String = "2026-12-08") =
        Meeting(days.chunked(2), start, end, from, to, comp, course)

    private val data = RoomsData(
        generatedAt = "2026-12-01T00:00:00Z",
        termCode = "1269",
        closedDates = listOf(ClosedDate("2026-10-12", "Thanksgiving")),
        rooms = mapOf(
            "MC 4020" to listOf(
                m("MoWe", "10:30", "11:20", "MATH 135"),
                m("MoWe", "11:30", "12:20", "MTE 484"),
                m("Mo", "11:20", "11:30", "MATH 135", "TUT"),       // fills the Monday gap
            ),
            "DC 1351" to listOf(m("Tu", "13:30", "14:20", "CHEM 121", "TUT")),
            "RCH 301" to listOf(m("TuTh", "08:30", "09:50", "ME 100", to = "2026-10-20")),
        ),
    )
    private val a = Availability(data)

    // Mon 2026-11-02 .. Sun 2026-11-08 (EST, after the Nov 1 DST change)
    private fun at(date: String, time: String): ZonedDateTime =
        ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), TORONTO)

    private fun free(s: RoomStatus) = s as? RoomStatus.Free ?: error("expected Free, got $s")
    private fun busy(s: RoomStatus) = s as? RoomStatus.Busy ?: error("expected Busy, got $s")

    @Test
    fun classEndingExactlyNow_isFree() {
        val s = free(a.status("MC 4020", at("2026-11-04", "11:20")))   // Wed, 10:30-11:20 just ended
        assertEquals(LocalTime.of(11, 30), s.until)
        assertEquals(10L, s.minutesLeft)
    }

    @Test
    fun classStartingExactlyNow_isBusy() {
        val s = busy(a.status("MC 4020", at("2026-11-04", "10:30")))
        assertEquals(LocalTime.of(11, 20), s.freeAt)
        assertEquals("MATH 135", s.current.single().course)
    }

    @Test
    fun backToBackClasses_freeAtFollowsTheChain() {
        // Mon: 10:30-11:20, 11:20-11:30, 11:30-12:20
        assertEquals(LocalTime.of(12, 20), busy(a.status("MC 4020", at("2026-11-02", "10:45"))).freeAt)
    }

    @Test
    fun dateOutsideMeetingRange_hasNoBookings() {
        // RCH 301 Tue/Thu 08:30 class ends 2026-10-20
        assertTrue(a.bookings("RCH 301", LocalDate.parse("2026-11-03")).isEmpty())
        val s = free(a.status("RCH 301", at("2026-11-03", "09:00")))
        assertEquals(null, s.until)
        // ...but it is booked inside the range
        busy(a.status("RCH 301", at("2026-10-20", "09:00")))
    }

    @Test
    fun closedDate_meansNoClasses() {
        val thanksgiving = LocalDate.parse("2026-10-12")                // a Monday
        assertEquals(DayInfo.Closed("Thanksgiving"), a.dayInfo(thanksgiving))
        assertTrue(a.bookings("MC 4020", thanksgiving).isEmpty())
        free(a.status("MC 4020", at("2026-10-12", "10:45")))
        // The Monday before is a normal day
        busy(a.status("MC 4020", at("2026-10-05", "10:45")))
    }

    @Test
    fun weekend_hasNoClassesScheduled() {
        val saturday = LocalDate.parse("2026-11-07")
        assertEquals(DayInfo.NoClassesScheduled(weekend = true), a.dayInfo(saturday))
        a.rooms.forEach { assertEquals(null, free(a.status(it, at("2026-11-07", "11:00"))).until) }
        assertEquals(DayInfo.ClassesScheduled, a.dayInfo(LocalDate.parse("2026-11-02")))
    }

    @Test
    fun roomWithNoBookingsToday_isFreeForRestOfDay() {
        val s = free(a.status("DC 1351", at("2026-11-02", "13:00")))   // only books Tuesdays
        assertEquals(null, s.until)
        assertEquals(9 * 60L, s.minutesLeft)                              // until 22:00
        assertEquals(0L, free(a.status("DC 1351", at("2026-11-02", "23:15"))).minutesLeft)
    }

    @Test
    fun phoneInAnotherTimeZone_stillUsesTorontoTime() {
        // 15:30 UTC = 10:30 EST; a phone set to Tokyo sees the same instant.
        val tokyo = ZonedDateTime.of(2026, 11, 5, 0, 30, 0, 0, ZoneId.of("Asia/Tokyo"))
        assertEquals(LocalTime.of(11, 20), busy(a.status("MC 4020", tokyo)).freeAt)
    }

    @Test
    fun freeGapsForTimeline() {
        val t = { s: String -> LocalTime.parse(s) }
        // Monday in MC 4020: 10:30-11:20, 11:20-11:30, 11:30-12:20 merge into one busy span.
        val monday = a.bookings("MC 4020", LocalDate.parse("2026-11-02"))
        assertEquals(listOf(TimeRange(t("10:30"), t("12:20"))), busySpans(monday))
        assertEquals(listOf(TimeRange(t("08:00"), t("10:30")), TimeRange(t("12:20"), t("22:00"))),
            freeGaps(monday))
        // No bookings: the whole timeline is free. Class running past the end: clipped.
        assertEquals(listOf(TimeRange(t("08:00"), t("22:00"))), freeGaps(emptyList()))
        val late = listOf(Booking(t("07:30"), t("08:30"), "X", "LEC"), Booking(t("21:30"), t("22:30"), "Y", "LEC"))
        assertEquals(listOf(TimeRange(t("08:30"), t("21:30"))), freeGaps(late))
    }

    @Test
    fun weekOfGivesMondayToSunday() {
        val week = weekOf(LocalDate.parse("2026-11-04"))                // a Wednesday
        assertEquals(LocalDate.parse("2026-11-02"), week.first())
        assertEquals(LocalDate.parse("2026-11-08"), week.last())
        assertEquals(week, weekOf(LocalDate.parse("2026-11-08")))      // Sunday stays in the same week
    }

    @Test
    fun sortOrders() {
        val now = at("2026-11-02", "10:00")
        val free = a.statuses(now).filterIsInstance<RoomStatus.Free>().sortedWith(Availability.FREE_ORDER)
        // DC 1351 and RCH 301 have nothing today (rest of day) -> before MC 4020 (free until 10:30)
        assertEquals(listOf("DC 1351", "RCH 301", "MC 4020"), free.map { it.room })
        assertEquals(listOf("DC", "MC", "RCH"), a.buildings)
        assertEquals(listOf("MC 1056", "MC 2017", "MC 4020"),
            listOf("MC 4020", "MC 2017", "MC 1056").sortedWith(Availability.ROOM_ORDER))
    }
}
