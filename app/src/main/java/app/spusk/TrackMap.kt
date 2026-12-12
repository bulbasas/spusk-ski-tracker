package app.spusk

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.spusk.core.TrackPart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** False: the map under the track is not loaded. The tests look at the track alone this way. */
var mapBackground = true

// The map of OpenFreeMap: OpenStreetMap data, no key and no account.
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

// What is drawn until the map comes, and for ever without the internet.
private const val BLANK =
    """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#1B1F26"}}]}"""

private val bandColors = listOf(VerticalColor, TimeColor, TurnsColor, StopColor)
private val bandNames = listOf("до 30", "30–50", "50–70", "от 70 км/ч")
private val Outline = Color(0xFF101318)

/**
 * The day on the map: runs are coloured by speed, lifts are grey. The map itself comes from the
 * internet; the track is drawn without it too.
 */
@Composable
fun TrackMap(parts: List<TrackPart>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MapBox(parts, Modifier.fillMaxWidth().height(440.dp).clip(RoundedCornerShape(20.dp)))
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            bandNames.forEachIndexed { i, name -> Mark(bandColors[i], name) }
            Mark(Gray, "подъём")
        }
        TableNote("Карта: OpenFreeMap, © OpenMapTiles, данные © OpenStreetMap. Без связи виден только трек.")
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun MapBox(parts: List<TrackPart>, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true) // a texture can have round corners and scrolls with the page
            .logoEnabled(false)
            .compassEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
        MapView(context, options).apply {
            onCreate(null)
            // The page scrolls too: a finger on the map moves the map.
            setOnTouchListener { v, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer) // tells at once what has already happened
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }

    var style by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (mapBackground) style = mapStyle(context) }

    AndroidView({ view }, modifier)

    // The track is drawn at once on an empty background, and again over the map when it has come.
    LaunchedEffect(parts, style) {
        view.getMapAsync { map ->
            val builder = Style.Builder().fromJson(style ?: BLANK)
            fun add(id: String, lines: List<TrackPart>, color: Color, width: Float) {
                if (lines.isEmpty()) return
                builder.withSource(GeoJsonSource(id, geoJson(lines)))
                builder.withLayer(
                    LineLayer(id, id).withProperties(
                        lineColor(color.toArgb()), lineWidth(width), lineCap("round"), lineJoin("round"),
                    )
                )
            }
            val lines = parts.filter { it.places.size > 1 }
            // a dark edge: the colours stay clear on a light map
            add("track-lift-edge", lines.filter { it.band == null }, Outline, 4.5f)
            add("track-edge", lines.filter { it.band != null }, Outline, 7f)
            add("track-lift", lines.filter { it.band == null }, Gray, 2.5f)
            bandColors.forEachIndexed { i, color ->
                add("track-$i", lines.filter { it.band?.let { band -> minOf(band, bandColors.lastIndex) } == i }, color, 4f)
            }
            map.setStyle(builder)
        }
    }
    LaunchedEffect(parts) {
        val bounds = bounds(parts) ?: return@LaunchedEffect
        view.getMapAsync { map ->
            val corner = (12 * view.resources.displayMetrics.density).toInt()
            map.uiSettings.setAttributionMargins(corner, 0, 0, corner) // the logo is off, its place is free
            view.post { runCatching { map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 80)) } }
        }
    }
}

/** The style of the map: the copy kept from the last time at once, a new one for the next time. */
private suspend fun mapStyle(context: Context): String? = withContext(Dispatchers.IO) {
    val kept = File(context.filesDir, "map_style.json")
    val old = runCatching { kept.readText() }.getOrNull()
    val new = runCatching {
        val connection = URL(STYLE_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = if (old == null) 6000 else 2500
        connection.readTimeout = 6000
        try {
            connection.inputStream.use { it.reader().readText() }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()?.takeIf { it.trimStart().startsWith("{") && "\"layers\"" in it }
    if (new != null && new != old) runCatching { kept.writeText(new) }
    new ?: old
}

/** The rectangle of the whole track with a little air around a track that is one point. */
private fun bounds(parts: List<TrackPart>): LatLngBounds? {
    val places = parts.flatMap { it.places }
    if (places.isEmpty()) return null
    val air = 0.0005
    return LatLngBounds.from(
        minOf(places.maxOf { it.lat } + air, 85.0), minOf(places.maxOf { it.lon } + air, 180.0),
        maxOf(places.minOf { it.lat } - air, -85.0), maxOf(places.minOf { it.lon } - air, -180.0),
    )
}

private fun geoJson(parts: List<TrackPart>): String =
    parts.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { part ->
        val line = part.places.joinToString(",") { "[${it.lon},${it.lat}]" }
        """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$line]}}"""
    }
