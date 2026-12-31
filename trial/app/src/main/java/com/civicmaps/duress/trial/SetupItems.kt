package com.civicmaps.duress.trial

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/** One thing the tester must allow. [isOn] returns null when Android gives no way to check. */
class SetupItem(
    val label: String,
    val isOn: (Context) -> Boolean?,
    val permission: String? = null,
    val settings: ((Context) -> Intent)? = null,
)

private fun Context.has(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private fun packageUri(context: Context) = Uri.fromParts("package", context.packageName, null)

private fun page(action: String): (Context) -> Intent = { Intent(action, packageUri(it)) }

fun appDetails(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

/** Precise location comes before background location because Android refuses them the other way round. */
val setupItems = listOf(
    SetupItem(
        "Notifications", { it.has(Manifest.permission.POST_NOTIFICATIONS) },
        permission = Manifest.permission.POST_NOTIFICATIONS,
    ),
    SetupItem(
        "Precise location", { it.has(Manifest.permission.ACCESS_FINE_LOCATION) },
        permission = Manifest.permission.ACCESS_FINE_LOCATION,
    ),
    SetupItem(
        "Location: Allow all the time", { it.has(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
        permission = Manifest.permission.ACCESS_BACKGROUND_LOCATION,
    ),
    SetupItem(
        "Appear on top", { Settings.canDrawOverlays(it) },
        settings = page(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
    ),
    SetupItem(
        "Volume button access (Accessibility > Installed apps)",
        { context ->
            context.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == context.packageName }
        },
        settings = { Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
    ),
    SetupItem(
        "Full-screen notifications",
        { it.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() },
        settings = page(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT),
    ),
    SetupItem(
        "Do Not Disturb access",
        { it.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted },
        settings = { Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) },
    ),
    SetupItem(
        "Exact alarms (automatic)",
        { it.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() },
        settings = ::appDetails,
    ),
    SetupItem(
        "Unrestricted battery",
        { it.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(it.packageName) },
        settings = page(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS),
    ),
    SetupItem(
        "Battery > Background usage limits > Never auto sleeping apps: add this app",
        { null },
        settings = { Intent(Intent.ACTION_POWER_USAGE_SUMMARY) },
    ),
    SetupItem(
        "Install unknown apps", { it.packageManager.canRequestPackageInstalls() },
        settings = page(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
    ),
)
