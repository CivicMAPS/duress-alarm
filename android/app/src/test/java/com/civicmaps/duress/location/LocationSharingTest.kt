package com.civicmaps.duress.location

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.civicmaps.duress.DuressApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

private val PERMISSIONS = arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)

/** Gives this phone a position in the open ocean. */
fun DuressApp.findPosition(lat: Double, accuracy: Float = 8f, provider: String = LocationManager.GPS_PROVIDER) {
    shadowOf(getSystemService(LocationManager::class.java)).simulateLocation(
        Location(provider).also {
            it.latitude = lat
            it.longitude = 0.0717
            it.accuracy = accuracy
            it.time = System.currentTimeMillis()
            it.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        },
    )
    ShadowLooper.idleMainLooper()
}

fun DuressApp.allowLocation() {
    shadowOf(this).grantPermissions(*PERMISSIONS)
    val shadow = shadowOf(getSystemService(LocationManager::class.java))
    shadow.setLocationEnabled(true)
    for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER)) shadow.setProviderEnabled(p, true)
}

/** How many requests for its position this phone has running. */
val DuressApp.asking get() = shadowOf(getSystemService(LocationManager::class.java)).let { l ->
    listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER).sumOf { l.getLocationRequests(it).size }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocationSharingTest {
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val scope = MainScope()
    private val mine = MutableStateFlow<Fix?>(null)
    private val sent = mutableListOf<Fix>()
    private var online = true
    private var refusals = 0
    private val foreground = mutableListOf<Boolean>()
    private val sharing = LocationSharing(app, scope, mine, {
        foreground += it
        if (refusals-- > 0) throw SecurityException("not allowed")
    }) { if (online) sent += it }

    @Before fun allow() = app.allowLocation()
    @After fun stop() {
        sharing.stop()
        scope.cancel()
    }

    private fun later(seconds: Int) = ShadowLooper.idleMainLooper(seconds.toLong(), TimeUnit.SECONDS)
    private fun start() {
        sharing.set(true)
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `nothing is asked for before, and nothing is left after`() {
        sharing.set(false)
        assertEquals(0, app.asking)
        start()
        sharing.set(true)
        assertEquals("the combined source and GPS", 2, app.asking)
        app.findPosition(0.01)
        sharing.set(false)
        later(10)
        assertEquals(0, app.asking)
        assertNull(mine.value)
        assertEquals(1, sent.size)
        assertEquals(listOf(true, false), foreground)
    }

    @Test
    fun `the first fix is sent at once, then the best every 3 seconds`() {
        start()
        later(5)
        assertEquals(0, sent.size)
        app.findPosition(0.01, 300f, LocationManager.FUSED_PROVIDER)
        assertEquals(listOf(0.01), sent.map { it.lat })
        app.findPosition(0.02, 8f)
        app.findPosition(0.03, 400f, LocationManager.FUSED_PROVIDER)
        assertEquals(0.02, mine.value!!.lat, 0.0)
        later(3)
        assertEquals(listOf(0.01, 0.02), sent.map { it.lat })
        later(6)
        assertEquals("the same one again, so that its age is known", 4, sent.size)
    }

    @Test
    fun `without a connection nothing piles up, and the newest goes first on reconnecting`() {
        online = false
        start()
        for (i in 1..5) {
            app.findPosition(i / 100.0)
            later(3)
        }
        online = true
        sharing.sendNow()
        assertEquals(listOf(0.05), sent.map { it.lat })
    }

    @Test
    fun `a refusal is tried again, and never throws`() {
        shadowOf(app).denyPermissions(*PERMISSIONS)
        start()
        later(4)
        assertEquals(0, app.asking)
        app.allowLocation()
        refusals = 1
        later(3)
        assertEquals("it asks even when Android refuses the service type", 2, app.asking)
        later(3)
        app.findPosition(0.01)
        assertEquals(1, sent.size)
        val tries = foreground.size
        later(9)
        assertEquals("once allowed it does not ask again", tries, foreground.size)
    }

    @Test
    fun `location switched off and on again carries on`() {
        val shadow = shadowOf(app.getSystemService(LocationManager::class.java))
        shadow.setLocationEnabled(false)
        start()
        later(4)
        shadow.setLocationEnabled(true)
        app.findPosition(0.01)
        assertEquals(1, sent.size)
    }

    @Test
    fun `numbers that are not numbers never reach the server, which would drop the connection`() {
        start()
        app.findPosition(Double.NaN)
        assertNull(mine.value)
        later(2)
        app.findPosition(0.01, Float.NaN)
        assertEquals("as if the phone did not say", 1_000f, sent.single().accuracy)
    }

    @Test
    fun `no file holds a position`() {
        start()
        app.findPosition(0.0123)
        later(3)
        val kept = app.dataDir.walk().filter { it.isFile }.filter { "0.0123" in it.readText() || "0.0717" in it.readText() }.toList()
        assertTrue("$kept", kept.isEmpty())
    }
}
