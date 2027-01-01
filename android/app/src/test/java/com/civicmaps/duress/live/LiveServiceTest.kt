package com.civicmaps.duress.live

import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock
import android.os.SystemClock
import android.net.ConnectivityManager
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.VibratorManager
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.alarm.AlarmNews
import com.civicmaps.duress.alarm.Responder
import com.civicmaps.duress.alarm.SosView
import com.civicmaps.duress.alarm.Trigger
import com.civicmaps.duress.alarm.alarm
import com.civicmaps.duress.alarm.overlays
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveServiceTest {
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val notices = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val session = Session("t", "SMITH", "4821", "Example Council", "EXAMPLE")

    @Before fun signOn() = app.store.save(session)

    @After fun endAlarm() {
        app.desk.sessionEnded()
    }

    private fun start(): ServiceController<LiveService> {
        val before = app.live.state.value
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        val service = Robolectric.buildService(LiveService::class.java).create().startCommand(0, 1)
        // The connection starts on another thread and notes the time. Wait for it, or a test that moves
        // the clock on can have it note a later time, and the loss of connection then seems new.
        val giveUp = System.nanoTime() + 10_000_000_000
        while (app.live.state.value == before) {
            check(System.nanoTime() < giveUp) { "The connection did not start." }
            Thread.sleep(1)
        }
        ShadowLooper.idleMainLooper()
        return service
    }

    private fun afterCheck() = ShadowLooper.idleMainLooper(66, java.util.concurrent.TimeUnit.SECONDS)
    private fun title(id: Int): String? = notices.getNotification(id)?.extras?.getString(Notification.EXTRA_TITLE)

    @Test
    fun `no test can reach a real server`() = assertEquals("localhost", app.server.host)

    @Test
    fun `nobody signed on starts nothing`() {
        app.store.clear(EndReason.SignedOff)
        LiveService.check(app)
        assertNull(shadowOf(app).nextStartedService)
        assertNull(alarms.scheduledAlarms.firstOrNull())
    }

    @Test
    fun `checking starts the service and sets the next check first`() {
        StartReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(LiveService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        val alarm = shadowOf(alarms.scheduledAlarms.first().operation).savedIntent
        StartReceiver().onReceive(app, alarm)
        assertNotNull("the 15-minute alarm works too", shadowOf(app).nextStartedService)
    }

    @Test
    fun `a problem is told once`() {
        val service = start()
        afterCheck()
        assertEquals("This phone is not ready", title(Notices.PROBLEM))
        app.getSystemService(NotificationManager::class.java).cancel(Notices.PROBLEM)
        service.startCommand(0, 2)
        afterCheck()
        assertNull(title(Notices.PROBLEM))
    }

    @Test
    fun `after 12 hours it reminds once and does not sign off`() {
        app.store.save(session, System.currentTimeMillis() - Duration.ofHours(12).toMillis() - 1000)
        val service = start()
        afterCheck()
        assertEquals("Still signed on after 12 hours", title(Notices.REMINDER))
        StayOnReceiver().onReceive(app, Intent())
        assertNull(title(Notices.REMINDER))
        service.startCommand(0, 2)
        afterCheck()
        assertNull(title(Notices.REMINDER))
        assertNotNull(app.store.current.value)
    }

    @Test
    fun `being replaced sounds a notification, stops the service and the checks`() {
        val service = start()
        app.store.clear(EndReason.Replaced)
        ShadowLooper.idleMainLooper()
        assertEquals("Alarms are off. You signed on with another phone", title(4))
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertNull(alarms.scheduledAlarms.firstOrNull())
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(notices.getNotification(4).channelId)
        assertTrue(channel.shouldVibrate() && channel.importance == NotificationManager.IMPORTANCE_HIGH)
    }

    @Test
    fun `signing off yourself is silent`() {
        start()
        app.store.clear(EndReason.SignedOff)
        ShadowLooper.idleMainLooper()
        assertNull(title(4))
    }

    @Test
    fun `a service Android restarts later does not repeat old news`() {
        app.store.clear(EndReason.Replaced)
        val service = start()
        assertNull(title(4))
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun `no notification says who is signed on`() {
        start()
        afterCheck()
        for (n in notices.allNotifications) {
            val words = "${n.extras.getString(Notification.EXTRA_TITLE)} ${n.extras.getString(Notification.EXTRA_TEXT)}"
            assertTrue(words, "SMITH" !in words && "4821" !in words)
        }
    }

    @Test
    fun `the phone stays awake for the first tries after losing the server, and when a network appears`() {
        val service = Robolectric.buildService(LiveService::class.java).create()
        ShadowLooper.idleMainLooper()
        val lock = ShadowPowerManager.getLatestWakeLock()
        assertTrue("a lost connection", lock != null && lock.isHeld)
        // The connection starts on another thread, which can renew the lock once.
        repeat(3) { if (lock.isHeld) ShadowLooper.idleMainLooper(61, java.util.concurrent.TimeUnit.SECONDS) }
        assertTrue("not for ever", !lock.isHeld)
        val callbacks = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
        callbacks.single().onAvailable(ShadowNetwork.newInstance(7))
        assertTrue("a new network", lock.isHeld)
        service.destroy()
        assertTrue(!lock.isHeld)
    }

    @Test
    fun `when Android refuses to restart the service, the app survives and the next check is set`() {
        val service = Robolectric.buildService(LiveService::class.java)
        shadowOf(service.get()).setThrowInStartForeground(IllegalStateException("not allowed"))
        service.create().startCommand(0, 1)
        assertNotNull(alarms.scheduledAlarms.firstOrNull())
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    @Test
    fun `the next check does not depend on the phone's clock being right`() {
        LiveService.check(app)
        val alarm = alarms.scheduledAlarms.single()
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, alarm.type)
        assertTrue(alarm.triggerAtMs - SystemClock.elapsedRealtime() in 1..15 * 60_000L)
    }

    private fun text(id: Int): String? = notices.getNotification(id)?.extras?.getString(Notification.EXTRA_TEXT)

    @Test
    fun `the SOS button is there while signed on and gone after`() {
        ShadowSettings.setCanDrawOverlays(true)
        start()
        assertTrue(overlays().any { it is SosView })
        app.store.clear(EndReason.SignedOff)
        ShadowLooper.idleMainLooper()
        assertTrue(overlays().isEmpty())
    }

    @Test
    fun `an alarm keeps the phone awake until it is sent, and its notification opens it without naming anyone`() {
        val service = start()
        app.desk.raise(Trigger.Button)
        ShadowLooper.idleMainLooper()
        assertEquals("Your alarm is not sent yet", title(Notices.RUNNING))
        assertEquals("Still trying. Use your radio if you can.", text(Notices.RUNNING))
        assertTrue(service.get().awakeForAlarm)
        app.desk.sessionEnded()
        app.desk.received(AlarmNews(1, listOf(alarm("a", "SMITH", "p", responders = listOf(Responder("JONES", "3307", "x"))))))
        ShadowLooper.idleMainLooper()
        assertEquals("Your alarm is active", title(Notices.RUNNING))
        assertEquals("1 responding. Tap to see who is coming.", text(Notices.RUNNING))
        val public = notices.getNotification(Notices.RUNNING).publicVersion
        assertEquals("a locked phone must not show an alarm", "Signed on", public.extras.getString(Notification.EXTRA_TITLE))
        assertFalse(service.get().awakeForAlarm)
        app.desk.received(AlarmNews(2, emptyList()))
        ShadowLooper.idleMainLooper()
        assertEquals("Signed on", title(Notices.RUNNING))
    }

    @Test
    fun `losing the session before the alarm was sent says so`() {
        start()
        app.desk.raise(Trigger.Button)
        app.store.clear(EndReason.Replaced)
        ShadowLooper.idleMainLooper()
        assertEquals("Your alarm was not sent", title(Notices.NOT_SENT))
        assertNull(app.desk.state.value.own)
    }

    @Test
    fun `signing off is refused during your own alarm`() {
        app.desk.raise(Trigger.Button)
        app.signOff()
        assertNotNull(app.store.current.value)
    }

    @Test
    fun `a colleague's alarm sounds, keeps the phone awake, and ends with the session`() {
        val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)
        val service = start()
        app.desk.received(AlarmNews(1, listOf(alarm("b"))))
        ShadowLooper.idleMainLooper()
        assertTrue(vibrator.isVibrating && service.get().awakeForAlarm)
        app.store.clear(EndReason.Replaced)
        ShadowLooper.idleMainLooper()
        assertFalse(vibrator.isVibrating || service.get().awakeForAlarm)
    }

    @Test
    fun `settings can test the siren`() {
        val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)
        val service = start()
        LiveService.testSiren(app)
        service.get().onStartCommand(generateSequence { shadowOf(app).nextStartedService }.last(), 0, 2)
        assertTrue(vibrator.isVibrating)
    }

    @Test
    fun `a change to Do Not Disturb is reported at once`() {
        start()
        generateSequence { shadowOf(app).nextStartedService }.toList()
        for (change in listOf(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED, NotificationManager.ACTION_NOTIFICATION_POLICY_CHANGED, NotificationManager.ACTION_CONSOLIDATED_NOTIFICATION_POLICY_CHANGED)) {
            app.sendBroadcast(Intent(change))
            ShadowLooper.idleMainLooper()
            assertEquals(change, LiveService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        }
    }
}
