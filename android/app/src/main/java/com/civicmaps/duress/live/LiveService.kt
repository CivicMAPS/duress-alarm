package com.civicmaps.duress.live

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import com.civicmaps.duress.duress
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.setup.SetupChecks
import com.civicmaps.duress.ui.HomeState
import com.civicmaps.duress.ui.homeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the connection open while an officer is signed on, and looks for problems every 15 minutes. */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: DuressApp
    private lateinit var awake: PowerManager.WakeLock
    private var checking: Job? = null
    private var network: Network? = null

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val moved = this@LiveService.network.let { it != null && it != network }
            this@LiveService.network = network
            if (moved) app.live.networkChanged() else app.live.checkNow()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = duress
        Notices.channels(this)
        startForeground(Notices.RUNNING, Notices.running(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "duress:check").apply { setReferenceCounted(false) }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networks)
        scope.launch(Dispatchers.Default) { app.live.run() }
        // Android may restart this service long after the session ended. That is old news.
        val news = app.store.current.value != null
        scope.launch { app.store.current.collect { if (it == null) signedOff(news) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (app.store.current.value == null) return START_NOT_STICKY
        Recheck.schedule(this, app.store.since)
        if (checking?.isActive != true) {
            awake.acquire(CONFIRM_MS + 10_000)
            checking = scope.launch {
                app.live.confirm(CONFIRM_MS)
                tell()
            }.also { it.invokeOnCompletion { if (awake.isHeld) awake.release() } }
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
        Recheck.cancel(this)
        memory(this).edit { clear() }
        Notices.cancel(this, Notices.PROBLEM)
        Notices.cancel(this, Notices.REMINDER)
        app.store.ended.value?.let { if (news && it.reason != EndReason.SignedOff) Notices.ended(this, it) }
        stopSelf()
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
        scope.cancel()
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    companion object {
        /** Just over the minute without a connection that makes a phone not ready. */
        private const val CONFIRM_MS = 65_000L
        private const val TOLD = "told"
        private const val SINCE = "since"
        private const val REMINDED = "reminded"
        private fun memory(context: Context) = context.getSharedPreferences("recheck", MODE_PRIVATE)

        /** Starts the service if someone is signed on, and has it check the phone. */
        fun check(context: Context) {
            val store = context.duress.store
            if (store.current.value == null) return
            // First, so that a refused start is tried again.
            Recheck.schedule(context, store.since)
            try {
                context.startForegroundService(Intent(context, LiveService::class.java))
            } catch (e: IllegalStateException) {
                @SuppressLint("LogNotTimber")
                Log.w("Duress", "service not started: ${e.javaClass.simpleName}")
            }
        }
    }
}
