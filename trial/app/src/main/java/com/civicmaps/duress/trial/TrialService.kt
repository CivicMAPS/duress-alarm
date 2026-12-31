package com.civicmaps.duress.trial

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import java.util.Locale

/** Keeps the SOS button on screen and runs the trial alarm. Main thread only. */
class TrialService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val countdown = Countdown(
        { task, delay -> handler.postDelayed(task, delay) }, handler::removeCallbacks,
    ) { onTrigger("timer") }
    private lateinit var siren: Siren
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var volumeKeys: VolumeKeys
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private var fixes: LocationListener? = null
    private var bestFix = BestFix()
    private val testingLocation get() = fixes != null && !siren.sounding
    private var satellites = "none reported"
    private val satelliteWatch = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val used = (0 until status.satelliteCount).count(status::usedInFix)
            satellites = "${status.satelliteCount} seen, $used used"
        }
    }
    private var button: SosButton? = null
    private var banner: AlarmBanner? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val guard = VolumeGuard.of(this)
        siren = Siren(this, guard)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "duress-trial:alarm")
            .apply { setReferenceCounted(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(RUNNING, "Trial running", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ALARM, "Trial alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                },
            ),
        )
        startForeground(RUNNING_ID, runningNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        // Only now: Android 17 ignores volume changes from the background without a foreground service.
        guard.restore()
        // Versions 13 to 16 had a test that turned the volume down. Undo it if one was cut short.
        VolumeGuard.of(this, "quiet-test").restore()
        val volume = getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM)
        trialLog("alarm volume $volume")
        if (Settings.canDrawOverlays(this)) {
            button = SosButton(this) { onTrigger("sos-button") }.also { it.show() }
        } else {
            trialLog("SOS button not shown: \"Appear on top\" is off")
        }
        volumeKeys = VolumeKeys(this) { onTrigger("volume-keys") }
        instance = this
        trialLog("service started")
        volumeKeysOn = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        volumeKeysOn = false
        instance = null
        if (siren.sounding) endAlarm("service stopped")
        endLocationTest("service stopped")
        handler.removeCallbacksAndMessages(null)
        if (wakeLock.isHeld) wakeLock.release()
        button?.hide()
        volumeKeys.disable()
        trialLog("service stopped")
        super.onDestroy()
    }

    private fun onTrigger(source: String) {
        if (siren.sounding) {
            trialLog("trigger from $source ignored: alarm already on")
            return
        }
        trialLog("TRIGGER from $source")
        endLocationTest("alarm")
        wakeLock.acquire(ALARM_MS + 10_000)
        siren.start()
        if (Settings.canDrawOverlays(this)) {
            banner = AlarmBanner(this) { endAlarm("banner button") }.also { it.show() }
        }
        trialLog(powerSaving())
        if (phoneState(this) != "on") {
            showOnLockScreen()
            handler.postDelayed(checkLockScreen, 1_500)
        }
        findLocation()
        handler.postDelayed(checkSound, 2_000)
        handler.postDelayed(timeUp, ALARM_MS)
    }

    /** Once, with the screen off, Android never opened the alarm screen. "Appear on top" lets the app do it. */
    private val checkLockScreen = Runnable {
        if (alarmScreenMissing(phoneState(this), LockedAlarmActivity.showing)) {
            val allowed = getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            trialLog("lock screen alarm missing (full-screen allowed $allowed): opening it directly")
            try {
                startActivity(Intent(this, LockedAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: RuntimeException) {
                trialLog("could not open the lock screen alarm: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun powerSaving(): String {
        val power = getSystemService(PowerManager::class.java)
        return "power saving ${power.isPowerSaveMode}, location limit ${power.locationPowerSaveMode}"
    }

    private val timeUp = Runnable { endAlarm("time limit") }

    /** A player can be listed as active and still be muted, so this only supports the tester's ear. */
    private val checkSound = Runnable {
        val audio = getSystemService(AudioManager::class.java)
        val active = audio.activePlaybackConfigurations
            .any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        trialLog("siren: player active $active, alarm volume $volume of $max, ${doNotDisturb()}")
    }

    private fun doNotDisturb(): String {
        val manager = getSystemService(NotificationManager::class.java)
        return when (manager.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "Do Not Disturb off"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "Do Not Disturb on, alarms blocked"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "Do Not Disturb on, alarms allowed"
            else -> {
                val allowed = manager.isNotificationPolicyAccessGranted &&
                    manager.notificationPolicy.priorityCategories and
                    NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS != 0
                "Do Not Disturb on, alarms " + if (allowed) "allowed" else "blocked or unknown"
            }
        }
    }

    private fun endAlarm(reason: String) {
        if (!siren.sounding) return
        handler.removeCallbacks(checkSound)
        handler.removeCallbacks(checkLockScreen)
        handler.removeCallbacks(timeUp)
        if (countdown.cancel()) trialLog("waiting siren cancelled: another alarm ended first")
        siren.stop()
        stopLocation()
        banner?.hide()
        banner = null
        getSystemService(NotificationManager::class.java).cancel(ALARM_ID)
        LockedAlarmActivity.close()
        startForeground(RUNNING_ID, runningNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (wakeLock.isHeld) wakeLock.release()
        val volume = getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM)
        trialLog("alarm ended: $reason, alarm volume back to $volume")
    }

    /** The alarm's location request without the siren, so it can run long enough for GPS to settle. */
    private fun beginLocationTest() {
        trialLog("location test: started, ${powerSaving()}")
        wakeLock.acquire(LOCATION_TEST_MS + 10_000)
        findLocation()
        handler.postDelayed(locationTestOver, LOCATION_TEST_MS)
    }

    private val locationTestOver = Runnable { endLocationTest("time limit") }

    private fun endLocationTest(reason: String) {
        if (!testingLocation) return
        handler.removeCallbacks(locationTestOver)
        trialLog("location test ended: $reason")
        stopLocation()
        startForeground(RUNNING_ID, runningNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        // The wake lock runs out by itself: a waiting siren may be sharing it.
    }

    private fun showOnLockScreen() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, LockedAlarmActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        getSystemService(NotificationManager::class.java).notify(
            ALARM_ID,
            Notification.Builder(this, ALARM)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("TRIAL alarm")
                .setContentText("Does not alert anyone")
                .setCategory(Notification.CATEGORY_ALARM)
                .setFullScreenIntent(open, true)
                .build(),
        )
    }

    /** Logs how good the fix is and how long it took, never where it is. */
    @SuppressLint("MissingPermission") // Refusals are caught and logged: finding them is the test.
    private fun findLocation() {
        val started = SystemClock.elapsedRealtime()
        bestFix = BestFix()
        satellites = "none reported"
        try {
            startForeground(
                RUNNING_ID, runningNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
            val listener = object : LocationListener {
                override fun onLocationChanged(fix: Location) {
                    // A fix from before the trigger proves nothing about background access.
                    if (fix.elapsedRealtimeMillis < started || !bestFix.improves(fix.provider.orEmpty(), fix.accuracy)) return
                    val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
                    trialLog(
                        String.format(
                            Locale.UK, "location fix from %s, accuracy %.0f m, after %.1f s",
                            fix.provider, fix.accuracy, seconds,
                        ),
                    )
                }
            }
            val request = LocationRequest.Builder(1_000)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                .build()
            fixes = listener
            // One listener object keeps only its latest request per provider, so it can take both.
            for (provider in listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER)) {
                locations.requestLocationUpdates(provider, request, mainExecutor, listener)
            }
            locations.registerGnssStatusCallback(mainExecutor, satelliteWatch)
        } catch (e: RuntimeException) {
            trialLog("location failed: ${e.javaClass.simpleName}")
        }
    }

    private fun stopLocation() {
        fixes?.let {
            locations.removeUpdates(it)
            locations.unregisterGnssStatusCallback(satelliteWatch)
            trialLog("best location: $bestFix, satellites: $satellites")
        }
        fixes = null
    }

    private fun runningNotification(): Notification =
        Notification.Builder(this, RUNNING)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Duress TRIAL running")
            .setContentText("Does not alert anyone")
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setOngoing(true)
            .build()

    companion object {
        private const val RUNNING = "running"
        private const val ALARM = "alarm"
        private const val RUNNING_ID = 1
        private const val ALARM_ID = 2
        private const val ALARM_MS = 20_000L
        private const val LOCATION_TEST_MS = 60_000L

        // Set in onCreate and cleared in onDestroy, so it never outlives the service.
        @SuppressLint("StaticFieldLeak")
        private var instance: TrialService? = null

        val running get() = instance != null
        /** On whenever the service starts. */
        var volumeKeysOn = false
            get() = field && running
            set(value) {
                val service = instance ?: return
                field = value
                if (value) service.volumeKeys.enable() else service.volumeKeys.disable()
            }

        val alarming get() = instance?.siren?.sounding == true

        private fun state(context: Context) = context.getSharedPreferences("service", Context.MODE_PRIVATE)

        /** True from Start until Stop, whatever Android does to the service in between. */
        fun wanted(context: Context) = state(context).getBoolean("wanted", false)

        /** Starts the service again if it should be running and is not. */
        fun restore(context: Context, cause: String) {
            if (running || !wanted(context)) return
            try {
                start(context)
                context.trialLog("service was off: restarted by $cause")
            } catch (e: RuntimeException) {
                context.trialLog("service was off: $cause could not restart it, ${e.javaClass.simpleName}")
            }
        }

        fun start(context: Context) {
            state(context).edit(commit = true) { putBoolean("wanted", true) }
            context.startForegroundService(Intent(context, TrialService::class.java))
        }

        fun stop(context: Context) {
            state(context).edit(commit = true) { putBoolean("wanted", false) }
            UpdateWatch.cancel(context)
            context.stopService(Intent(context, TrialService::class.java))
        }

        fun trigger(context: Context, source: String) {
            val service = instance
            if (service == null) context.trialLog("trigger from $source ignored: service not running")
            else service.onTrigger(source)
        }

        fun startLocationTest() {
            instance?.takeUnless { it.fixes != null || it.siren.sounding }?.beginLocationTest()
        }

        /** Gives the tester time to leave the app or lock the phone. */
        fun triggerIn15Seconds(context: Context) {
            val service = instance ?: return context.trialLog("start the service first")
            context.trialLog("siren in 15 seconds")
            service.wakeLock.acquire(25_000)
            service.countdown.start(15_000)
        }

        fun stopAlarm(reason: String) {
            instance?.endAlarm(reason)
        }
    }
}
