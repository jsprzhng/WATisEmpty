package io.github.jsprzhng.watisempty

import io.github.jsprzhng.watisempty.data.RoomsRepository
import io.github.jsprzhng.watisempty.ui.formatGeneratedAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant

class RoomsDataTest {
    // Unit tests run with the app module as the working directory.
    private val assets = File("src/main/assets")

    @Test
    fun sampleParses() {
        val data = RoomsRepository.parse(File(assets, RoomsRepository.SAMPLE_ASSET).readText())
        assertEquals("0000", data.termCode)
        assertEquals(setOf("TEST 101", "TEST 102", "SAMPLE 1"), data.rooms.keys)
        val m = data.rooms.getValue("TEST 101").first()
        assertEquals(listOf("Mo", "We", "Fr"), m.days)
        assertEquals("09:30", m.start)
        assertEquals("FAKE 100", m.course)
        assertEquals(1, data.closedDates.size)
    }

    @Test
    fun realDataParsesIfPresent() {
        val real = File(assets, RoomsRepository.REAL_ASSET)
        assumeTrue("no real rooms.json (fresh clone)", real.exists())
        val data = RoomsRepository.parse(real.readText())
        assertTrue(data.rooms.isNotEmpty())
        assertTrue(data.rooms.values.flatten().all { it.days.isNotEmpty() && it.start < it.end })
    }

    @Test
    fun generatedAtShowsAge() {
        val now = Instant.parse("2026-12-05T12:00:00Z")
        assertTrue(formatGeneratedAt("2026-12-02T01:08:27Z", now).endsWith("(3 days ago)"))
        assertTrue(formatGeneratedAt("2026-12-05T09:00:00Z", now).endsWith("(today)"))
        assertEquals("not a date", formatGeneratedAt("not a date", now))
    }
}
