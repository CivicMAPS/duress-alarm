package com.civicmaps.duress.setup

import com.civicmaps.duress.live.Notices
import android.provider.Settings
import android.location.LocationManager
import android.app.NotificationManager
import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Application
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SetupTest {
    private val app = RuntimeEnvironment.getApplication()
    private val on = SetupItem.entries.associateWith { true }
    private fun off(vararg items: SetupItem) = on + items.associateWith { false }

    @Test
    fun `the keys are the server's`() {
        val source = File("../../server/src/readiness.ts").readText()
        val keys = Regex("""SETUP_KEYS = \[([^\]]+)]""").find(source)!!.groupValues[1]
        assertEquals(Regex("'(\\w+)'").findAll(keys).map { it.groupValues[1] }.toSet(), SetupItem.entries.map { it.key }.toSet())
    }

    @Test
    fun `setup opens at the first unfinished item`() {
        val m = SetupModel(off(SetupItem.Location, SetupItem.Battery))
        assertNull(m.step)
        m.begin()
        assertEquals(SetupItem.Location, m.step)
    }

    @Test
    fun `coming back with the check passed moves on, and otherwise stays`() {
        val m = SetupModel(off(SetupItem.Location, SetupItem.Battery)).apply { begin() }
        m.returned(off(SetupItem.Location, SetupItem.Battery))
        assertEquals(SetupItem.Location, m.step)
        m.returned(off(SetupItem.Battery))
        assertEquals(SetupItem.Battery, m.step)
        m.returned(on)
        assertNull(m.step)
        assertTrue(m.finished)
    }

    @Test
    fun `do this later skips one item, leaves it off and still finishes`() {
        val m = SetupModel(off(SetupItem.Overlay, SetupItem.Battery)).apply { begin() }
        m.later()
        assertEquals(SetupItem.Battery, m.step)
        assertEquals(false, m.checks[SetupItem.Overlay])
        m.returned(off(SetupItem.Overlay))
        assertTrue(m.finished)
    }

    @Test
    fun `a setting turned off behind us is not passed over`() {
        val m = SetupModel(off(SetupItem.Battery)).apply { begin() }
        m.returned(off(SetupItem.Overlay))
        assertEquals(SetupItem.Overlay, m.step)
    }

    @Test
    fun `back returns to the list, and starting again offers skipped items`() {
        val m = SetupModel(off(SetupItem.Overlay, SetupItem.Battery)).apply { begin(); later(); back() }
        assertNull(m.step)
        assertFalse(m.finished)
        m.begin()
        assertEquals(SetupItem.Overlay, m.step)
    }

    @Test
    fun `precise location is asked for before all the time`() {
        assertEquals(Ask.Permissions(listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)), SetupChecks.ask(app, SetupItem.Location))
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        assertEquals(Ask.Permissions(listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)), SetupChecks.ask(app, SetupItem.Location))
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION)
        assertEquals(Ask.Permissions(listOf(ACCESS_BACKGROUND_LOCATION)), SetupChecks.ask(app, SetupItem.Location))
    }

    @Test
    fun `approximate location all the time still counts as off`() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        assertEquals(false, SetupChecks.read(app)[SetupItem.Location])
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION)
        assertEquals(true, SetupChecks.read(app)[SetupItem.Location])
    }

    @Test
    fun `after a question, the next one follows, or the app's page once Android stops asking`() {
        assertEquals(AfterAnswer.AskNext, SetupChecks.afterAnswer(allowed = true, itemOn = false, canAskAgain = false))
        assertEquals(AfterAnswer.Stay, SetupChecks.afterAnswer(allowed = true, itemOn = true, canAskAgain = false))
        assertEquals(AfterAnswer.Stay, SetupChecks.afterAnswer(allowed = false, itemOn = false, canAskAgain = true))
        assertEquals(AfterAnswer.OpenAppInfo, SetupChecks.afterAnswer(allowed = false, itemOn = false, canAskAgain = false))
    }

    @Test
    fun `every item has a check, and a page to open that names this app`() {
        assertEquals(SetupItem.entries.toSet(), SetupChecks.read(app).keys)
        for (item in SetupItem.entries) when (val ask = SetupChecks.ask(app, item)) {
            is Ask.Permissions -> assertTrue(item == SetupItem.Location || ask.names == listOf(POST_NOTIFICATIONS))
            is Ask.Page -> if (item != SetupItem.DoNotDisturb) assertEquals(app.packageName, ask.intent.data?.schemeSpecificPart)
        }
    }

    private val locations = app.getSystemService(LocationManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private fun action(item: SetupItem) = (SetupChecks.ask(app, item) as Ask.Page).intent.action

    @Test
    fun `location switched off for the whole phone counts as off, and opens that switch`() {
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        shadowOf(locations).setLocationEnabled(false)
        assertEquals(false, SetupChecks.read(app)[SetupItem.Location])
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, action(SetupItem.Location))
    }

    @Test
    fun `silenced alerts count as off, and open their own page`() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        Notices.channels(app)
        assertEquals(true, SetupChecks.read(app)[SetupItem.Notifications])
        for (level in listOf(NotificationManager.IMPORTANCE_NONE, NotificationManager.IMPORTANCE_LOW)) {
            notifications.getNotificationChannel("attention").importance = level
            assertEquals(false, SetupChecks.read(app)[SetupItem.Notifications])
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, action(SetupItem.Notifications))
        }
    }

    private fun rules(vararg categories: Int) = NotificationManager.Policy(categories.sum(), 0, 0)
    private val alarmsAllowed = rules(NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS)
    private fun sirenCanSound() = SetupChecks.read(app)[SetupItem.DoNotDisturb]

    @Test
    fun `Do Not Disturb passes only while it lets alarms through, by its rules and right now`() {
        notifications.notificationPolicy = alarmsAllowed
        assertEquals("no access, so nobody can tell", false, sirenCanSound())
        assertEquals(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, action(SetupItem.DoNotDisturb))
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        assertEquals(true, sirenCanSound())
        notifications.notificationPolicy = rules()
        assertEquals("would block the next time it turns on", false, sirenCanSound())
        val ask = SetupChecks.ask(app, SetupItem.DoNotDisturb) as Ask.Page
        assertEquals("android.settings.ZEN_MODE_SETTINGS", ask.intent.action)
        assertEquals("Tap Alarms & other interruptions, then turn on Alarms.", ask.tap)
        notifications.notificationPolicy = alarmsAllowed
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        shadowOf(notifications).setConsolidatedNotificationPolicy(rules())
        assertEquals("another app's or a schedule's rules block it now", false, sirenCanSound())
        shadowOf(notifications).setConsolidatedNotificationPolicy(alarmsAllowed)
        assertEquals(true, sirenCanSound())
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        assertEquals("total silence", false, sirenCanSound())
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        assertEquals(true, sirenCanSound())
    }

    @Test
    fun `a silenced alarm channel counts as off, and opens its own page`() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        Notices.channels(app)
        notifications.getNotificationChannel(Notices.CODE_1).importance = NotificationManager.IMPORTANCE_DEFAULT
        assertEquals(false, SetupChecks.read(app)[SetupItem.Notifications])
        assertEquals(Notices.CODE_1, (SetupChecks.ask(app, SetupItem.Notifications) as Ask.Page).intent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }
}
