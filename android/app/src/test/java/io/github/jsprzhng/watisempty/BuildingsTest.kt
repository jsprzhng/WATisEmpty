package io.github.jsprzhng.watisempty

import io.github.jsprzhng.watisempty.data.BuildingsRepository
import io.github.jsprzhng.watisempty.logic.RoomStatus
import io.github.jsprzhng.watisempty.logic.roomsInBuilding
import io.github.jsprzhng.watisempty.logic.summarizeBuildings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime

class BuildingsTest {
    private val assets = File("src/main/assets")
    private val all = BuildingsRepository.parse(
        File(assets, BuildingsRepository.GEOJSON_ASSET).readText(),
        File(assets, BuildingsRepository.CODES_ASSET).readText(),
    )
    private val shapes = all.filter { it.hasQuestCode }.associateBy { it.code }

    @Test
    fun outlineBuildingsDontOverlapQuestBuildings() {
        val others = all.filterNot { it.hasQuestCode }
        assertTrue("some campus buildings without classroom data", others.isNotEmpty())
        assertTrue("Student Life Centre is an outline", others.any { it.code == "SLC" })
        // Every map key is unique, so no footprint is drawn twice.
        assertEquals(all.size, all.map { it.key }.toSet().size)
        assertTrue("every Quest code in building_codes.json with a footprint is coloured",
            shapes.keys.containsAll(listOf("MC", "DC", "PSE", "E5", "RCH", "PHY", "STC", "SJ2", "M3")))
    }

    @Test
    fun checkpointBuildingsHaveFootprintsOnCampus() {
        for (code in listOf("MC", "DC", "PSE")) {
            val b = shapes.getValue(code)
            assertTrue("$code has a footprint", b.footprints.isNotEmpty())
            val p = b.labelPoint
            assertTrue("$code label on campus: $p", p.lat in 43.463..43.483 && p.lon in -80.564..-80.532)
            assertTrue("$code label inside its own bounding box",
                b.footprints.any { f -> p.lat in f.outer.minOf { it.lat }..f.outer.maxOf { it.lat } &&
                                         p.lon in f.outer.minOf { it.lon }..f.outer.maxOf { it.lon } })
        }
        assertEquals("William G. Davis Computer Research Centre", shapes.getValue("DC").name)
    }

    @Test
    fun summariesAndBuildingSheetOrder() {
        val statuses = listOf(
            RoomStatus.Free("MC 4020", LocalTime.of(14, 30), 60),
            RoomStatus.Free("MC 2017", null, 300),
            RoomStatus.Busy("MC 1085", LocalTime.of(15, 20), emptyList()),
            RoomStatus.Busy("MC 4041", LocalTime.of(13, 50), emptyList()),
            RoomStatus.Busy("DC 1350", LocalTime.of(13, 20), emptyList()),
        )
        val s = summarizeBuildings(statuses)
        assertEquals(2, s.getValue("MC").free); assertEquals(2, s.getValue("MC").busy)
        assertEquals(false, s.getValue("DC").hasFreeRoom)
        assertEquals(null, s["PSE"])                                   // no data -> outline only

        val (free, busy) = roomsInBuilding(statuses, "MC")
        assertEquals(listOf("MC 2017", "MC 4020"), free.map { it.room })   // rest of day first
        assertEquals(listOf("MC 4041", "MC 1085"), busy.map { it.room })   // soonest free first
    }
}
