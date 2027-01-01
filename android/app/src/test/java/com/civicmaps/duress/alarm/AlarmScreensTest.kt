package com.civicmaps.duress.alarm

import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.civicmaps.duress.capture
import com.civicmaps.duress.location.Coming
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.MyRoute
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.location.Way
import com.civicmaps.duress.show
import com.civicmaps.duress.ui.Tokens
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class AlarmScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val did = mutableListOf<String>()
    private val jones = Responder("JONES", "3307", "2027-01-01T04:36:20Z")
    private val taylor = Responder("TAYLOR", "5190", "2027-01-01T04:36:50Z")
    private val actions = AlarmActions(
        acknowledge = { did += "ack $it" }, open = { did += "open $it" }, cancelling = { did += "cancelling" }, cancel = { did += it.key }, back = { did += "back" },
        directions = { did += "directions ${it.lat}" }, allowLocation = { did += "allow" },
    )

    @Before fun zone() = TimeZone.setDefault(TimeZone.getTimeZone("Australia/Brisbane"))

    private fun page(name: String, page: AlarmPage, lock: Boolean = true) = compose.show(name) { AlarmScreen(page, "4821", lock, actions, where) }

    /** The pins last drawn, with their colours. */
    private var pins = emptyList<Pin>()
    private var line: String? = null
    private fun withMap(name: String, page: () -> AlarmPage) = compose.show(name) { AlarmScreen(page(), "4821", true, actions, where) { all, route, modifier -> pins = all; line = route; standIn(all, route, modifier) } }
    private fun drawn() = pins.map { it.name to it.colour }

    /** What the phone knows of positions, all in the open ocean. Now is 100 seconds. */
    private var where by mutableStateOf(Where(now = 100_000))
    private val here = Fix(0.0, 0.0717, 8f, 99_000)
    private fun officer(secondsAgo: Int, lat: Double = 0.0172) = mapOf("b" to Places(Fix(lat, 0.0717, 48f, 100_000L - secondsAgo * 1000)))
    private fun pass(seconds: Int) {
        where = where.copy(now = where.now + seconds * 1000)
        compose.waitForIdle()
    }
    private val answered = AlarmPage.One(alarm("b", "JONES", responding = true, responders = listOf(Responder("SMITH", "4821", "2027-01-01T04:36:20Z"))), false)
    private fun shown(text: String) = compose.onNodeWithText(text, substring = true).assertExists()
    private fun absent(text: String) = assertEquals(text, 0, compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().size)

    @Test
    fun `C6 lists who is coming and when each answered`() {
        page("C6", AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", responders = listOf(jones, taylor)))))
        shown("Raised 14:36:08")
        shown("JONES 3307")
        shown("Answered 14:36:20")
        shown("TAYLOR 5190")
        compose.onNodeWithText("Cancel alarm").performClick()
        assertEquals(listOf("cancelling"), did)
    }

    @Test
    fun `C6 before anyone answers, and when nobody can`() {
        var others by mutableStateOf<Int?>(5)
        compose.show("C6-none") { AlarmScreen(AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", others = others))), "4821", true, actions, where) }
        shown("No one has responded yet")
        absent("no other phone can")
        others = 0
        compose.waitForIdle()
        shown("No other phone can sound your alarm")
    }

    @Test
    fun `C6 lists colleagues who also need help`() {
        page("C6-others", AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", others = 2)), listOf(alarm("b", "JONES"))))
        shown("JONES 3307")
        shown("Also needs help. Raised 14:36:08")
    }

    @Test
    fun `an alarm that ended while this phone was away does not guess how`() {
        page("D8-unknown", AlarmPage.Ended(alarm("m", "SMITH", "p").copy(endedAt = "")))
        shown("It ended while this phone was not connected.")
        absent("ended by")
    }

    @Test
    fun `an unsent alarm never says sent, and can be cancelled`() {
        page("C6-sending", AlarmPage.Mine(Own.Sending("p")))
        shown("Not sent yet")
        shown("Still trying. Use your radio if you can.")
        absent("raised")
        compose.onNodeWithText("Cancel alarm").assertIsDisplayed()
    }

    @Test
    fun `an unconfirmed cancel says so`() {
        page("C6-cancelling", AlarmPage.Mine(Own.Cancelling("p", Outcome.FalseAlarm)))
        shown("Not cancelled yet")
        shown("Hold the SOS button if you need help again.")
        shown("Still trying.")
        absent("Cancel alarm")
    }

    @Test
    fun `C7 needs a reason`() {
        page("C7", AlarmPage.Cancel)
        shown("Your fingerprint or screen lock is needed.")
        compose.onNodeWithText("Confirm and cancel alarm").assertIsNotEnabled()
        for (words in listOf("I am safe now", "There was no threat", "The button or keys were pressed by mistake")) shown(words)
        compose.onNodeWithText("False alarm").performClick()
        compose.capture("C7")
        compose.onNodeWithText("Confirm and cancel alarm").performClick()
        compose.onNodeWithText("Keep alarm active").performClick()
        assertEquals(listOf("false_alarm", "back"), did)
    }

    @Test
    fun `C7 without a screen lock does not ask for one`() {
        page("C7-no-lock", AlarmPage.Cancel, lock = false)
        absent("fingerprint")
    }

    @Test
    fun `D3 shows who and when, and no distance or arrival time`() {
        where = where.copy(places = officer(8), mine = here)
        page("D3", AlarmPage.One(alarm("b", "JONES", responders = listOf(taylor)), telling = false))
        shown("JONES 3307 needs help")
        shown("Raised 14:36:08")
        shown("TAYLOR 5190")
        shown("Position found")
        shown("8 S AGO")
        shown("Within 48 m")
        for (word in listOf("map", "km", "away", "1 min")) absent(word)
        compose.onNodeWithText("Acknowledge and respond").performClick()
        assertEquals(listOf("ack b"), did)
    }

    @Test
    fun `D4 shows how far away, how exact and how old, and opens directions`() {
        where = where.copy(places = officer(3), mine = here)
        page("D4-distance", answered)
        shown("1.9 km away")
        shown("In a straight line")
        shown("Within 48 m")
        shown("3 S AGO")
        absent("locating")
        compose.onNodeWithText("Open in Google Maps").performClick()
        assertEquals(listOf("directions 0.0172"), did)
        where = where.copy(directions = false)
        compose.waitForIdle()
        absent("Google Maps")
    }

    @Test
    fun `D6 the age keeps counting without news, and turns into a warning after 30 seconds`() {
        where = where.copy(places = officer(3), mine = here)
        page("D4-age", answered)
        pass(27)
        shown("30 S AGO")
        absent("may have moved")
        pass(18)
        where = where.copy(mine = here.copy(at = where.now)) // This phone still knows where it is.
        compose.capture("D6")
        shown("Position is 48 s old")
        shown("JONES may have moved. Still trying to update.")
        shown("1.9 km to last position")
        absent("s ago")
        pass(60)
        shown("Position is 1 min old")
    }

    @Test
    fun `without a position it says so, and after 30 seconds to ask by radio`() {
        where = where.copy(mine = here)
        page("D4-locating", answered)
        shown("Locating JONES")
        absent("radio")
        absent("Google Maps")
        pass(31)
        compose.capture("D4-no-position")
        shown("No position yet. Ask by radio.")
        absent("Locating")
        where = where.copy(places = officer(0), now = 131_000)
        compose.waitForIdle()
        absent("No position")
    }

    @Test
    fun `a responder whose own position is not known yet still sees the officer's`() {
        where = where.copy(places = officer(3))
        page("D4-no-own", answered)
        shown("Finding the distance")
        shown("Within 48 m")
        compose.onNodeWithText("Open in Google Maps").assertIsDisplayed()
    }

    @Test
    fun `no distance from where this phone was more than 30 seconds ago`() {
        where = where.copy(places = officer(3), mine = here.copy(at = 69_000))
        page("D4-own-old", answered)
        shown("Finding the distance")
        shown("3 S AGO")
        absent("km")
        where = where.copy(mine = here)
        compose.waitForIdle()
        shown("1.9 km away")
    }

    @Test
    fun `C6 shows how far away each responder is and what colleagues see of you`() {
        val own = Own.Active(alarm("m", "SMITH", "p", responders = listOf(jones, taylor)))
        where = where.copy(places = mapOf("m" to Places(Fix(0.01, 0.0717, 12f, 98_000), mapOf("3307" to Coming(1_900, 96_000, Fix(0.0271, 0.0717, 9f, 97_000))))), mine = here)
        page("C6-distance", AlarmPage.Mine(own))
        shown("1.9 km, 4 s ago")
        shown("Answered 14:36:50")
        assertEquals(2, compose.onAllNodesWithText("RESPONDING").fetchSemanticsNodes().size)
        shown("Colleagues can see where you are")
        shown("Within 12 m, 2 s ago.")
        pass(40)
        shown("Old position: 1.9 km, 44 s ago")
        shown("Your position is 42 s old")
        shown("Say where you are by radio.")
        absent("can see where you are")
    }

    @Test
    fun `C6 before colleagues have a position`() {
        page("C6-locating", AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", others = 2))))
        shown("Finding your position")
        absent("can see where")
        pass(31)
        shown("Colleagues cannot see where you are yet")
        shown("Say where you are by radio.")
    }

    @Test
    fun `with location off, a position colleagues already have is not denied`() {
        where = where.copy(places = mapOf("m" to Places(Fix(0.01, 0.0717, 12f, 98_000))) + officer(3), mine = here, allowed = false)
        var page: AlarmPage by mutableStateOf(AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p"))))
        compose.show("C6-location-off-seen") { AlarmScreen(page, "4821", true, actions, where) }
        shown("Colleagues can see where you are")
        for (next in listOf(answered, answered)) {
            shown("Location is off or limited")
            shown("Your position may stop updating.")
            absent("cannot see")
            page = next
            compose.waitForIdle()
        }
        compose.onNodeWithText("Fix now").assertIsDisplayed()
    }

    @Test
    fun `location switched off is said at once, with a way to fix it`() {
        where = where.copy(allowed = false)
        var page: AlarmPage by mutableStateOf(AlarmPage.Mine(Own.Sending("p")))
        compose.show("C6-location-off") { AlarmScreen(page, "4821", true, actions, where) }
        for (next in listOf(AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p"))), answered)) {
            shown("Location is off")
            shown("Colleagues cannot see where you are.")
            page = next
            compose.waitForIdle()
        }
        compose.onNodeWithText("Fix now").performClick()
        assertEquals(listOf("allow"), did)
        page = AlarmPage.One(alarm("b", "JONES"), false)
        compose.waitForIdle()
        absent("Location is off")
    }

    @Test
    fun `answering is not called responding until the server has it`() {
        page("D4-telling", AlarmPage.One(alarm("b", "JONES"), telling = true))
        shown("JONES has not been told yet")
        absent("you are responding")
        absent("Acknowledge and respond")
    }

    @Test
    fun `D4 and D5, responding, and a quiet word when someone else does too`() {
        var alarm by mutableStateOf(alarm("b", "JONES", responding = true, responders = listOf(Responder("SMITH", "4821", "2027-01-01T04:36:20Z"))))
        compose.show("D4") { AlarmScreen(AlarmPage.One(alarm, false), "4821", true, actions, where) }
        shown("You are responding")
        shown("1 responding: you")
        absent("also responding")
        alarm = alarm.copy(responders = alarm.responders + taylor)
        compose.capture("D5")
        shown("TAYLOR 5190 is also responding")
        shown("2 responding: you, TAYLOR 5190")
    }

    @Test
    fun `D3 on the map shows only the officer, in red`() {
        where = where.copy(places = officer(8), mine = here)
        withMap("D3-map") { AlarmPage.One(alarm("b", "JONES", responders = listOf(taylor)), telling = false) }
        assertEquals(listOf("JONES 3307" to Tokens.StatusEmergency), drawn())
        shown("JONES 3307 needs help")
        shown("Raised 14:36:08")
        shown("8 S AGO")
        shown("Within 48 m")
        shown("1 responding: TAYLOR 5190")
        for (word in listOf("km", "away", "You")) absent(word)
        compose.onNodeWithText("Acknowledge and respond").assertIsDisplayed().performClick()
        assertEquals(listOf("ack b"), did)
    }

    @Test
    fun `D4, D5 and D6 on the map show both officers, and an old position with its age`() {
        where = where.copy(places = officer(3), mine = here)
        var alarm by mutableStateOf(answered.alarm)
        withMap("D4-map") { AlarmPage.One(alarm, false) }
        assertEquals(listOf("JONES 3307" to Tokens.StatusEmergency, "You" to Tokens.StatusActive), drawn())
        shown("1.9 km away")
        shown("In a straight line")
        shown("3 S AGO")
        shown("1 responding: you")
        alarm = alarm.copy(responders = alarm.responders + taylor)
        compose.capture("D5-map")
        shown("TAYLOR 5190 is also responding")
        alarm = answered.alarm
        where = where.copy(now = 145_000, mine = here.copy(at = 145_000))
        compose.capture("D6-map")
        assertEquals(listOf("48 s", null), pins.map { it.old })
        shown("Position is 48 s old")
        shown("1.9 km to last position")
        compose.onNodeWithText("Open in Google Maps").assertIsDisplayed()
        where = where.copy(now = 190_000)
        compose.waitForIdle()
        assertEquals("not where this phone used to be", listOf("JONES 3307"), pins.map { it.name })
    }

    @Test
    fun `C6 on the map shows you and everyone coming, and nothing red`() {
        val own = Own.Active(alarm("m", "SMITH", "p", responders = listOf(jones, taylor)))
        where = where.copy(places = mapOf("m" to Places(Fix(0.01, 0.0717, 12f, 98_000), mapOf("3307" to Coming(1_900, 96_000, Fix(0.0271, 0.0717, 9f, 97_000))))))
        withMap("C6-map") { AlarmPage.Mine(own) }
        assertEquals(listOf("You" to Tokens.AccentLight, "JONES 3307" to Tokens.StatusActive), drawn())
        shown("1.9 km, 4 s ago")
        shown("Answered 14:36:50")
        shown("Colleagues can see where you are")
        compose.onNodeWithText("Cancel alarm").assertIsDisplayed()
        pass(40)
        assertEquals(listOf("42 s", "43 s"), pins.map { it.old })
    }

    private fun withRoute(way: Way, foundAt: Long = 98_000) { where = where.copy(places = mapOf("b" to where.places["b"]!!.copy(route = MyRoute(way, "??_}@?", foundAt)))) }

    @Test
    fun `D4 and D6 show the arrival time and the distance by road, and without a route the straight line again`() {
        where = where.copy(places = officer(3), mine = here)
        withRoute(Way(360, 2_340, walk = false))
        withMap("D4-route") { answered }
        assertEquals("??_}@?", line)
        shown("6 min")
        shown("2.3 km by the fastest route")
        shown("Within 48 m")
        shown("Powered by Google, ©")
        for (word in listOf("straight line", "1.9 km", "on foot")) absent(word)
        where = where.copy(now = 130_000, places = officer(18), mine = here.copy(at = 130_000))
        withRoute(Way(360, 2_340, walk = false), foundAt = 128_000)
        compose.capture("D6-route")
        shown("6 min to last position")
        where = where.copy(now = 219_000, mine = here.copy(at = 219_000))
        compose.waitForIdle()
        absent("6 min to last")
        assertEquals("a route more than 90 seconds old", null, line)
        shown("1.9 km to last position")
        shown("In a straight line")
        absent("Powered by")
    }

    @Test
    fun `no route from where this phone used to be`() {
        where = where.copy(places = officer(3), mine = null, allowed = false)
        withRoute(Way(360, 2_340, walk = false))
        withMap("D4-route-lost") { answered }
        absent("6 min")
        absent("fastest route")
        assertEquals(null, line)
        where = where.copy(mine = here.copy(at = where.now - 31_000))
        compose.waitForIdle()
        absent("6 min")
    }

    @Test
    fun `another alarm gets a map of its own, so that it opens where that officer is`() {
        where = where.copy(places = mapOf("b" to officer(3)["b"]!!, "c" to officer(3)["b"]!!), mine = here)
        var page by mutableStateOf<AlarmPage>(answered)
        var maps = 0
        compose.show("map-again") { AlarmScreen(page, "4821", true, actions, where) { _, _, _ -> DisposableEffect(Unit) { maps++; onDispose {} } } }
        compose.runOnIdle { page = AlarmPage.One(alarm("c", "TAYLOR", "q", responding = true), telling = false) }
        compose.waitForIdle()
        assertEquals(2, maps)
    }

    @Test
    fun `on foot it says so, with the warning Google asks for`() {
        where = where.copy(places = officer(3), mine = here)
        withRoute(Way(200, 300, walk = true))
        page("D4-walk", answered)
        shown("4 min")
        shown("300 m on foot")
        shown("Google may not know every footpath.")
    }

    @Test
    fun `C6 shows arrival times and distances by road`() {
        val own = Own.Active(alarm("m", "SMITH", "p", responders = listOf(jones, taylor)))
        val near = Fix(0.0271, 0.0717, 9f, 97_000)
        where = where.copy(places = mapOf("m" to Places(Fix(0.01, 0.0717, 12f, 98_000), mapOf("3307" to Coming(1_900, 96_000, near, Way(360, 2_340, walk = false)), "5190" to Coming(200, 96_000, near, Way(200, 300, walk = true))))))
        page("C6-route", AlarmPage.Mine(own))
        shown("6 min, 2.3 km, 4 s ago")
        shown("4 min on foot, 300 m, 4 s ago")
        shown("Powered by Google, ©")
        pass(40)
        shown("Old position: 1.9 km, 44 s ago")
        absent("6 min")
        absent("Powered by")
    }

    @Test
    fun `without any position there is no map to show`() {
        var page: AlarmPage by mutableStateOf(answered)
        withMap("D4-map-locating") { page }
        shown("Locating JONES")
        page = AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", others = 2)))
        compose.waitForIdle()
        shown("Finding your position")
        assertEquals(emptyList<Pin>(), pins)
    }

    @Test
    @Config(qualifiers = "w390dp-h600dp-480dpi", fontScale = 2f)
    fun `large text on a short screen keeps the button and some of the map`() {
        where = where.copy(places = officer(70), mine = here, allowed = false)
        withMap("D4-map-large") { answered }
        compose.onNodeWithText("Open in Google Maps").assertIsDisplayed()
        compose.onAllNodesWithText("JONES 3307")[1].assertIsDisplayed()
    }

    @Test
    fun `D7 lists every alarm with its state`() {
        page("D7", AlarmPage.Several(listOf(alarm("c", "TAYLOR"), alarm("b", "JONES", responding = true, responders = listOf(Responder("SMITH", "4821", "x")))), emptySet()))
        shown("2 active alarms")
        shown("No one responding")
        shown("You are responding")
        compose.onNodeWithText("Acknowledge and respond").performClick()
        compose.onNodeWithText("Open alarm").performClick()
        assertEquals(listOf("ack c", "open c", "open b"), did)
    }

    @Test
    fun `D8 says who ended it and why`() {
        var ended by mutableStateOf(alarm("b", "JONES", ended = Outcome.ThreatResolved))
        compose.show("D8") { AlarmScreen(AlarmPage.Ended(ended), "4821", true, actions, where) }
        shown("Threat resolved")
        shown("Ended by JONES at 14:49:31")
        shown("All locations from this alarm have been deleted.")
        ended = ended.copy(outcome = Outcome.ClosedByAdministrator, endedBy = "administrator")
        compose.waitForIdle()
        shown("Ended by an administrator at 14:49:31")
        ended = ended.copy(outcome = null)
        compose.waitForIdle()
        shown("Ended by")
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf("back"), did)
    }
}
