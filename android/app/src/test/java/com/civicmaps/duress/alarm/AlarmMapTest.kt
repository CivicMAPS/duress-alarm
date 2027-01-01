package com.civicmaps.duress.alarm

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.show
import com.civicmaps.duress.ui.Tokens
import com.google.android.gms.common.ConnectionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Google's map does not draw without a phone, so this puts the same pins on a plain background, north up. */
val standIn: DrawMap = { pins, line, modifier ->
    BoxWithConstraints(modifier.background(Tokens.MapCanvas)) {
        val area = area(pins, points(line))
        for (pin in pins) {
            val x = maxWidth * ((pin.at.lon - area.west) / (area.east - area.west)).toFloat()
            val y = maxHeight * ((area.north - pin.at.lat) / (area.north - area.south)).toFloat()
            Box(Modifier.offset(x - maxWidth / 2, y - maxHeight / 2).align(Alignment.Center), Alignment.Center) {
                Box(Modifier.size(60.dp).background(pin.colour.copy(alpha = 0.25f), CircleShape))
                PinMark(pin)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class AlarmMapTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = RuntimeEnvironment.getApplication()
    private val officer = Pin("JONES 3307", Tokens.StatusEmergency, Fix(0.02, 0.05, 48f, 0))
    private val you = Pin("You", Tokens.StatusActive, Fix(0.0, 0.07, 8f, 0))

    @Test
    fun `the name stands under the pin once, and the age only when old`() {
        compose.show("map-pin") { PinMark(officer.copy(old = "48 s")) }
        assertEquals(1, compose.onAllNodesWithText("JONES 3307").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("48 s old").fetchSemanticsNodes().size)
    }

    @Test
    fun `the view holds every pin with its circle, and shows some streets around a single one`() {
        val both = area(listOf(officer, you), emptyList())
        assertTrue(both.north > 0.0204 && both.south < 0.0 && both.west < 0.0496 && both.east > 0.07)
        val one = area(listOf(you), emptyList())
        assertEquals("about 400 m from top to bottom", 400.0, (one.north - one.south) * 111_320, 20.0)
    }

    @Test
    fun `the view holds the whole route, and a line that makes no sense is no line`() {
        val line = points("??_ibE_ibE") // From 0, 0 to 1, 1.
        assertEquals(listOf(0.0 to 0.0, 1.0 to 1.0), line.map { it.latitude to it.longitude })
        assertTrue(area(listOf(you), line).run { north >= 1.0 && east >= 1.0 && south < 0.0 && west <= 0.0 })
        for (wrong in listOf(null, "", "_", "~~~~~~~~~~~~~~~~~~~~")) assertTrue("$wrong", points(wrong).all { it.latitude in -90.0..90.0 } && points(wrong).size < 3)
    }

    @Test
    fun `the view moves by itself for someone new, and never once the officer has moved it`() {
        val fit = Fit()
        assertTrue(fit.due(listOf(officer), route = false, touched = false))
        assertFalse("the same people", fit.due(listOf(officer.copy(at = you.at)), route = false, touched = false))
        assertTrue(fit.due(listOf(officer, you), route = false, touched = false))
        assertFalse("someone left", fit.due(listOf(officer), route = false, touched = false))
        assertFalse(fit.due(listOf(officer, you, you.copy(name = "TAYLOR 5190")), route = true, touched = true))
        Fit().run { due(listOf(you), route = false, touched = false); assertTrue("the first route", due(listOf(you), route = true, touched = false)) }
    }

    @Test
    fun `a screen reader hears who is on the map and how exact each position is`() {
        assertEquals("Map. JONES 3307, within 48 m, 2 min old. You, within 8 m.", spoken(listOf(officer.copy(old = "2 min"), you)))
    }

    private fun online(yes: Boolean) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val can = ShadowNetworkCapabilities.newInstance()
        if (yes) shadowOf(can).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, can)
    }

    @Test
    fun `no key, no Google services or no internet means no map`() {
        online(true)
        assertTrue(mapWorks(context, key = "a key") { ConnectionResult.SUCCESS })
        assertFalse(mapWorks(context, key = "") { ConnectionResult.SUCCESS })
        assertFalse(mapWorks(context, key = "a key") { ConnectionResult.SERVICE_MISSING })
        assertFalse(mapWorks(context, key = "a key") { error("Google's own fault") })
        online(false)
        assertFalse(mapWorks(context, key = "a key") { ConnectionResult.SUCCESS })
    }

    @Test
    fun `the key comes from the build, and a build without one has no map`() {
        online(true)
        // Set here, because the build running this test may have a real one.
        val app = shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).applicationInfo!!
        fun built(key: String?) { app.metaData = Bundle().apply { if (key != null) putString("com.google.android.geo.API_KEY", key) } }
        for (none in listOf(null, "")) {
            built(none)
            assertEquals("", mapKey(context))
            assertFalse(mapWorks(context) { ConnectionResult.SUCCESS })
        }
        built("a key")
        assertEquals("a key", mapKey(context))
        assertTrue(mapWorks(context) { ConnectionResult.SUCCESS })
    }

    @Test
    fun `a map that took the app down is left alone for an hour`() {
        online(true)
        var now = 1_000_000L
        fun works() = mapWorks(context, key = "a key", trial = MapTrial(context) { now }) { ConnectionResult.SUCCESS }
        MapTrial(context) { now }.start() // The app dies here, before the map is up.
        now += 59 * 60_000
        assertFalse(works())
        now += 2 * 60_000
        assertTrue(works())
        MapTrial(context) { now }.run { start(); end() }
        assertTrue("a map that came up, or was closed, is fine", works())
        assertTrue("trying Google's services counts as over once they answer", works())
    }

    @Test
    fun `a map that is still up after 20 seconds did not fail, even if no street has arrived`() {
        val trial = MapTrial(RuntimeEnvironment.getApplication())
        compose.mainClock.autoAdvance = false
        compose.setContent { Trying(trial) }
        compose.mainClock.advanceTimeBy(19_000)
        assertTrue(trial.failed)
        compose.mainClock.advanceTimeBy(2_000)
        assertFalse(trial.failed)
    }
}
