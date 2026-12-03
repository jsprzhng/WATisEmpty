package io.github.jsprzhng.watisempty.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.location.LocationManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import io.github.jsprzhng.watisempty.R
import io.github.jsprzhng.watisempty.data.BuildingShape
import io.github.jsprzhng.watisempty.data.LatLon
import io.github.jsprzhng.watisempty.logic.BuildingSummary
import io.github.jsprzhng.watisempty.logic.DayInfo
import io.github.jsprzhng.watisempty.logic.RoomStatus
import io.github.jsprzhng.watisempty.logic.roomsInBuilding
import io.github.jsprzhng.watisempty.logic.summarizeBuildings
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.TilesOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File


private val CAMPUS_CENTER = GeoPoint(43.4710, -80.5435)
private val CAMPUS_BOUNDS = BoundingBox(43.4800, -80.5330, 43.4625, -80.5590) // N, E, S, W

/** Map position kept while switching tabs (process lifetime only). */
private object MapCamera { var center: GeoPoint = CAMPUS_CENTER; var zoom = 16.6 }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    buildings: List<BuildingShape>,
    statuses: List<RoomStatus>,
    dayInfo: DayInfo,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    onRoomClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f   // the app theme, not the phone's
    val summaries = remember(statuses) { summarizeBuildings(statuses) }
    val onTap by rememberUpdatedState(onSelect)

    val map = remember { CampusMap(context) { code -> onTap(code) } }

    // MapView lifecycle: resume/pause with the activity, save the camera when leaving the tab.
    val owner = context as? LifecycleOwner
    DisposableEffect(owner, map) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.view.onResume()
                Lifecycle.Event.ON_PAUSE -> map.view.onPause()
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(observer)
        if (owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) map.view.onResume()
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            map.saveCamera()
            map.view.onPause()
            map.view.onDetach()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.any { it }) map.showMyLocation()
        else Toast.makeText(context, "Location permission not granted", Toast.LENGTH_SHORT).show()
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(
            factory = { map.view },
            update = { map.setDark(dark); map.render(buildings, summaries) },
            modifier = Modifier.fillMaxSize(),
        )

        if (dayInfo !is DayInfo.ClassesScheduled) {
            Surface(
                tonalElevation = 3.dp, shadowElevation = 2.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
            ) {
                Text(
                    "No classes scheduled today. Rooms may be locked.",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        SmallFloatingActionButton(
            onClick = {
                if (hasLocationPermission(context)) map.showMyLocation()
                else permissionLauncher.launch(arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) {
            Icon(painterResource(R.drawable.ic_my_location), contentDescription = "My location")
        }
    }

    val shape = selectedKey?.let { key -> buildings.firstOrNull { it.key == key } }
    if (shape != null) {
        ModalBottomSheet(onDismissRequest = { onSelect(null) }) {
            BuildingSheet(shape, statuses, dayInfo, onRoomClick)
        }
    }
}

@Composable
private fun BuildingSheet(
    shape: BuildingShape,
    statuses: List<RoomStatus>,
    dayInfo: DayInfo,
    onRoomClick: (String) -> Unit,
) {
    val code = shape.code
    val name = if (shape.title == shape.name) "" else shape.name
    val (free, busy) = remember(statuses, shape) {
        if (shape.hasQuestCode) roomsInBuilding(statuses, code) else emptyList<RoomStatus.Free>() to emptyList()
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Text(shape.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                if (name.isNotBlank()) Text(name, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    when {
                        free.isEmpty() && busy.isEmpty() -> "No classroom schedule for this building"
                        else -> "${free.size} of ${free.size + busy.size} rooms with no scheduled class"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
            }
        }
        when {
            dayInfo !is DayInfo.ClassesScheduled -> item {
                Message("No classes scheduled today. Rooms may be locked.", (dayInfo as? DayInfo.Closed)?.name)
            }
            free.isEmpty() && busy.isEmpty() -> Unit
            else -> {
                if (free.isEmpty()) item {
                    Message("Every room in $code has a class right now.", "Try another building nearby.")
                }
                items(free, key = { "f-${it.room}" }) { s -> FreeRow(s) { onRoomClick(s.room) } }
                if (busy.isNotEmpty()) {
                    item {
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                        Text("Busy now · ${busy.size}", style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                    }
                    items(busy, key = { "b-${it.room}" }) { s -> BusyRow(s) { onRoomClick(s.room) } }
                }
            }
        }
    }
}

private fun hasLocationPermission(context: Context) =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

/** The osmdroid MapView plus our overlays. Plain View code; Compose drives it via [render]. */
private class CampusMap(private val context: Context, private val onBuildingTap: (String) -> Unit) {
    private val density = context.resources.displayMetrics.density
    private val polygons = LinkedHashMap<String, List<Polygon>>()
    private val labels = LabelOverlay(density)
    private var location: MyLocationNewOverlay? = null

    val view: MapView

    init {
        Configuration.getInstance().apply {
            userAgentValue = "WATisEmpty/1.0 (${context.packageName})"   // required by the OSM tile policy
            osmdroidBasePath = File(context.cacheDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
        view = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)                   // tile.openstreetmap.org, no key
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isHorizontalMapRepetitionEnabled = false
            isVerticalMapRepetitionEnabled = false
            minZoomLevel = 15.0
            maxZoomLevel = 20.0
            setScrollableAreaLimitDouble(CAMPUS_BOUNDS)
            controller.setZoom(MapCamera.zoom)
            controller.setCenter(MapCamera.center)
            overlays.add(labels)
            overlays.add(CopyrightOverlay(context))                   // "© OpenStreetMap contributors"
        }
    }

    private var dark: Boolean? = null

    /** Dark theme shows inverted (dark) map tiles. */
    fun setDark(value: Boolean) {
        if (value == dark) return
        dark = value
        view.overlayManager.tilesOverlay.setColorFilter(if (value) TilesOverlay.INVERT_COLORS else null)
        view.invalidate()
    }

    fun saveCamera() {
        MapCamera.center = view.mapCenter as? GeoPoint ?: GeoPoint(view.mapCenter.latitude, view.mapCenter.longitude)
        MapCamera.zoom = view.zoomLevelDouble
    }

    fun render(shapes: List<BuildingShape>, summaries: Map<String, BuildingSummary>) {
        if (polygons.keys.toList() != shapes.map { it.key }) rebuildPolygons(shapes)
        val byKey = shapes.associateBy { it.key }
        for ((key, polys) in polygons) {
            val shape = byKey.getValue(key)
            val style = styleFor(if (shape.hasQuestCode) summaries[shape.code] else null)
            polys.forEach {
                it.fillPaint.color = style.fill
                it.outlinePaint.color = style.outline
                it.outlinePaint.strokeWidth = style.strokeDp * density
            }
        }
        labels.shapes = shapes
        labels.summaries = summaries
        view.invalidate()
    }

    private fun rebuildPolygons(shapes: List<BuildingShape>) {
        polygons.values.flatten().forEach { view.overlays.remove(it) }
        polygons.clear()
        // Insert below the labels so text stays on top.
        var index = view.overlays.indexOf(labels).coerceAtLeast(0)
        for (shape in shapes) {
            polygons[shape.key] = shape.footprints.map { fp ->
                Polygon(view).apply {
                    points = fp.outer.map(LatLon::toGeo)
                    holes = fp.holes.map { h -> h.map(LatLon::toGeo) }
                    infoWindow = null
                    setOnClickListener { _, _, _ -> onBuildingTap(shape.key); true }
                }.also { view.overlays.add(index++, it) }
            }
        }
    }

    fun showMyLocation() {
        val overlay = location ?: MyLocationNewOverlay(
            GpsMyLocationProvider(context).apply { addLocationSource(LocationManager.NETWORK_PROVIDER) }, view
        ).also { location = it; view.overlays.add(it) }
        overlay.enableMyLocation()
        val here = overlay.myLocation
        if (here != null) centerOn(here)
        else overlay.runOnFirstFix { view.post { overlay.myLocation?.let(::centerOn) } }
    }

    private fun centerOn(p: GeoPoint) {
        if (CAMPUS_BOUNDS.contains(p)) view.controller.animateTo(p, 18.0, 600L)
        else Toast.makeText(context, "You appear to be off campus", Toast.LENGTH_SHORT).show()
    }

    private data class Style(val fill: Int, val outline: Int, val strokeDp: Float)

    private fun styleFor(s: BuildingSummary?): Style = when {
        s == null -> Style(0x00000000, 0xFF757575.toInt(), 2f)                    // no data: outline only
        s.hasFreeRoom -> Style(0xD9FFD54F.toInt(), 0xFFB38600.toInt(), 1.5f)     // gold
        else -> Style(0xCC9E9E9E.toInt(), 0xFF616161.toInt(), 1.5f)              // grey
    }
}

private fun LatLon.toGeo() = GeoPoint(lat, lon)

/** Draws each building's code and a badge with its free-room count. Doesn't take touches. */
private class LabelOverlay(private val density: Float) : Overlay() {
    var shapes: List<BuildingShape> = emptyList()
    var summaries: Map<String, BuildingSummary> = emptyMap()

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textSize = 14 * density; color = 0xFF212121.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val halo = Paint(text).apply {
        style = Paint.Style.STROKE; strokeWidth = 3 * density; color = 0xFFFFFFFF.toInt()
    }
    private val badgeText = Paint(text).apply { textSize = 11 * density }
    private val minorText = Paint(text).apply { textSize = 11 * density; color = 0xFF616161.toInt() }
    private val minorHalo = Paint(halo).apply { textSize = 11 * density; strokeWidth = 2.5f * density }
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pt = Point()
    private val rect = RectF()

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || mapView.zoomLevelDouble < 15.5) return
        val proj = mapView.projection
        val zoomedIn = mapView.zoomLevelDouble >= 17.0
        for (shape in shapes.sortedBy { it.hasQuestCode }) {
            if (!shape.hasQuestCode) {
                if (!zoomedIn || shape.code.isBlank()) continue
                proj.toPixels(GeoPoint(shape.labelPoint.lat, shape.labelPoint.lon), pt)
                val y = pt.y.toFloat() + minorText.textSize / 3
                canvas.drawText(shape.code, pt.x.toFloat(), y, minorHalo)
                canvas.drawText(shape.code, pt.x.toFloat(), y, minorText)
                continue
            }
            proj.toPixels(GeoPoint(shape.labelPoint.lat, shape.labelPoint.lon), pt)
            val x = pt.x.toFloat(); val y = pt.y.toFloat() + text.textSize / 3
            canvas.drawText(shape.code, x, y, halo)
            canvas.drawText(shape.code, x, y, text)

            val s = summaries[shape.code] ?: continue
            val label = s.free.toString()
            val w = maxOf(badgeText.measureText(label) + 10 * density, 18 * density)
            val left = x + text.measureText(shape.code) / 2 + 3 * density
            val top = y - text.textSize - 2 * density
            rect.set(left, top, left + w, top + 18 * density)
            badgeFill.color = if (s.hasFreeRoom) 0xFFFFD54F.toInt() else 0xFFBDBDBD.toInt()
            canvas.drawRoundRect(rect, 9 * density, 9 * density, badgeFill)
            badgeFill.color = 0xFF5D4600.toInt().takeIf { s.hasFreeRoom } ?: 0xFF616161.toInt()
            badgeFill.style = Paint.Style.STROKE; badgeFill.strokeWidth = 1 * density
            canvas.drawRoundRect(rect, 9 * density, 9 * density, badgeFill)
            badgeFill.style = Paint.Style.FILL
            canvas.drawText(label, rect.centerX(), rect.centerY() + badgeText.textSize / 3, badgeText)
        }
    }
}
