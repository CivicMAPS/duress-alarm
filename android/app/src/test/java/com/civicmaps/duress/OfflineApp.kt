package com.civicmaps.duress

import okhttp3.HttpUrl.Companion.toHttpUrl

/** Every test uses this (robolectric.properties). Nothing listens there, so no test reaches the real test server. */
open class OfflineApp : DuressApp() {
    override val server = "http://localhost:1/".toHttpUrl()
}
