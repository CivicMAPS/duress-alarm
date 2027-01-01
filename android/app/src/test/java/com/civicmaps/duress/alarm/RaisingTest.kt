package com.civicmaps.duress.alarm

import android.os.SystemClock
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.location.Coming
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.Way
import com.civicmaps.duress.session.Session
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWindowManagerImpl

/** Every view this app has over other apps, in the order shown. */
fun overlays(): List<View> = Shadow.extract<ShadowWindowManagerImpl>(
    RuntimeEnvironment.getApplication().getSystemService(WindowManager::class.java),
).views

fun words(view: View): String = when (view) {
    is android.view.ViewGroup -> (0 until view.childCount).joinToString(" ") { words(view.getChildAt(it)) }.trim()
    is android.widget.TextView -> view.text.toString()
    else -> view.contentDescription?.toString().orEmpty()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class RaisingTest {
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)
    private var opened = 0
    private val desk get() = app.desk
    private lateinit var raising: Raising

    @Before fun start() {
        ShadowSettings.setCanDrawOverlays(true)
        app.store.save(Session("t", "SMITH", "4821", "Example Council", "EXAMPLE"))
        raising = Raising(app, desk) { opened++ }
        raising.start()
    }

    @After fun stop() {
        raising.stop()
        desk.sessionEnded()
    }

    private val button get() = overlays().first { it is SosView }
    private fun popup() = overlays().filterNot { it is SosView || it is RingView }.map(::words).firstOrNull()
    private fun later(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun touch(action: Int, x: Float = 30f, y: Float = 30f) {
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, action, x, y, 0).let { button.dispatchTouchEvent(it); it.recycle() }
    }
    private fun press(direction: Int = -1) {
        raising.keys.onKey(direction)
        raising.keys.onKey(0)
    }

    private val id = "p"
    private fun active(vararg responders: String, others: Int? = 3) =
        DeskState(Own.Active(alarm("a", "SMITH", id, responders = responders.map { Responder(it, it, "2027-01-01T04:36:20Z") }, others = others)))

    @Test
    fun `holding for a second raises an alarm, with a ring while holding`() {
        touch(MotionEvent.ACTION_DOWN)
        later(900)
        assertTrue(overlays().any { it is RingView })
        assertNull(desk.state.value.own)
        later(200)
        assertTrue(desk.state.value.own is Own.Sending)
        assertFalse(overlays().any { it is RingView })
    }

    @Test
    fun `letting go early raises nothing and says to hold`() {
        touch(MotionEvent.ACTION_DOWN)
        later(600)
        touch(MotionEvent.ACTION_UP)
        later(1000)
        assertNull(desk.state.value.own)
        assertEquals("Hold for SOS", ShadowToast.getTextOfLatestToast())
        assertFalse(overlays().any { it is RingView })
    }

    @Test
    fun `a screen reader can raise an alarm with a named action`() {
        val node = button.createAccessibilityNodeInfo()
        val action = node.actionList.single { it.label == "Send SOS alarm" }
        button.performAccessibilityAction(action.id, null)
        assertTrue(desk.state.value.own is Own.Sending)
        assertEquals(AccessibilityNodeInfo.ACTION_LONG_CLICK, action.id)
    }

    @Test
    fun `dragging keeps its new place after a restart, and settings bring it back`() {
        fun at() = (button.layoutParams as WindowManager.LayoutParams).let { it.x to it.y }
        val home = at()
        assertTrue("starts at the right edge", home.first > 800)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_MOVE, -900f, 500f)
        later(1200)
        touch(MotionEvent.ACTION_UP, -900f, 500f)
        assertNull("a drag is no alarm", desk.state.value.own)
        assertEquals(0, at().first)
        val moved = at()
        raising.stop()
        raising.start()
        assertEquals(moved, at())
        ButtonPlace(app).reset()
        raising.start()
        assertEquals(home, at())
    }

    @Test
    fun `it stays on the screen when the phone is turned`() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land-480dpi")
        raising.start()
        val at = button.layoutParams as WindowManager.LayoutParams
        assertTrue("${at.x}, ${at.y}", at.x in 2000..(844 * 3 - at.width) && at.y in 0..(390 * 3 - at.height))
    }

    @Test
    fun `volume down three times raises an alarm`() {
        press()
        press()
        raising.keys.onKey(-1)
        raising.keys.onKey(-1) // Held down: one press.
        assertTrue(desk.state.value.own is Own.Sending)
    }

    @Test
    fun `volume down does nothing while a colleague's siren sounds, but the button does`() {
        desk.received(AlarmNews(1, listOf(alarm("b"))))
        repeat(4) { press() }
        assertNull(desk.state.value.own)
        touch(MotionEvent.ACTION_DOWN)
        later(1100)
        assertTrue(desk.state.value.own is Own.Sending)
    }

    @Test
    fun `presses made to quieten a siren do not count after it stops`() {
        desk.received(AlarmNews(1, listOf(alarm("b"))))
        repeat(2) { press() }
        desk.received(AlarmNews(2, emptyList()))
        press()
        assertNull(desk.state.value.own)
    }

    @Test
    fun `while it is not sent it buzzes and says so, and a quick answer skips that`() {
        raising.show(DeskState(Own.Sending(id)))
        assertEquals("SENDING", button.contentDescription.toString().substringBefore("."))
        assertNull(popup())
        later(1600)
        assertEquals("Not sent yet Still trying. Use your radio if you can.", popup())
        assertEquals(listOf(0L, 1000L, 4000L), vibrator.pattern.toList())
        assertEquals(0, vibrator.repeat)
        raising.show(active())
        assertNull(popup())
        assertEquals("SENT", button.contentDescription.toString().substringBefore("."))
        assertEquals(listOf(0L, 120L, 120L, 120L), vibrator.pattern.toList())
        assertEquals(-1, vibrator.repeat)
    }

    @Test
    fun `it says when nobody else can hear the alarm`() {
        raising.show(DeskState(Own.Sending(id)))
        raising.show(active(others = 0))
        assertEquals("Sent, but no other phone can sound Use your radio.", popup())
    }

    @Test
    fun `it also says so when that happens later, unless someone is coming`() {
        raising.show(DeskState(Own.Sending(id)))
        raising.show(active())
        raising.show(active(others = 0))
        assertEquals("No other phone can sound your alarm Use your radio.", popup())
        later(16_000)
        raising.show(active(others = 0))
        assertNull("told once", popup())
        raising.show(active("JONES"))
        later(8_000)
        raising.show(active("JONES", others = 0))
        assertNull(popup())
    }

    @Test
    fun `while a cancel is being sent the button still offers help`() {
        raising.show(active())
        raising.show(DeskState(Own.Cancelling(id, Outcome.FalseAlarm)))
        assertEquals("SOS button. Hold for one second.", button.contentDescription)
    }

    @Test
    fun `an alarm that ended while this phone was away is told`() {
        raising.show(active())
        raising.show(DeskState(ended = alarm("a", "SMITH", id).copy(endedAt = "")))
        assertEquals("Your alarm has ended Hold the SOS button if you still need help.", popup())
    }

    @Test
    fun `each colleague who responds is told once`() {
        raising.show(DeskState(Own.Sending(id)))
        raising.show(active())
        raising.show(active("JONES"))
        assertEquals("JONES JONES is responding Tap to see who is coming.", popup())
        assertEquals("1 responding", button.contentDescription.toString().substringBefore("."))
        later(8000)
        assertNull(popup())
        raising.show(active("JONES"))
        assertNull(popup())
        raising.show(active("TAYLOR", "JONES"))
        assertTrue(popup()!!.startsWith("TAYLOR"))
    }

    @Test
    fun `C5 the distance joins the news about a colleague as soon as it is known, without showing it longer`() {
        raising.show(active())
        raising.distances(mapOf("JONES" to Coming(1_900, 0, Fix(0.0, 0.0, 5f, 0))))
        assertNull("only with news", popup())
        raising.distances(emptyMap())
        raising.show(active("JONES"))
        later(4_000)
        raising.distances(mapOf("JONES" to Coming(1_900, SystemClock.elapsedRealtime() - 31_000, Fix(0.0, 0.0, 5f, 0))))
        assertEquals("not an old one", "JONES JONES is responding Tap to see who is coming.", popup())
        raising.distances(mapOf("JONES" to Coming(1_900, SystemClock.elapsedRealtime(), Fix(0.0, 0.0, 5f, 0))))
        assertEquals("JONES JONES is responding 1.9 km away. Tap to see who is coming.", popup())
        raising.distances(mapOf("JONES" to Coming(1_900, SystemClock.elapsedRealtime(), Fix(0.0, 0.0, 5f, 0), Way(360, 2_900, walk = false))))
        assertEquals("JONES JONES is responding 6 min away. Tap to see who is coming.", popup())
        later(3_100)
        assertNull(popup())
        raising.distances(mapOf("JONES" to Coming(1_800, 0, Fix(0.0, 0.0, 5f, 0))))
        assertNull(popup())
    }

    @Test
    fun `an alarm that was already running when the app started is not announced again`() {
        raising.show(active("JONES"))
        assertNull(popup())
        assertFalse(vibrator.isVibrating)
    }

    @Test
    fun `an administrator closing the alarm is told, your own cancel is not`() {
        raising.show(active())
        raising.show(DeskState(ended = alarm("a", "SMITH", id, ended = Outcome.ClosedByAdministrator)))
        assertEquals("An administrator closed your alarm Hold the SOS button if you still need help.", popup())
        assertEquals("SOS", button.contentDescription.toString().substringBefore(" "))
        raising.show(active())
        raising.show(DeskState(ended = alarm("a", "SMITH", id, ended = Outcome.FalseAlarm)))
        assertNull(popup())
    }

    @Test
    fun `during an alarm the button opens it`() {
        desk.raise(Trigger.Button)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        assertEquals(1, opened)
    }

    @Test
    fun `the button appears once Appear on top is allowed`() {
        raising.stop()
        ShadowSettings.setCanDrawOverlays(false)
        raising.start()
        assertTrue(overlays().isEmpty())
        raising.show(DeskState(Own.Sending(id)))
        later(1600)
        assertTrue(overlays().isEmpty())
        ShadowSettings.setCanDrawOverlays(true)
        raising.start()
        assertTrue(overlays().any { it is SosView })
    }
}
