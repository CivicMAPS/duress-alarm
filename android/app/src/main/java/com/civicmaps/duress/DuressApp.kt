package com.civicmaps.duress

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.civicmaps.duress.live.Backoff
import com.civicmaps.duress.live.LiveClient
import com.civicmaps.duress.session.Api
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.SessionStore
import com.civicmaps.duress.setup.SetupChecks
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

class DuressApp : Application() {
    val http by lazy { OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(10)).callTimeout(Duration.ofSeconds(20)).build() }
    val server by lazy { BuildConfig.SERVER.toHttpUrl() }
    val api by lazy { Api(server, http, BuildConfig.VERSION_NAME) }
    val store by lazy { SessionStore(File(noBackupFilesDir, "session")) }
    val live by lazy { LiveClient(store, server, http, BuildConfig.VERSION_NAME, { SetupChecks.read(this) }, SystemClock::elapsedRealtime) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Works without a connection. The server is told as soon as it answers. */
    fun signOff() {
        val token = store.current.value?.token ?: return
        store.clear(EndReason.SignedOff)
        scope.launch {
            val wait = Backoff()
            while (!api.signOff(token)) delay(wait.next())
        }
    }
}

val Context.duress get() = applicationContext as DuressApp
