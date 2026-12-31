package com.civicmaps.duress.live

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import java.time.Duration
import org.junit.Assert.assertEquals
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

    private fun start(): ServiceController<LiveService> = Robolectric.buildService(LiveService::class.java).create().startCommand(0, 1).also { ShadowLooper.idleMainLooper() }
    private fun afterCheck() = ShadowLooper.idleMainLooper(66, java.util.concurrent.TimeUnit.SECONDS)
    private fun title(id: Int): String? = notices.getNotification(id)?.extras?.getString(Notification.EXTRA_TITLE)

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
}
