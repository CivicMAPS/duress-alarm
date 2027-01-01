package com.civicmaps.duress.location

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import androidx.core.net.toUri
import com.civicmaps.duress.alarm.DeskState
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** The fastest way to the officer, by road or on foot. */
@Serializable
data class Way(val seconds: Int, val metres: Int, val walk: Boolean)

/** This phone's own [way] there, found [at]. [line] is for the map. */
data class MyRoute(val way: Way, val line: String, val at: Long) {
    /** A position must never reach a log or a crash report. */
    override fun toString() = "MyRoute"
}

/** A responder at [fix], and how far away in a straight line. [at] is when the older of the two positions was taken. */
data class Coming(val metres: Int, val at: Long, val fix: Fix, val way: Way? = null)

/** What this phone may know about one alarm: where the [officer] is, its own [route] there, and for that officer how far away each responder is, by number. */
data class Places(val officer: Fix? = null, val coming: Map<String, Coming> = emptyMap(), val route: MyRoute? = null) {
    /** A position must never reach a log or a crash report. */
    override fun toString() = "Places"
}

@Serializable
class PositionNews(private val alarms: List<OfAlarm>) {
    @Serializable
    class Sent(val lat: Double, val lon: Double, val accuracy: Float, val age: Long) {
        fun at(now: Long) = Fix(lat, lon, accuracy, now - age)
    }

    @Serializable
    class OfResponder(val number: String, val position: Sent? = null, val distance: Double? = null, val route: Way? = null)

    @Serializable
    class OfRoute(val seconds: Int, val metres: Int, val walk: Boolean, val line: String, val age: Long)

    @Serializable
    class OfAlarm(val id: String, val officer: Sent? = null, val responders: List<OfResponder> = emptyList(), val route: OfRoute? = null)

    /** Ages become times of this phone's own, so that they keep counting without a connection. */
    fun places(now: Long): Map<String, Places> = alarms.associate { a ->
        val coming = a.responders.mapNotNull { r ->
            if (a.officer == null || r.position == null || r.distance == null) null
            else r.number to Coming(r.distance.roundToInt(), now - maxOf(a.officer.age, r.position.age), r.position.at(now), r.route)
        }
        a.id to Places(a.officer?.at(now), coming.toMap(), a.route?.run { MyRoute(Way(seconds, metres, walk), line, now - age) })
    }
}

/** Only what belongs to an active alarm. */
fun Map<String, Places>.during(state: DeskState): Map<String, Places> {
    val active = state.others.filter { it.active }.map { it.id } + listOfNotNull(state.ownId)
    return filterKeys { it in active }
}

/** The news may be older than the end of an alarm, or newer than this phone's list of alarms. */
fun Map<String, Places>.withoutEnded(state: DeskState): Map<String, Places> {
    val ended = state.others.filterNot { it.active }.map { it.id } + listOfNotNull(state.ended?.id)
    return filterKeys { it !in ended }
}

const val OLD_MS = 30_000L

/** As on the server: a route outlives two failures to find a newer one. */
const val ROUTE_OLD_MS = 90_000L

fun metres(from: Fix, to: Fix): Int = FloatArray(1).also { Location.distanceBetween(from.lat, from.lon, to.lat, to.lon, it) }[0].roundToInt()

fun distance(metres: Int): String {
    val tens = (metres / 10.0).roundToInt() * 10
    return when {
        metres < 10 -> "Under 10 m"
        tens < 1_000 -> "$tens m"
        metres < 100_000 -> String.format(Locale.ROOT, "%.1f km", metres / 1_000.0)
        else -> "${(metres / 1_000.0).roundToInt()} km"
    }
}

fun minutes(seconds: Int): String {
    val all = ceil(seconds / 60.0).toInt().coerceAtLeast(1)
    return when {
        all < 60 -> "$all min"
        all % 60 == 0 -> "${all / 60} h"
        else -> "${all / 60} h ${all % 60} min"
    }
}

fun age(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return when {
        seconds < 60 -> "$seconds s"
        seconds < 3_600 -> "${seconds / 60} min"
        else -> "${seconds / 3_600} h"
    }
}

private const val GOOGLE_MAPS = "com.google.android.apps.maps"

/** Driving directions in Google Maps, or else the place in any map app, or null without one. */
fun directions(context: Context, to: Fix): Intent? {
    val at = String.format(Locale.ROOT, "%.6f,%.6f", to.lat, to.lon)
    return listOf(
        Intent(Intent.ACTION_VIEW, "google.navigation:q=$at&mode=d".toUri()).setPackage(GOOGLE_MAPS),
        Intent(Intent.ACTION_VIEW, "geo:0,0?q=$at".toUri()),
    ).find { context.packageManager.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY) != null }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
