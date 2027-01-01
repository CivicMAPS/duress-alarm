package com.civicmaps.duress.alarm

import androidx.activity.ComponentActivity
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
import com.civicmaps.duress.show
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
    )

    @Before fun zone() = TimeZone.setDefault(TimeZone.getTimeZone("Australia/Brisbane"))

    private fun page(name: String, page: AlarmPage, lock: Boolean = true) = compose.show(name) { AlarmScreen(page, "4821", lock, actions) }
    private fun shown(text: String) = compose.onNodeWithText(text, substring = true).assertExists()
    private fun absent(text: String) = assertEquals(text, 0, compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().size)

    @Test
    fun `C6 lists who is coming and when each answered`() {
        page("C6", AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", responders = listOf(jones, taylor)))))
        shown("Raised 14:36:08")
        shown("JONES 3307")
        shown("Answered 14:36:20")
        shown("TAYLOR 5190")
        shown("Say where you are by radio.")
        compose.onNodeWithText("Cancel alarm").performClick()
        assertEquals(listOf("cancelling"), did)
    }

    @Test
    fun `C6 before anyone answers, and when nobody can`() {
        var others by mutableStateOf<Int?>(5)
        compose.show("C6-none") { AlarmScreen(AlarmPage.Mine(Own.Active(alarm("m", "SMITH", "p", others = others))), "4821", true, actions) }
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
    fun `D3 shows who and when, and no map, distance or arrival time`() {
        page("D3", AlarmPage.One(alarm("b", "JONES", responders = listOf(taylor)), telling = false))
        shown("JONES 3307 needs help")
        shown("Raised 14:36:08")
        shown("TAYLOR 5190")
        shown("Location is not built yet in this copy. Ask for it by radio.")
        for (word in listOf("map", "km", "min")) absent(word)
        compose.onNodeWithText("Acknowledge and respond").performClick()
        assertEquals(listOf("ack b"), did)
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
        compose.show("D4") { AlarmScreen(AlarmPage.One(alarm, false), "4821", true, actions) }
        shown("You are responding")
        shown("1 responding: you")
        absent("also responding")
        alarm = alarm.copy(responders = alarm.responders + taylor)
        compose.capture("D5")
        shown("TAYLOR 5190 is also responding")
        shown("2 responding: you, TAYLOR 5190")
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
        compose.show("D8") { AlarmScreen(AlarmPage.Ended(ended), "4821", true, actions) }
        shown("Threat resolved")
        shown("Ended by JONES at 14:49:31")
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
