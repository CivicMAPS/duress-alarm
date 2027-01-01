package com.civicmaps.duress.live

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.civicmaps.duress.BuildConfig
import com.civicmaps.duress.DuressApp
import com.civicmaps.duress.MainActivity
import com.civicmaps.duress.alarm.Alerter
import com.civicmaps.duress.alarm.DeskState
import com.civicmaps.duress.alarm.Own
import com.civicmaps.duress.alarm.Raising
import com.civicmaps.duress.alarm.shouldSound
import com.civicmaps.duress.duress
import com.civicmaps.duress.location.LocationSharing
import com.civicmaps.duress.location.during
import com.civicmaps.duress.location.sharing
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.setup.SetupChecks
import com.civicmaps.duress.ui.HomeState
import com.civicmaps.duress.ui.homeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Keeps the connection open while an officer is signed on, and looks for problems every 15 minutes. */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: DuressApp
    private lateinit var awake: PowerManager.WakeLock
    private lateinit var retrying: PowerManager.WakeLock
    private lateinit var alarming: PowerManager.WakeLock
    private lateinit var raising: Raising
    private lateinit var alerter: Alerter
    private lateinit var location: LocationSharing
    internal val awakeForAlarm get() = alarming.isHeld
    internal val volumeKeys get() = raising.keys
    private var listening = false
    private var checking: Job? = null
    private var network: Network? = null
    private var shown: Own? = null

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val moved = this@LiveService.network.let { it != null && it != network }
            this@LiveService.network = network
            if (moved || app.live.state.value !is Connection.Live) stayAwake()
            if (moved) app.live.networkChanged() else app.live.checkNow()
        }
    }

    /** Do Not Disturb decides whether the siren can sound, so a change cannot wait for the next check. */
    private val silence = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            app.live.checkNow()
            check(context)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = duress
        Notices.channels(this)
        alarming = lock("duress:alarm")
        awake = lock("duress:check")
        retrying = lock("duress:retry")
        raising = Raising(this, app.desk, siren = { alerter.sounding }) { MainActivity.open(this) }
        location = LocationSharing(this, scope, app.mine, ::foreground) { app.live.send(it) }
        try {
            foreground(location = false)
        } catch (e: IllegalStateException) {
            // Android may restart the service by itself and then not allow it. The next check starts it.
            report(e)
            if (app.store.current.value != null) Recheck.schedule(this, app.store.since)
            return stopSelf()
        }
        listening = true
        // Only now: it puts back a volume left up by a crash, which Android 17 refuses without a foreground service.
        alerter = Alerter(this, app.desk, onBanner = raising::below)
        registerReceiver(
            silence,
            IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED).apply {
                addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_CHANGED)
                addAction(NotificationManager.ACTION_CONSOLIDATED_NOTIFICATION_POLICY_CHANGED)
            },
        )
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networks)
        scope.launch(Dispatchers.Default) { app.live.run() }
        scope.launch {
            app.live.state.collect {
                if (it is Connection.Live) {
                    release(retrying)
                    location.sendNow()
                } else {
                    stayAwake()
                }
            }
        }
        scope.launch { app.desk.state.collect(::alarms) }
        scope.launch { app.places.collect { raising.distances(it[app.desk.state.value.ownId]?.coming.orEmpty()) } }
        // Android may restart this service long after the session ended. That is old news.
        val news = app.store.current.value != null
        scope.launch { app.store.current.collect { if (it == null) signedOff(news) } }
    }

    /** Android wants to know while this service reads location. */
    private fun foreground(location: Boolean) = startForeground(
        Notices.RUNNING, Notices.running(this, app.desk.state.value.own.takeIf { app.store.current.value != null }),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
    )

    private fun lock(name: String) =
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, name).apply { setReferenceCounted(false) }

    private fun release(lock: PowerManager.WakeLock) {
        if (lock.isHeld) lock.release()
    }

    /** An alarm that sounds here, sharing this phone's position, or anything about one that is not yet sent, keeps the phone awake for as long as it takes. */
    @SuppressLint("WakelockTimeout")
    private fun alarms(state: DeskState) {
        val unsent = state.own is Own.Sending || state.own is Own.Cancelling || state.telling.isNotEmpty()
        if (unsent || shouldSound(state) || sharing(state)) alarming.acquire() else release(alarming)
        app.places.update { it.during(state) }
        if (app.store.current.value == null) return
        // In this order: both use the vibrator, and the siren must have the last word.
        raising.show(state)
        alerter.show(state)
        if (state.own != shown) Notices.own(this, state.own)
        shown = state.own
        // Last, so that nothing about location can hold up the rest.
        location.set(sharing(state))
        location.sendNow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (listening && app.store.current.value != null) raising.start()
    }

    /** The waits between tries stop while the phone sleeps, so keep it awake for the first few. */
    private fun stayAwake() = retrying.acquire(RETRY_MS)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!listening || app.store.current.value == null) return START_NOT_STICKY
        raising.start()
        if (intent?.action == TEST_SIREN) alerter.test()
        Recheck.schedule(this, app.store.since)
        if (checking?.isActive != true) {
            awake.acquire(CONFIRM_MS + 10_000)
            checking = scope.launch {
                app.live.confirm(CONFIRM_MS)
                tell()
            }.also { it.invokeOnCompletion { release(awake) } }
        }
        return START_STICKY
    }

    /** A notification for each new problem, and every 12 hours signed on. */
    private fun tell() {
        val state = homeState(
            app.store.ended.value, SetupChecks.read(this), app.live.state.value, SystemClock.elapsedRealtime(), app.live.minAppVersion.value, BuildConfig.VERSION_NAME,
        )
        if (state is HomeState.SignedOff) return
        val problems = (state as? HomeState.NotReady)?.problems.orEmpty()
        val names = problems.associateBy { it.toString() }
        val memory = memory(this)
        val fresh = newProblems(names.keys, memory.getStringSet(TOLD, null).orEmpty())
        // On screen, the home page already shows them.
        if (fresh.isNotEmpty() && !MainActivity.visible) Notices.notReady(this, problems)
        if (problems.isEmpty()) Notices.cancel(this, Notices.PROBLEM)

        val due = remindersDue(app.store.since, System.currentTimeMillis())
        val reminded = if (memory.getLong(SINCE, 0) == app.store.since) memory.getInt(REMINDED, 0) else 0
        if (due > reminded) Notices.stillSignedOn(this, due * 12)
        memory.edit {
            putStringSet(TOLD, names.keys)
            putLong(SINCE, app.store.since)
            putInt(REMINDED, due)
        }
    }

    private fun signedOff(news: Boolean) {
        alerter.stop()
        raising.stop()
        location.stop()
        app.places.value = emptyMap()
        Notices.lost(this, app.desk.sessionEnded())
        Recheck.cancel(this)
        memory(this).edit { clear() }
        Notices.cancel(this, Notices.PROBLEM)
        Notices.cancel(this, Notices.REMINDER)
        app.store.ended.value?.let { if (news && it.reason != EndReason.SignedOff) Notices.ended(this, it) }
        stopSelf()
    }

    override fun onDestroy() {
        if (listening) {
            getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
            unregisterReceiver(silence)
            alerter.stop()
        }
        location.stop()
        scope.cancel()
        raising.stop()
        release(alarming)
        release(awake)
        release(retrying)
        super.onDestroy()
    }

    companion object {
        /** Just over the minute without a connection that makes a phone not ready. */
        private const val CONFIRM_MS = 65_000L
        private const val RETRY_MS = 60_000L
        private const val TOLD = "told"
        private const val SINCE = "since"
        private const val REMINDED = "reminded"
        private const val UNREADABLE = "unreadable"
        private fun memory(context: Context) = context.getSharedPreferences("recheck", MODE_PRIVATE)

        private const val TEST_SIREN = "com.civicmaps.duress.TEST_SIREN"

        fun testSiren(context: Context) {
            context.startForegroundService(Intent(context, LiveService::class.java).setAction(TEST_SIREN))
        }

        /** Starts the service if someone is signed on, and has it check the phone. */
        fun check(context: Context) {
            val store = context.duress.store
            if (store.unreadable) store.retry()
            unreadable(context, store.unreadable)
            if (store.current.value == null) return
            // First, so that a refused start is tried again.
            Recheck.schedule(context, store.since)
            try {
                context.startForegroundService(Intent(context, LiveService::class.java))
            } catch (e: IllegalStateException) {
                report(e)
            }
        }

        /** Nobody can tell whether an officer is signed on, so say so once and keep trying. */
        private fun unreadable(context: Context, now: Boolean) {
            val before = memory(context).getBoolean(UNREADABLE, false)
            if (now) Recheck.schedule(context, 0)
            if (now == before) return
            memory(context).edit { putBoolean(UNREADABLE, now) }
            if (now) Notices.unreadable(context) else Notices.cancel(context, Notices.UNSURE)
        }

        @SuppressLint("LogNotTimber")
        private fun report(e: Exception) {
            Log.w("Duress", "service not started: ${e.javaClass.simpleName}")
        }
    }
}
