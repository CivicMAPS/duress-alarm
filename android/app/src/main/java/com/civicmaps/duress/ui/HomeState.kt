package com.civicmaps.duress.ui

import com.civicmaps.duress.live.Connection
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Ended
import com.civicmaps.duress.setup.SetupItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

sealed interface Problem {
    val title: String
    val effect: String

    data class Off(val item: SetupItem) : Problem {
        override val title get() = item.off
        override val effect get() = item.effect
    }
    data object NoConnection : Problem {
        override val title = "No connection"
        override val effect = "This phone cannot reach the server"
    }
    data object OldApp : Problem {
        override val title = "This app is out of date"
        override val effect = "Ask your administrator for the update"
    }
}

/** Alarms are not built yet, so no state here says that they work. */
sealed interface HomeState {
    data class SignedOff(val reason: EndReason, val at: Long) : HomeState
    data class NotReady(val problems: List<Problem>) : HomeState
    data object SetupComplete : HomeState {
        const val title = "Setup complete"
        const val detail = "Alarms are not built yet in this copy. Keep using your radio."
    }
}

private const val PATIENCE_MS = 60_000

/** [now] uses the same clock as [connection]. */
fun homeState(
    ended: Ended?, setup: Map<SetupItem, Boolean>, connection: Connection, now: Long, minAppVersion: String?, appVersion: String,
): HomeState {
    if (ended != null) return HomeState.SignedOff(ended.reason, ended.at)
    val problems = SetupItem.entries.filter { setup[it] != true }.map<SetupItem, Problem>(Problem::Off).toMutableList()
    if (connection is Connection.Reconnecting && now - connection.since >= PATIENCE_MS) problems += Problem.NoConnection
    if (isOlder(appVersion, minAppVersion)) problems += Problem.OldApp
    return if (problems.isEmpty()) HomeState.SetupComplete else HomeState.NotReady(problems)
}

/** Compares number by number, as the server does, so 0.10.0 is newer than 0.9.0. */
fun isOlder(version: String, than: String?): Boolean {
    fun parts(v: String) = v.split('.').map { it.toIntOrNull() ?: 0 }
    val pairs = parts(version).zip(parts(than ?: return false))
    return pairs.firstOrNull { it.first != it.second }?.let { it.first < it.second } ?: false
}

/** What happened and what to do about it. */
fun endedText(reason: EndReason, at: Long, now: Long = System.currentTimeMillis()): Pair<String, String> {
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate() == time.toLocalDate()
    val happened = "This happened at " + time.format(DateTimeFormatter.ofPattern(if (today) "HH:mm" else "HH:mm 'on' dd/MM/yyyy")) + "."
    return when (reason) {
        EndReason.SignedOff -> "You signed off" to happened
        EndReason.Replaced -> "You signed on with another phone" to "$happened If it was not you, tell your administrator now."
        EndReason.Reset -> "Your password was reset" to "$happened Sign on with the temporary password from your administrator."
        EndReason.Disabled -> "Your account is disabled" to "$happened Talk to your administrator."
        EndReason.Expired, EndReason.Unknown -> "The server signed you off" to "$happened Sign on again."
    }
}
