package com.civicmaps.duress.location

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.alarm.AlarmJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

fun DuressApp.installMap(name: String, scheme: String) {
    val component = ComponentName(name, "$name.Main")
    shadowOf(packageManager).run {
        addActivityIfNotPresent(component)
        addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme(scheme); addCategory(Intent.CATEGORY_DEFAULT) })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PositionsTest {
    private val app = RuntimeEnvironment.getApplication() as DuressApp

    private fun read(json: String) = AlarmJson.decodeFromString<PositionNews>(json).places(now = 100_000)

    @Test
    fun `the server's message becomes positions with a time of this phone's own`() {
        val places = read(
            """{"type":"positions","alarms":[{"id":"a","officer":{"lat":0.01,"lon":0.02,"accuracy":8.5,"age":4000},"route":null,"new":1,
               "responders":[{"number":"3307","position":{"lat":0.03,"lon":0.02,"accuracy":5,"age":1000},"distance":2224,"route":{"seconds":360,"metres":2900,"walk":false}},
                             {"number":"5190","position":null,"distance":null}]},
               {"id":"b","officer":null,"route":{"seconds":61,"metres":80,"line":"??_ibE_ibE","walk":true,"age":2000}}]}""",
        )
        assertEquals(Fix(0.01, 0.02, 8.5f, 96_000), places["a"]!!.officer)
        assertEquals("as old as the older of the two positions", Coming(metres = 2224, at = 96_000, fix = Fix(0.03, 0.02, 5f, 99_000), way = Way(360, 2_900, walk = false)), places["a"]!!.coming["3307"])
        assertNull(places["a"]!!.coming["5190"])
        assertEquals(Places(route = MyRoute(Way(61, 80, walk = true), "??_ibE_ibE", 98_000)), places["b"])
        assertEquals("never in a log", "MyRoute", places["b"]!!.route.toString())
        assertEquals("never in a log", "Places", places["a"].toString())
    }

    @Test
    fun `distances are short and never exact to the metre`() {
        for ((metres, words) in listOf(3 to "Under 10 m", 10 to "10 m", 237 to "240 m", 994 to "990 m", 996 to "1.0 km", 1_949 to "1.9 km", 12_340 to "12.3 km", 104_600 to "105 km")) {
            assertEquals(words, distance(metres))
        }
    }

    @Test
    fun `ages are in the largest whole unit`() {
        for ((ms, words) in listOf(-500L to "0 s", 4_900L to "4 s", 59_999L to "59 s", 60_000L to "1 min", 3_599_999L to "59 min", 7_300_000L to "2 h")) assertEquals(words, age(ms))
    }

    @Test
    fun `arrival times are in whole minutes, and never sooner than Google says`() {
        for ((seconds, words) in listOf(0 to "1 min", 60 to "1 min", 61 to "2 min", 360 to "6 min", 3_540 to "59 min", 3_541 to "1 h", 3_900 to "1 h 5 min", 7_200 to "2 h")) assertEquals(words, minutes(seconds))
    }

    @Test
    fun `a straight line between two positions`() {
        assertEquals(1_106, metres(Fix(0.01, 0.0, 1f, 0), Fix(0.0, 0.0, 1f, 0))) // A hundredth of a degree of latitude.
    }

    @Test
    fun `directions open in Google Maps, or else in any map app, or else not at all`() {
        val to = Fix(0.00001, -0.0717, 8f, 0)
        assertNull(directions(app, to))
        app.installMap("org.example.map", "geo")
        directions(app, to)!!.let {
            assertEquals("geo:0,0?q=0.000010,-0.071700", it.dataString)
            assertNull(it.`package`)
        }
        app.installMap("com.google.android.apps.maps", "google.navigation")
        directions(app, to)!!.let {
            assertEquals("google.navigation:q=0.000010,-0.071700&mode=d", it.dataString)
            assertEquals("com.google.android.apps.maps", it.`package`)
        }
    }
}
