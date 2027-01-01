package com.civicmaps.duress.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.civicmaps.duress.live.Connection
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import com.civicmaps.duress.setup.SetupItem
import com.civicmaps.duress.show
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w390dp-h844dp-480dpi")
class HomeScreensTest {
    private val AT = 1_798_691_700_000
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val session = Session("t", "SMITH", "4821", "Example Council", "EXAMPLE")
    private val did = mutableListOf<String>()
    private val actions = HomeActions(fix = { did += "fix ${it.size}" }, signOff = { did += "off" }, settings = { did += "settings" })

    @Before fun zone() = TimeZone.setDefault(TimeZone.getTimeZone("Australia/Brisbane"))

    private fun home(name: String, state: HomeState, connection: Connection = Connection.Live(0), confirming: Boolean = false) =
        compose.show(name) { HomeScreen(session, state, connection, now = 5_000, actions = actions, confirmSignOff = confirming) }

    @Test
    fun `B1 setup complete does not claim to be ready`() {
        home("B1", HomeState.SetupComplete)
        compose.onNodeWithText("Setup complete").assertIsDisplayed()
        compose.onNodeWithText("Alarms are not built yet in this copy. Keep using your radio.").assertIsDisplayed()
        compose.onNodeWithText("Live, checked 5 s ago").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Ready").fetchSemanticsNodes().size)
    }

    @Test
    fun `B2 not ready names the problem and offers the fix`() {
        home("B2", HomeState.NotReady(listOf(Problem.Off(SetupItem.DoNotDisturb))))
        compose.onNodeWithText("Do Not Disturb access is off").assertIsDisplayed()
        compose.onNodeWithText("Fix now").performClick()
        assertEquals(listOf("fix 1"), did)
    }

    @Test
    fun `B2 without a connection has nothing to fix`() {
        home("B2-connection", HomeState.NotReady(listOf(Problem.NoConnection)), Connection.Reconnecting(0))
        compose.onNodeWithText("No connection").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Fix now").fetchSemanticsNodes().size)
    }

    @Test
    fun `B3 signing off asks first`() {
        home("B1-before-B3", HomeState.SetupComplete)
        compose.onNodeWithText("Sign off").performClick()
        compose.onNodeWithText("Sign off?").assertIsDisplayed()
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithText("Stay signed on").performClick()
        compose.onNodeWithText("Sign off").performClick()
        compose.onAllNodesWithText("Sign off")[1].performClick()
        assertEquals(listOf("off"), did)
    }

    @Test
    fun `B4 signed off says plainly what does not work`() {
        compose.show("B4") { SignedOffScreen("SMITH 4821", HomeState.SignedOff(EndReason.SignedOff, 0), onSignOn = { did += "on" }) }
        compose.onNodeWithText("This phone cannot send or receive alarms.").assertIsDisplayed()
        compose.onNodeWithText("Sign on").performClick()
        assertEquals(listOf("on"), did)
    }

    @Test
    fun `B5 another phone took over, with the time in 24 hours`() {
        compose.show("B5") { SignedOffScreen("SMITH 4821", HomeState.SignedOff(EndReason.Replaced, AT), {}, now = AT) }
        compose.onNodeWithText("You signed on with another phone").assertIsDisplayed()
        compose.onNodeWithText("This happened at 14:35. If it was not you, tell your administrator now.").assertIsDisplayed()
    }

    @Test
    fun `every way a session can end is explained`() {
        val seen = EndReason.entries.filter { it != EndReason.SignedOff }.map { endedText(it, 0).first }
        assertEquals(seen.size, seen.toSet().size + 1) // Expired and unknown read the same.
    }

    @Test
    fun `E1 settings leave out what is not built`() {
        var moved = 0
        compose.show("E1") { SettingsScreen(session, SetupItem.entries.associateWith { true }, "0.1.0", oldApp = false, onPassword = {}, onButton = { moved++ }, onSetup = {}, onBack = {}) }
        compose.onNodeWithText("All 8 checks passed").assertIsDisplayed()
        compose.onNodeWithText("SOS button position").performClick()
        assertEquals(1, moved)
        assertEquals(0, compose.onAllNodesWithText("siren", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
    }
}
