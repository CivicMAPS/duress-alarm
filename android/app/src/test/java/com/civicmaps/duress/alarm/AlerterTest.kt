package com.civicmaps.duress.alarm

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.os.VibratorManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.MainActivity
import com.civicmaps.duress.live.Notices
import com.civicmaps.duress.session.Session
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class AlerterTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val audio = app.getSystemService(AudioManager::class.java)
    private val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)
    private val notices = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val desk get() = app.desk
    private lateinit var alerter: Alerter

    @Before fun start() {
        ShadowSettings.setCanDrawOverlays(true)
        app.store.save(Session("t", "SMITH", "4821", "Example Council", "EXAMPLE"))
        Notices.channels(app)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
        alerter = Alerter(app, desk)
        phone(locked = false)
    }

    @After fun stop() {
        alerter.stop()
        desk.sessionEnded()
    }

    private fun phone(locked: Boolean, on: Boolean = !locked) {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(on)
    }
    private fun later(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private var revision = 0L
    private fun list(vararg alarms: Alarm) {
        desk.received(AlarmNews(++revision, alarms.toList()))
        alerter.show(desk.state.value)
    }
    private fun banner(): View? = overlays().singleOrNull()
    private fun level() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    private fun sounding() = vibrator.isVibrating && level() == audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
    private fun find(view: View?, text: String): View? = when {
        view is TextView && view.text.toString() == text -> view
        view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it), text) }
        else -> null
    }
    /** As Settings, Accessibility, Remove animations does. */
    private fun motion(scale: Float) = ReflectionHelpers.callStaticMethod<Unit>(ValueAnimator::class.java, "setDurationScale", ClassParameter.from(Float::class.javaPrimitiveType, scale))
    private fun opened(): List<String?> = generateSequence { shadowOf(app).nextStartedActivity }.map { it.component?.className }.toList()

    @Test
    fun `it sounds only for someone else's alarm that nobody here has answered`() {
        val mine = Own.Active(alarm("m", "SMITH", "p"), 1)
        fun sounds(vararg others: Alarm, own: Own? = null, telling: Set<String> = emptySet()) = shouldSound(DeskState(own, others.toList(), telling))
        assertFalse(sounds())
        assertTrue(sounds(alarm("b")))
        assertFalse(sounds(alarm("b", ended = Outcome.FalseAlarm)))
        assertFalse(sounds(alarm("b", responding = true)))
        assertFalse(sounds(alarm("b"), telling = setOf("b")))
        assertTrue("two, one answered", sounds(alarm("b"), alarm("c", responding = true)))
        for (own in listOf(mine, Own.Sending("p"), Own.Cancelling("p", Outcome.FalseAlarm))) assertFalse(sounds(alarm("b"), own = own))
        assertTrue("after your own has ended", sounds(alarm("b")))
    }

    @Test
    fun `in use, a banner shows over any app with the siren, and acknowledging stops both and opens the app`() {
        list(alarm("b", "JONES"))
        assertTrue(sounding())
        assertEquals("CODE 1 JONES 3307 needs help Acknowledge and respond", words(banner()!!))
        find(banner(), "Acknowledge and respond")!!.performClick()
        alerter.show(desk.state.value)
        assertEquals(setOf("b"), desk.state.value.telling)
        assertNull(banner())
        assertFalse(vibrator.isVibrating)
        assertEquals("the officer's own volume", 2, level())
        assertEquals(listOf(MainActivity::class.java.name), opened())
    }

    @Test
    fun `a second alarm is counted, and shown next once the first is answered`() {
        list(alarm("c", "TAYLOR"), alarm("b", "JONES"))
        assertTrue(words(banner()!!).startsWith("CODE 1 TAYLOR 3307 needs help. 1 more alarm"))
        desk.acknowledge("c")
        alerter.show(desk.state.value)
        assertTrue(words(banner()!!).startsWith("CODE 1 JONES 3307 needs help Ack"))
        assertTrue(sounding())
    }

    @Test
    fun `the banner changes between two reds, and stays solid when motion is reduced`() {
        list(alarm("b"))
        val strip = (banner() as BannerView).strip
        val first = strip.colour
        later(450)
        assertTrue(strip.colour != first)
        later(450)
        assertEquals(first, strip.colour)
        alerter.stop()
        ShadowSettings.setCanDrawOverlays(true)
        motion(0f)
        try {
            alerter.show(desk.state.value)
            val still = (banner() as BannerView).strip
            val before = still.colour
            later(450)
            assertEquals(before, still.colour)
        } finally {
            motion(1f)
        }
    }

    @Test
    fun `locked, it asks for the full screen, and opens it itself if that has not appeared`() {
        phone(locked = true)
        list(alarm("b", "JONES"))
        val n = notices.getNotification(Notices.ALARM)
        assertEquals("JONES 3307 needs help", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(LockedAlarmActivity::class.java.name, shadowOf(n.fullScreenIntent).savedIntent.component?.className)
        assertEquals("Acknowledge and respond", n.actions.single().title)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        later(1_400)
        assertEquals(emptyList<String>(), opened())
        later(200)
        assertEquals(listOf(LockedAlarmActivity::class.java.name), opened())
    }

    @Test
    fun `turning the screen off brings up the full screen instead`() {
        list(alarm("b"))
        phone(locked = true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        later(1_600)
        assertEquals(listOf(LockedAlarmActivity::class.java.name), opened())
        assertTrue(sounding())
    }

    @Test
    fun `without Appear on top the notification can acknowledge`() {
        ShadowSettings.setCanDrawOverlays(false)
        list(alarm("b"))
        assertNull(banner())
        val action = notices.getNotification(Notices.ALARM).actions.single().actionIntent
        AcknowledgeReceiver().onReceive(app, shadowOf(action).savedIntent)
        alerter.show(desk.state.value)
        assertEquals(setOf("b"), desk.state.value.telling)
        assertNull(notices.getNotification(Notices.ALARM))
    }

    @Test
    fun `the siren goes on without a connection, and stops when the alarm or the session ends`() {
        list(alarm("b"))
        desk.connected()
        alerter.show(desk.state.value)
        assertTrue(sounding())
        list(alarm("b", ended = Outcome.ThreatResolved))
        assertFalse(vibrator.isVibrating)
        list(alarm("c"))
        assertTrue(sounding())
        alerter.stop()
        assertFalse(vibrator.isVibrating)
        assertEquals(2, level())
    }

    @Test
    fun `the siren test lasts 3 seconds and shows no alarm`() {
        alerter.test()
        assertTrue(sounding())
        assertNull(banner())
        later(3_000)
        assertFalse(vibrator.isVibrating)
        assertEquals(2, level())
    }

    @Test
    fun `a real alarm takes over from a test, and your own silences it`() {
        alerter.test()
        later(1_000)
        list(alarm("b"))
        later(5_000)
        assertTrue(sounding())
        assertNotNull(banner())
        alerter.test()
        later(5_000)
        assertTrue("testing again does not stop a real one", sounding())
        list()
        alerter.test()
        desk.raise(Trigger.Button)
        alerter.show(desk.state.value)
        assertFalse(vibrator.isVibrating)
        alerter.test()
        assertFalse("never during your own alarm", vibrator.isVibrating)
    }

    private fun locked(check: (ActivityScenario<LockedAlarmActivity>) -> Unit) =
        ActivityScenario.launch<LockedAlarmActivity>(Intent(app as Context, LockedAlarmActivity::class.java)).use(check)

    @Test
    fun `the locked screen acknowledges without unlocking, and back does not close it`() {
        phone(locked = true)
        list(alarm("b", "JONES"))
        locked { screen ->
            compose.onNodeWithText("JONES").assertIsDisplayed()
            compose.onNodeWithText("CODE 1").assertIsDisplayed()
            compose.onRoot().captureRoboImage("build/screens/D2.png")
            screen.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            screen.onActivity { assertFalse(it.isFinishing) }
            compose.onNodeWithText("Acknowledge and respond").performClick()
            assertEquals(setOf("b"), desk.state.value.telling)
            compose.onNodeWithText("Telling JONES you are responding").assertIsDisplayed()
            compose.onRoot().captureRoboImage("build/screens/D2-telling.png")
            list(alarm("b", "JONES", responding = true))
            compose.waitForIdle()
            compose.onNodeWithText("You are responding").assertIsDisplayed()
            compose.onNodeWithText("Unlock to open the alarm").performClick()
            assertEquals(MainActivity::class.java.name, opened().last())
        }
    }

    @Test
    fun `the locked screen closes when the alarm ends or this officer raises one`() {
        phone(locked = true)
        list(alarm("b"))
        locked { screen ->
            list(alarm("b", ended = Outcome.FalseAlarm))
            compose.waitForIdle()
            screen.onActivity { assertTrue(it.isFinishing) }
        }
        list(alarm("c"))
        locked { screen ->
            desk.raise(Trigger.Volume)
            compose.waitForIdle()
            screen.onActivity { assertTrue(it.isFinishing) }
        }
    }
}
