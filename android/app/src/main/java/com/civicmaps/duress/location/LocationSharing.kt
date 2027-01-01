package com.civicmaps.duress.location

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Reads this phone's position while it is switched on, keeps the best in [mine] and sends it every 3 seconds.
 * [foreground] tells Android that the service uses location, and may throw. Nothing here ever does.
 */
class LocationSharing(
    private val context: Context,
    /** On the main thread. */
    private val scope: CoroutineScope,
    private val mine: MutableStateFlow<Fix?>,
    private val foreground: (Boolean) -> Unit,
    private val send: (Fix) -> Unit,
) {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val listener = LocationListener(::found)
    private var job: Job? = null
    private var announced = false
    private var asked = false

    fun set(on: Boolean) {
        if (on == (job != null)) return
        if (!on) {
            stop()
            tryTo { foreground(false) }
            return
        }
        job = scope.launch {
            while (true) {
                // Again until it works: the officer may allow location during the alarm.
                if (!announced || !asked) ask()
                sendNow()
                delay(EVERY_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        announced = false
        asked = false
        tryTo { locations.removeUpdates(listener) }
        mine.value = null
    }

    /** Only the newest. Without a connection nothing is kept to send later. */
    fun sendNow() {
        val fix = mine.value ?: return
        if (job != null) send(fix)
    }

    @SuppressLint("MissingPermission") // Checked first, and a refusal is caught.
    private fun ask() {
        if (context.checkSelfPermission(ACCESS_FINE_LOCATION) != PERMISSION_GRANTED) return
        if (!announced) announced = tryTo { foreground(true) }
        if (asked) return
        val request = LocationRequest.Builder(1_000).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
        // The combined source is the fastest and GPS the most exact. One listener can take both.
        for (source in listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (tryTo { locations.requestLocationUpdates(source, request, context.mainExecutor, listener) }) asked = true
        }
    }

    private fun found(it: Location) {
        // The server drops a connection that sends it something other than numbers.
        if (job == null || !it.latitude.isFinite() || !it.longitude.isFinite()) return
        val accuracy = if (it.hasAccuracy() && it.accuracy.isFinite()) it.accuracy else UNKNOWN_M
        val first = mine.value == null
        mine.value = better(mine.value, Fix(it.latitude, it.longitude, accuracy, it.elapsedRealtimeMillis))
        if (first) sendNow()
    }

    private fun tryTo(work: () -> Unit): Boolean = try {
        work()
        true
    } catch (_: RuntimeException) {
        false
    }

    private companion object {
        const val EVERY_MS = 3_000L
        const val UNKNOWN_M = 1_000f
    }
}
