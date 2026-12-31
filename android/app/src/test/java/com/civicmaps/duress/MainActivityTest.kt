package com.civicmaps.duress

import androidx.compose.ui.test.onAllNodesWithText
import android.location.LocationManager
import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class MainActivityTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val session = Session("t", "SMITH", "4821", "Example Council", "EXAMPLE")

    private var scenario: ActivityScenario<MainActivity>? = null

    private fun open(action: String? = null) {
        scenario = ActivityScenario.launch(Intent(app, MainActivity::class.java).setAction(action))
    }

    @After fun close() {
        scenario?.close()
    }

    @Test
    fun `a first start asks for sign on, then goes to setup`() {
        open()
        compose.onNodeWithText("Organisation code").assertDoesNotExist() // Read out as part of its field.
        compose.onNodeWithContentDescription("Organisation code").assertIsDisplayed()
        app.store.save(session)
        compose.waitForIdle()
        compose.onNodeWithText("Set up this phone").assertIsDisplayed()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Open settings").assertIsDisplayed()
    }

    @Test
    fun `signing off asks, then says alarms are off, then offers sign on with the number kept`() {
        app.store.save(session)
        open(MainActivity.SIGN_OFF)
        compose.onNodeWithText("Sign off?").assertIsDisplayed()
        compose.onNodeWithText("Stay signed on").performClick()
        compose.onNodeWithText("Not ready").assertIsDisplayed()
        app.signOff()
        compose.waitForIdle()
        assertNull(app.store.current.value)
        compose.onNodeWithText("Alarms are off").assertIsDisplayed()
        compose.onNodeWithText("Sign on").performClick()
        compose.onNodeWithContentDescription("Email or officer number").assertIsDisplayed()
        compose.onNodeWithText("4821").assertIsDisplayed()
    }

    @Test
    fun `being replaced while in settings leaves settings`() {
        app.store.save(session)
        open()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Change password").performClick()
        compose.onNodeWithContentDescription("Current password").assertIsDisplayed()
        app.store.clear(EndReason.Replaced)
        compose.waitForIdle()
        compose.onNodeWithText("You signed on with another phone").assertIsDisplayed()
    }

    @Test
    fun `fix now opens the first setting that is off`() {
        app.store.save(session)
        open()
        compose.onNodeWithText("Fix now").performClick()
        compose.onNodeWithText("Open settings").performClick()
        val opened = generateSequence { shadowOf(app).nextStartedActivity }.mapNotNull { it.action }.last()
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, opened)
    }

    @Test
    fun `the reminder's sign off asks every time, and only then`() {
        app.store.save(session)
        open(MainActivity.SIGN_OFF)
        compose.onNodeWithText("Stay signed on").performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Sign off?").assertDoesNotExist()
        val again = Intent(app, MainActivity::class.java).setAction(MainActivity.SIGN_OFF)
        scenario!!.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, again) }
        compose.waitForIdle()
        compose.onNodeWithText("Sign off?").assertIsDisplayed()
    }

    @Test
    fun `setup says to turn location on when the whole phone has it off`() {
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        app.store.save(session)
        open()
        compose.onNodeWithText("Fix now").performClick()
        while (compose.onAllNodesWithText("Let colleagues find you").fetchSemanticsNodes().isEmpty()) compose.onNodeWithText("Do this later").performClick()
        compose.onNodeWithText("Turn on Location for this phone.").assertExists()
    }
}
