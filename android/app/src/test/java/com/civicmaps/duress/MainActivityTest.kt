package com.civicmaps.duress

import androidx.compose.ui.test.onAllNodesWithText
import android.location.LocationManager
import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.civicmaps.duress.alarm.AlarmNews
import com.civicmaps.duress.alarm.CancelCheck
import com.civicmaps.duress.alarm.Outcome
import com.civicmaps.duress.alarm.Own
import com.civicmaps.duress.alarm.Trigger
import com.civicmaps.duress.alarm.alarm
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.os.SystemClock
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.location.installMap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import android.app.KeyguardManager
import androidx.compose.ui.test.onFirst
import org.junit.Assert.assertTrue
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
        app.desk.sessionEnded()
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

    @Test
    fun `during your own alarm the app opens on it, and cancelling needs a reason`() {
        app.store.save(session)
        app.desk.raise(Trigger.Button)
        open(MainActivity.SIGN_OFF)
        compose.onNodeWithText("Not sent yet").assertIsDisplayed()
        compose.onNodeWithText("Sign off?").assertDoesNotExist()
        compose.onNodeWithText("Sign off").assertDoesNotExist()
        compose.onNodeWithText("Cancel alarm").performClick()
        compose.onNodeWithText("Activated in error").performClick()
        val lock = shadowOf(app.getSystemService(KeyguardManager::class.java))
        lock.setIsDeviceSecure(true)
        compose.onNodeWithText("Confirm and cancel alarm").performClick()
        compose.waitForIdle()
        assertTrue("with a screen lock, the reason alone does not cancel", app.desk.state.value.own is Own.Sending)
        lock.setIsDeviceSecure(false)
        compose.onNodeWithText("Confirm and cancel alarm").performClick()
        compose.waitForIdle()
        assertEquals(Outcome.ActivatedInError, (app.desk.state.value.own as Own.Cancelling).outcome)
        compose.onNodeWithText("Not cancelled yet").assertIsDisplayed()
    }

    @Test
    fun `a colleague's alarm opens, can be left, and stays one tap away`() {
        app.store.save(session)
        open()
        app.desk.received(AlarmNews(1, listOf(alarm("b", "JONES"))))
        compose.waitForIdle()
        compose.onNodeWithText("Acknowledge and respond").performClick()
        assertEquals(setOf("b"), app.desk.state.value.telling)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("1 active alarm").performClick()
        compose.onAllNodesWithText("JONES 3307").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        scenario!!.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, Intent(app, MainActivity::class.java)) }
        compose.waitForIdle()
        compose.onAllNodesWithText("JONES 3307").onFirst().assertIsDisplayed()
    }

    @Test
    fun `a responder can turn location on, and get directions when there is a map app`() {
        app.store.save(session)
        app.desk.received(AlarmNews(1, listOf(alarm("b", "JONES", responding = true))))
        app.placed(mapOf("b" to Places(Fix(0.01, 0.0717, 8f, SystemClock.elapsedRealtime()))))
        open()
        compose.onNodeWithText("Within 8 m", substring = true).assertExists()
        compose.onNodeWithText("Open in Google Maps").assertDoesNotExist()
        compose.onNodeWithText("Fix now").performClick()
        assertTrue(ACCESS_FINE_LOCATION in shadowOf(app).nextStartedActivity.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")!!)
        scenario!!.close()
        app.installMap("com.google.android.apps.maps", "google.navigation")
        open()
        compose.onNodeWithText("Open in Google Maps").performClick()
        assertEquals("google.navigation:q=0.010000,0.071700&mode=d", shadowOf(app).nextStartedActivity.dataString)
    }

    @Test
    fun `only a passed check cancels the alarm`() {
        var passed = 0
        val answer = CancelCheck.answer { passed++ }
        answer.onAuthenticationFailed()
        answer.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, "")
        assertEquals(0, passed)
        answer.onAuthenticationSucceeded(null)
        assertEquals(1, passed)
    }
}
