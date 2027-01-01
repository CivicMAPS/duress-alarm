package com.civicmaps.duress.setup

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.net.Uri
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings
import com.civicmaps.duress.live.Notices

/** How to turn an item on: an Android question, or a settings page. */
sealed interface Ask {
    data class Permissions(val names: List<String>) : Ask
    /** [tap] replaces the item's own instructions when the usual page is not the one needed. */
    data class Page(val intent: Intent, val tap: String? = null) : Ask
}

enum class AfterAnswer { AskNext, Stay, OpenAppInfo }

object SetupChecks {
    /** Android's own Do Not Disturb page. Settings has no public name for it. */
    private const val DO_NOT_DISTURB = "android.settings.ZEN_MODE_SETTINGS"

    fun read(context: Context): Map<SetupItem, Boolean> = SetupItem.entries.associateWith { isOn(context, it) }

    private fun isOn(context: Context, item: SetupItem): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        return when (item) {
            SetupItem.Overlay -> Settings.canDrawOverlays(context)
            SetupItem.Notifications -> notifications.areNotificationsEnabled() && silenced(notifications) == null
            SetupItem.FullScreen -> notifications.canUseFullScreenIntent()
            SetupItem.Location -> context.has(ACCESS_FINE_LOCATION) && context.has(ACCESS_BACKGROUND_LOCATION) &&
                context.getSystemService(LocationManager::class.java).isLocationEnabled
            SetupItem.ExactAlarm -> context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
            SetupItem.DoNotDisturb -> notifications.isNotificationPolicyAccessGranted && letsAlarmsThrough(notifications)
            SetupItem.Battery -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
            SetupItem.InstallUpdates -> context.packageManager.canRequestPackageInstalls()
        }
    }

    /**
     * The kind of notification the officer has turned down, if any. Without a sound they miss "this phone
     * is not ready", and only the highest level lights up a locked phone. They are made at first sign-on.
     */
    private fun silenced(notifications: NotificationManager): String? =
        listOf(Notices.ATTENTION to NotificationManager.IMPORTANCE_DEFAULT, Notices.CODE_1 to NotificationManager.IMPORTANCE_HIGH)
            .firstOrNull { (channel, least) -> notifications.getNotificationChannel(channel).let { it != null && it.importance < least } }?.first

    /** An app cannot override Do Not Disturb, so the siren needs "Alarms" allowed in the officer's rules and in what is on now. */
    private fun letsAlarmsThrough(notifications: NotificationManager): Boolean {
        fun NotificationManager.Policy.alarms() = priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS != 0
        return notifications.notificationPolicy.alarms() && when (notifications.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_NONE -> false
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> notifications.consolidatedNotificationPolicy.alarms()
            else -> true
        }
    }

    @SuppressLint("BatteryLife") // Allowed for apps whose main job breaks without it, and this app is not on Google Play.
    fun ask(context: Context, item: SetupItem): Ask = when (item) {
        SetupItem.Overlay -> page(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        SetupItem.Notifications -> when {
            !context.has(POST_NOTIFICATIONS) -> Ask.Permissions(listOf(POST_NOTIFICATIONS))
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() -> Ask.Page(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, silenced(context.getSystemService(NotificationManager::class.java)) ?: Notices.ATTENTION),
                "Turn the switch on, then choose Alert, not Silent.",
            )
            // Granted but still off means the officer turned them off in settings, where Android does not ask again.
            else -> Ask.Page(appInfo(context))
        }
        SetupItem.FullScreen -> page(context, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
        // Android refuses "all the time" until precise location is allowed.
        SetupItem.Location -> when {
            !context.has(ACCESS_FINE_LOCATION) -> Ask.Permissions(listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
            !context.has(ACCESS_BACKGROUND_LOCATION) -> Ask.Permissions(listOf(ACCESS_BACKGROUND_LOCATION))
            else -> Ask.Page(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "Turn on Location for this phone.")
        }
        SetupItem.ExactAlarm -> Ask.Page(appInfo(context))
        SetupItem.DoNotDisturb ->
            if (context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted) Ask.Page(Intent(DO_NOT_DISTURB), "Tap Alarms & other interruptions, then turn on Alarms.")
            else Ask.Page(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        SetupItem.Battery -> page(context, Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        SetupItem.InstallUpdates -> page(context, Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
    }

    /** After Android's question. Once refused for good it shows nothing, so the app's own page is the only way. */
    fun afterAnswer(allowed: Boolean, itemOn: Boolean, canAskAgain: Boolean): AfterAnswer = when {
        itemOn -> AfterAnswer.Stay
        allowed -> AfterAnswer.AskNext
        canAskAgain -> AfterAnswer.Stay
        else -> AfterAnswer.OpenAppInfo
    }

    /** Android runs the work profile and Secure Folder as separate users. */
    fun inPersonalProfile(context: Context): Boolean = context.getSystemService(UserManager::class.java).isSystemUser

    fun appInfo(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, thisApp(context))

    private fun page(context: Context, action: String) = Ask.Page(Intent(action, thisApp(context)))
    private fun thisApp(context: Context) = Uri.fromParts("package", context.packageName, null)
    private fun Context.has(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED
}
