package com.civicmaps.duress.trial

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the tester did and what the phone did. Never add coordinates to it. */
class TrialLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    private val entries = ArrayDeque<String>()

    init {
        if (file.exists()) file.readLines().forEach(entries::addFirst)
    }

    @Synchronized
    fun add(event: String, phone: String) {
        val time = TIME.format(Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()))
        val line = "$time [$phone] ${event.replace('\n', ' ')}"
        entries.addFirst(line)
        file.appendText(line + "\n")
    }

    /** Newest first. */
    @Synchronized
    fun lines(): List<String> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
        file.delete()
    }

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm:ss.SSS")

        @Volatile private var shared: TrialLog? = null

        fun of(context: Context): TrialLog = shared ?: synchronized(this) {
            shared ?: TrialLog(File(context.applicationContext.filesDir, "trial-log.txt")).also { shared = it }
        }
    }
}

/** "off", "locked" or "on". */
fun phoneState(context: Context): String = when {
    !context.getSystemService(PowerManager::class.java).isInteractive -> "off"
    context.getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "locked"
    else -> "on"
}

fun Context.trialLog(event: String) = TrialLog.of(this).add(event, phoneState(this))
