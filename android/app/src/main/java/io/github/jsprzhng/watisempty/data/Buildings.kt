package io.github.jsprzhng.watisempty.data

import android.content.Context
import org.json.JSONObject

/** A point in WGS84 degrees. */
data class LatLon(val lat: Double, val lon: Double)

/** One polygon: an outer ring plus optional holes (e.g. a courtyard). */
data class Footprint(val outer: List<LatLon>, val holes: List<List<LatLon>>)

/** A Quest building code with its OSM footprints (buildings.geojson + building_codes.json). */
data class BuildingShape(
    val code: String,
    val name: String,
    val footprints: List<Footprint>,
) {
    /** Where to put the label: area-weighted centroid of the largest outer ring. */
    val labelPoint: LatLon by lazy { centroid(footprints.maxBy { ringArea(it.outer) }.outer) }
}

object BuildingsRepository {
    const val GEOJSON_ASSET = "buildings.geojson"
    const val CODES_ASSET = "building_codes.json"

    /** Reads both assets. Call off the main thread. */
    fun load(context: Context): List<BuildingShape> {
        fun read(name: String) = context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
        return parse(read(GEOJSON_ASSET), read(CODES_ASSET))
    }

    /** Joins the code mapping to the footprints; codes whose OSM ids are all missing are dropped. */
    fun parse(geojson: String, codesJson: String): List<BuildingShape> {
        val features = JSONObject(geojson).getJSONArray("features")
        val byId = HashMap<String, List<Footprint>>(features.length())
        for (i in 0 until features.length()) {
            val f = features.getJSONObject(i)
            val geom = f.getJSONObject("geometry")
            val polys = when (geom.getString("type")) {
                "MultiPolygon" -> geom.getJSONArray("coordinates").let { a -> List(a.length()) { a.getJSONArray(it) } }
                "Polygon" -> listOf(geom.getJSONArray("coordinates"))
                else -> emptyList()
            }
            byId[f.getString("id")] = polys.map { rings ->
                val all = List(rings.length()) { r ->
                    val ring = rings.getJSONArray(r)
                    List(ring.length()) { p ->
                        val c = ring.getJSONArray(p)
                        LatLon(lat = c.getDouble(1), lon = c.getDouble(0))
                    }
                }
                Footprint(all.first(), all.drop(1))
            }
        }

        val codes = JSONObject(codesJson).getJSONObject("codes")
        return codes.keys().asSequence().mapNotNull { code ->
            val entry = codes.getJSONObject(code)
            val ids = entry.getJSONArray("osm")
            val footprints = (0 until ids.length()).flatMap { byId[ids.getString(it)] ?: emptyList() }
            if (footprints.isEmpty()) null
            else BuildingShape(code, entry.optString("name"), footprints)
        }.sortedBy { it.code }.toList()
    }
}

private fun ringArea(ring: List<LatLon>): Double =
    kotlin.math.abs(ring.zipWithNext { a, b -> a.lon * b.lat - b.lon * a.lat }.sum()) / 2

private fun centroid(ring: List<LatLon>): LatLon {
    var a = 0.0; var cx = 0.0; var cy = 0.0
    for ((p, q) in ring.zipWithNext()) {
        val cross = p.lon * q.lat - q.lon * p.lat
        a += cross; cx += (p.lon + q.lon) * cross; cy += (p.lat + q.lat) * cross
    }
    if (a == 0.0) return LatLon(ring.map { it.lat }.average(), ring.map { it.lon }.average())
    return LatLon(lat = cy / (3 * a), lon = cx / (3 * a))
}
