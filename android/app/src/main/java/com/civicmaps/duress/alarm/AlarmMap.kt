package com.civicmaps.duress.alarm

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.ui.Civic
import com.civicmaps.duress.ui.Tokens
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.PolyUtil
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlinx.coroutines.delay

// The only file that knows who supplies the map.

/** Someone on the map. [old] is the age of the position, once it is old enough to warn about. */
data class Pin(val name: String, val colour: Color, val at: Fix, val old: String? = null)

/** Draws the map, with the line of this phone's own route if there is one. Tests pass a stand-in, because Google's map does not draw without a phone. */
typealias DrawMap = @Composable (List<Pin>, String?, Modifier) -> Unit

/** The points of a route, as Google writes it. */
fun points(line: String?): List<LatLng> = if (line == null) emptyList() else runCatching { PolyUtil.decode(line) }.getOrDefault(emptyList())

class Area(val south: Double, val west: Double, val north: Double, val east: Double)

private const val METRES_PER_DEGREE = 111_320
private const val STREETS_AROUND = 200f

/** Holds the route and every pin with its circle, and never less than a few streets. */
fun area(pins: List<Pin>, route: List<LatLng>): Area {
    fun tall(pin: Pin) = maxOf(pin.at.accuracy, STREETS_AROUND).toDouble() / METRES_PER_DEGREE
    fun wide(pin: Pin) = tall(pin) / cos(Math.toRadians(pin.at.lat)).coerceAtLeast(0.01)
    val lats = pins.flatMap { listOf(it.at.lat - tall(it), it.at.lat + tall(it)) } + route.map { it.latitude }
    val lons = pins.flatMap { listOf(it.at.lon - wide(it), it.at.lon + wide(it)) } + route.map { it.longitude }
    return Area(lats.min(), lons.min(), lats.max(), lons.max())
}

/** Moves the view for someone new and for the first route, but never once the officer has moved it. */
class Fit {
    private var seen = emptySet<String>()

    fun due(pins: List<Pin>, route: Boolean, touched: Boolean): Boolean {
        val names = pins.map { it.name }.toSet() + if (route) setOf("route") else emptySet()
        val fresh = !seen.containsAll(names)
        seen = seen + names
        return fresh && !touched
    }
}

fun spoken(pins: List<Pin>) = "Map. " + pins.joinToString(" ") { "${it.name}, within ${ceil(it.at.accuracy).toInt()} m${it.old?.let { age -> ", $age old" }.orEmpty()}." }

/** The pin's point is in the middle: the name is there twice, above without being seen. */
@Composable
fun PinMark(pin: Pin) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Name(pin, Modifier.alpha(0f).clearAndSetSemantics {})
    Canvas(Modifier.size(36.dp)) {
        val arrow = Path().apply { moveTo(18f, 4f); lineTo(28f, 28f); lineTo(18f, 23f); lineTo(8f, 28f); close() }
        scale(size.width / 36f, pivot = Offset.Zero) {
            drawPath(arrow, pin.colour)
            drawPath(arrow, Tokens.Surface, style = Stroke(2.5f, join = StrokeJoin.Round))
        }
    }
    Name(pin)
}

@Composable
private fun Name(pin: Pin, modifier: Modifier = Modifier) = Column(
    modifier.background(Tokens.Surface, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    val style = Civic.mono.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
    Text(pin.name, style = style, color = Tokens.Neutral900, maxLines = 1)
    if (pin.old != null) Text("${pin.old} old", style = style, color = Tokens.StatusAlertText, maxLines = 1)
}

/** Counts as up when it says so, when its page closes, or after 20 seconds: without signal no street may ever arrive. */
@Composable
fun Trying(trial: MapTrial) {
    DisposableEffect(Unit) {
        trial.start()
        onDispose(trial::end)
    }
    LaunchedEffect(Unit) {
        delay(20_000)
        trial.end()
    }
}

/** Google's map. */
@Composable
fun AlarmMap(pins: List<Pin>, line: String?, modifier: Modifier = Modifier) {
    val route = remember(line) { points(line) }
    val context = LocalContext.current
    val trial = remember { MapTrial(context) }
    Trying(trial)
    val camera = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(pins.first().at.point, 15f) }
    val fit = remember { Fit() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var touched by remember { mutableStateOf(false) }
    if (camera.isMoving && camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE) touched = true
    val room = with(LocalDensity.current) { 56.dp.roundToPx() }
    LaunchedEffect(pins.map { it.name }, route.isEmpty(), size) {
        if (size.width == 0 || size.height == 0 || !fit.due(pins, route.isNotEmpty(), touched)) return@LaunchedEffect
        val area = area(pins, route)
        val bounds = LatLngBounds(LatLng(area.south, area.west), LatLng(area.north, area.east))
        // With its size given, this also works before the map has been laid out.
        camera.move(CameraUpdateFactory.newLatLngBounds(bounds, size.width, size.height, min(room, min(size.width, size.height) / 4)))
    }
    GoogleMap(
        modifier.onSizeChanged { size = it },
        cameraPositionState = camera, contentDescription = spoken(pins), mapColorScheme = ComposeMapColorScheme.DARK, onMapLoaded = trial::end,
        uiSettings = MapUiSettings(compassEnabled = false, indoorLevelPickerEnabled = false, mapToolbarEnabled = false, myLocationButtonEnabled = false, rotationGesturesEnabled = false, tiltGesturesEnabled = false, zoomControlsEnabled = false),
    ) {
        if (route.isNotEmpty()) Polyline(route, color = Tokens.AccentLight, width = with(LocalDensity.current) { 7.dp.toPx() }, jointType = JointType.ROUND, startCap = RoundCap(), endCap = RoundCap())
        for (pin in pins) key(pin.name) {
            Circle(pin.at.point, radius = pin.at.accuracy.toDouble(), fillColor = pin.colour.copy(alpha = 0.25f), strokeColor = pin.colour, strokeWidth = 3f)
            MarkerComposable(pin.name, pin.colour, pin.old.orEmpty(), state = rememberUpdatedMarkerState(pin.at.point), contentDescription = pin.name, anchor = Offset(0.5f, 0.5f), onClick = { true }) { PinMark(pin) }
        }
    }
}

private val Fix.point get() = LatLng(lat, lon)

/** Empty in a build made without one. */
fun mapKey(context: Context): String =
    context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData?.getString("com.google.android.geo.API_KEY").orEmpty()

/** False without a key, internet or Google's services. The alarm then shows the same facts in words alone. */
fun mapWorks(
    context: Context, key: String = mapKey(context), trial: MapTrial = MapTrial(context),
    services: (Context) -> Int = { MapsInitializer.initialize(it) },
): Boolean {
    if (key.isEmpty() || !online(context) || trial.failed) return false
    trial.start()
    val answer = runCatching { services(context.applicationContext) }
    trial.end()
    return answer.getOrNull() == ConnectionResult.SUCCESS
}

private fun online(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

/**
 * Google's code runs inside this app, so a fault in it can take the app down. If the app ended while a map
 * was still coming up, there is no map for an hour, and the alarm page opens without it.
 */
class MapTrial(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val kept = context.getSharedPreferences("map", Context.MODE_PRIVATE)

    val failed get() = now() - kept.getLong("started", Long.MIN_VALUE / 2) in 0..3_600_000

    /** Written at once, as the app may not live to do it later. */
    fun start() = kept.edit(commit = true) { putLong("started", now()) }
    fun end() = kept.edit { remove("started") }
}
