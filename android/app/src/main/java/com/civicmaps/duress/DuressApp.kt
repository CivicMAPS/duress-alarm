package com.civicmaps.duress

import android.app.Application
import android.content.Context
import com.civicmaps.duress.session.Api
import com.civicmaps.duress.session.SessionStore
import java.io.File
import java.time.Duration
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

class DuressApp : Application() {
    val http by lazy { OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(10)).callTimeout(Duration.ofSeconds(20)).build() }
    val server by lazy { BuildConfig.SERVER.toHttpUrl() }
    val api by lazy { Api(server, http, BuildConfig.VERSION_NAME) }
    val store by lazy { SessionStore(File(noBackupFilesDir, "session")) }
}

val Context.duress get() = applicationContext as DuressApp
