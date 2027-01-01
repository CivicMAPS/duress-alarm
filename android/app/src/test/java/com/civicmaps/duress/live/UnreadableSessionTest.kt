package com.civicmaps.duress.live

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.OfflineApp
import com.civicmaps.duress.session.Session
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Starts with a session file that cannot be read, as when the phone's key store is not ready. */
class UnreadableApp : OfflineApp() {
    override fun onCreate() {
        File(noBackupFilesDir, "session").writeText("not readable")
        super.onCreate()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = UnreadableApp::class)
class UnreadableSessionTest {
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val manager = app.getSystemService(NotificationManager::class.java)
    private fun title() = shadowOf(manager).allNotifications.firstOrNull()?.extras?.getString(Notification.EXTRA_TITLE)
    private fun check() = StartReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))

    @Test
    fun `the officer is told once, and it is tried again`() {
        check()
        assertEquals("Open Duress to check you are signed on", title())
        assertNotNull(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.firstOrNull())
        manager.cancelAll()
        check()
        assertNull(title())
    }

    @Test
    fun `signing on puts the notice away`() {
        check()
        app.store.save(Session("t", "SMITH", "4821", "Example Council", "EXAMPLE"))
        check()
        assertNull(title())
    }
}
