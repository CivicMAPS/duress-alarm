package com.civicmaps.duress.setup

import androidx.annotation.DrawableRes
import com.civicmaps.duress.R

/**
 * The phone settings an alarm depends on, in the order setup asks for them. [key] is the server's
 * name for it (server/src/readiness.ts).
 */
enum class SetupItem(
    val key: String,
    @param:DrawableRes val icon: Int,
    val title: String,
    val purpose: String,
    val heading: String,
    val why: String,
    val tap: String,
    /** Shown on the home screen while it is off, with what that means in an emergency. */
    val off: String,
    val effect: String,
    val note: String? = null,
    /** Android greys this switch out for apps that did not come from a store. */
    val canBeGrey: Boolean = false,
) {
    Overlay(
        "overlay", R.drawable.ic_layers, "Appear on top", "SOS button and banner",
        "Keep the SOS button in reach", "The SOS button and the alarm banner must show over other apps.",
        "Find Duress in the list, then turn its switch on.",
        "Appear on top is off", "The SOS button may not show", canBeGrey = true,
    ),
    Notifications(
        "notifications", R.drawable.ic_bell, "Notifications", "Alarm alerts",
        "Hear about alarms", "Alarms from your colleagues arrive as notifications.",
        "Tap Allow.",
        "Notifications are off", "You may not hear about an alarm",
    ),
    FullScreen(
        "fullScreen", R.drawable.ic_smartphone, "Full-screen alerts", "Alarm on a locked phone",
        "Show alarms on a locked phone", "An alarm must light up the screen while your phone is locked.",
        "Turn the switch on.",
        "Full-screen alerts are off", "An alarm may not light up a locked phone", canBeGrey = true,
    ),
    Location(
        "location", R.drawable.ic_map_pin, "Location all the time", "Only read during an alarm",
        "Let colleagues find you", "An alarm can start while another app is open, so Android needs this set to all the time.",
        "Keep precise location on and tap While using the app. Then choose Allow all the time.",
        "Location is not on all the time", "Colleagues may not be able to find you",
        note = "Location is read only while an alarm is active. Colleagues see it then, and it is deleted when the alarm ends.",
    ),
    ExactAlarm(
        "exactAlarm", R.drawable.ic_clock, "Alarms and reminders", "Siren in the background",
        "Let the siren play from the background", "Android turns this on by itself when the app is installed. On this phone it is off.",
        "Tap Alarms and reminders, then turn the switch on. If it is not there, update the phone and install the app again.",
        "Alarms and reminders are off", "The siren may not sound on this phone",
    ),
    DoNotDisturb(
        "doNotDisturb", R.drawable.ic_volume_2, "Do Not Disturb", "Siren when silenced",
        "Sound the siren when silenced", "Do Not Disturb must let alarms through, and this app needs to check that it does.",
        "Find Duress in the list, then turn its switch on.",
        "Do Not Disturb can block alarms", "The siren may not sound on this phone", canBeGrey = true,
    ),
    Battery(
        "battery", R.drawable.ic_battery_medium, "Unrestricted battery", "Keeps alarms arriving",
        "Keep alarms arriving", "Battery saving can stop this app while your phone is in your pocket.",
        "Tap Allow.",
        "Battery use is restricted", "Alarms may not arrive while the screen is off",
        note = "Samsung has a second list that this app cannot check. Open Settings, Battery, Background usage limits, Never auto sleeping apps, and add Duress.",
    ),
    InstallUpdates(
        "installUpdates", R.drawable.ic_download, "Install updates", "Updates for this app only",
        "Keep this app up to date", "Fixes reach your phone without a visit from your administrator.",
        "Turn on Allow from this source.",
        "Installing updates is off", "This phone may miss safety fixes", canBeGrey = true,
    ),
}
