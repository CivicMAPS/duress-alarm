package com.civicmaps.duress

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.civicmaps.duress.alarm.AlarmDesk
import com.civicmaps.duress.alarm.HttpAlarmApi
import com.civicmaps.duress.live.LiveClient
import com.civicmaps.duress.live.Notices
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.location.withoutEnded
import com.civicmaps.duress.session.Api
import com.civicmaps.duress.session.SessionStore
import com.civicmaps.duress.session.SignOffJob
import com.civicmaps.duress.session.sendSignOffs
import com.civicmaps.duress.setup.SetupChecks
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

open class DuressApp : Application() {
    val http by lazy { OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(10)).callTimeout(Duration.ofSeconds(20)).build() }
    open val server by lazy { BuildConfig.SERVER.toHttpUrl() }
    val api by lazy { Api(server, http, BuildConfig.VERSION_NAME) }
    val store by lazy { SessionStore(File(noBackupFilesDir, "session")) }
    val live by lazy {
        LiveClient(
            store, server, http, BuildConfig.VERSION_NAME, { SetupChecks.read(this) }, clock = SystemClock::elapsedRealtime,
            onAlarms = { news -> if (news == null) desk.connected() else desk.received(news) }, onPositions = ::placed,
        )
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val desk by lazy { AlarmDesk(File(noBackupFilesDir, "alarm"), HttpAlarmApi(server, http) { store.current.value?.token }, scope) }

    /** Where this phone is, while it is sharing that. Never kept in a file. */
    val mine = MutableStateFlow<Fix?>(null)

    /** Where the server says everyone is, by alarm. Never kept in a file. */
    val places = MutableStateFlow(emptyMap<String, Places>())

    fun placed(news: Map<String, Places>) {
        places.value = news.withoutEnded(desk.state.value)
    }

    override fun onCreate() {
        super.onCreate()
        // An update can force-stop the app, and that drops its jobs.
        if (store.owed.isNotEmpty()) SignOffJob.schedule(this)
        // Starts sending again if an alarm was not sent before the phone or the app stopped.
        if (store.current.value != null || store.unreadable) desk else Notices.lost(this, desk.sessionEnded())
    }

    /** Works without a connection. The job tells the server if it cannot be told now. */
    fun signOff() {
        // Nobody could cancel the alarm from here afterwards.
        if (desk.state.value.own != null) return
        store.signOff()
        SignOffJob.schedule(this)
        scope.launch { sendSignOffs(store, api::signOff) }
    }
}

val Context.duress get() = applicationContext as DuressApp
