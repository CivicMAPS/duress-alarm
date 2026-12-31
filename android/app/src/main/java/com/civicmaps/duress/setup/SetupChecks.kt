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
import android.net.Uri
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings

/** How to turn an item on: an Android question, or a settings page. */
sealed interface Ask {
    data class Permissions(val names: List<String>) : Ask
    data class Page(val intent: Intent) : Ask
}

enum class AfterAnswer { AskNext, Stay, OpenAppInfo }

object SetupChecks {
    fun read(context: Context): Map<SetupItem, Boolean> = SetupItem.entries.associateWith { isOn(context, it) }

    private fun isOn(context: Context, item: SetupItem): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        return when (item) {
            SetupItem.Overlay -> Settings.canDrawOverlays(context)
            SetupItem.Notifications -> notifications.areNotificationsEnabled()
            SetupItem.FullScreen -> notifications.canUseFullScreenIntent()
            SetupItem.Location -> context.has(ACCESS_FINE_LOCATION) && context.has(ACCESS_BACKGROUND_LOCATION)
            SetupItem.ExactAlarm -> context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
            SetupItem.DoNotDisturb -> notifications.isNotificationPolicyAccessGranted
            SetupItem.Battery -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
            SetupItem.InstallUpdates -> context.packageManager.canRequestPackageInstalls()
        }
    }

    @SuppressLint("BatteryLife") // Allowed for apps whose main job breaks without it, and this app is not on Google Play.
    fun ask(context: Context, item: SetupItem): Ask = when (item) {
        SetupItem.Overlay -> page(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        SetupItem.Notifications ->
            // Granted but still off means the officer turned them off in settings, where Android does not ask again.
            if (context.has(POST_NOTIFICATIONS)) Ask.Page(appInfo(context)) else Ask.Permissions(listOf(POST_NOTIFICATIONS))
        SetupItem.FullScreen -> page(context, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
        // Android refuses "all the time" until precise location is allowed.
        SetupItem.Location -> Ask.Permissions(
            if (context.has(ACCESS_FINE_LOCATION)) listOf(ACCESS_BACKGROUND_LOCATION) else listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION),
        )
        SetupItem.ExactAlarm -> Ask.Page(appInfo(context))
        SetupItem.DoNotDisturb -> Ask.Page(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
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
