package io.github.jsprzhng.watisempty.data

import android.content.Context
import org.json.JSONObject
import java.io.FileNotFoundException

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

/** Mirrors rooms.json produced by pipeline/build_rooms.py. */
data class RoomsData(
    val generatedAt: String,
    val termCode: String,
    val closedDates: List<ClosedDate>,
    val rooms: Map<String, List<Meeting>>,
)

data class LoadedRooms(val data: RoomsData, val isSample: Boolean)

object RoomsRepository {
    /** Real data, copied in by the scraper. Gitignored, so absent on a fresh clone. */
    const val REAL_ASSET = "rooms.json"
    /** Committed fake data so the app builds and runs without the scraper. */
    const val SAMPLE_ASSET = "rooms.sample.json"

    /** Reads assets/rooms.json if it exists, otherwise assets/rooms.sample.json. Call off the main thread. */
    fun load(context: Context): LoadedRooms {
        val (text, isSample) = try {
            readAsset(context, REAL_ASSET) to false
        } catch (e: FileNotFoundException) {
            readAsset(context, SAMPLE_ASSET) to true
        }
        return LoadedRooms(parse(text), isSample)
    }

    private fun readAsset(context: Context, name: String): String =
        context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

    fun parse(json: String): RoomsData {
        val root = JSONObject(json)

        val closed = root.getJSONArray("closedDates").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ClosedDate(o.getString("date"), o.optString("name"))
            }
        }

        val roomsObj = root.getJSONObject("rooms")
        val rooms = buildMap {
            for (room in roomsObj.keys()) {
                val arr = roomsObj.getJSONArray(room)
                put(room, List(arr.length()) { i ->
                    val m = arr.getJSONObject(i)
                    val days = m.getJSONArray("days")
                    Meeting(
                        days = List(days.length()) { d -> days.getString(d) },
                        start = m.getString("start"),
                        end = m.getString("end"),
                        startDate = m.getString("startDate"),
                        endDate = m.getString("endDate"),
                        component = m.optString("component"),
                        course = m.optString("course"),
                    )
                })
            }
        }

        return RoomsData(
            generatedAt = root.getString("generatedAt"),
            termCode = root.getString("termCode"),
            closedDates = closed,
            rooms = rooms,
        )
    }
}
