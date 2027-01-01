package com.civicmaps.duress.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.BuildConfig
import com.civicmaps.duress.R
import com.civicmaps.duress.live.Connection
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import com.civicmaps.duress.setup.SetupItem

class HomeActions(val fix: (List<SetupItem>) -> Unit, val signOff: () -> Unit, val settings: () -> Unit, val stay: () -> Unit = {}, val alarms: () -> Unit = {})

/** [now] uses the same clock as [connection]. */
@Composable
fun HomeScreen(session: Session, state: HomeState, connection: Connection, now: Long, actions: HomeActions, confirmSignOff: Boolean = false, alarms: Int = 0) {
    var asking by remember(confirmSignOff) { mutableStateOf(confirmSignOff) }
    val problems = (state as? HomeState.NotReady)?.problems.orEmpty()
    val off = problems.filterIsInstance<Problem.Off>().map { it.item }
    Screen {
        AppHeader("Duress Alarm", "${session.lastName} ${session.number}") { RoundIcon(R.drawable.ic_settings, "Settings", Tokens.Surface, actions.settings) }
        Body(end = {
            if (off.isNotEmpty()) PrimaryButton("Fix now", { actions.fix(off) })
            SecondaryButton("Sign off", { asking = true }, icon = R.drawable.ic_log_out)
        }) {
            if (alarms > 0) RowCard({ SettingRow(R.drawable.ic_siren, if (alarms == 1) "1 active alarm" else "$alarms active alarms", "Tap to open", actions.alarms) })
            StatusBadge(StatusKind.Ok, R.drawable.ic_circle_check, "SIGNED ON")
            if (problems.isEmpty()) BigCard(StatusKind.Ok, R.drawable.ic_circle_check, "Ready", "This phone can send and receive alarms", if (BuildConfig.TEST_COPY) "Test copy. Keep using your radio." else null)
            else BigCard(StatusKind.Warning, R.drawable.ic_triangle_alert, "Not ready", problems.first().effect)
            RowCard(
                *off.map<SetupItem, @Composable () -> Unit> { { SettingRow(it.icon, it.off, it.effect) { StatusBadge(StatusKind.Warning, R.drawable.ic_triangle_alert, "FIX") } } }.toTypedArray(),
                { ConnectionRow(connection, Problem.NoConnection in problems, now) },
                *(if (Problem.OldApp in problems) arrayOf<@Composable () -> Unit>({
                    SettingRow(R.drawable.ic_download, Problem.OldApp.title, Problem.OldApp.effect) { StatusBadge(StatusKind.Warning, R.drawable.ic_triangle_alert, "OLD") }
                }) else emptyArray()),
                *(if (SetupItem.Location in off) emptyArray() else arrayOf<@Composable () -> Unit>({
                    SettingRow(R.drawable.ic_map_pin, "Location", "Only used during an alarm") { StatusBadge(StatusKind.Ok, R.drawable.ic_check, "ALLOWED") }
                })),
            )
            if (problems.isEmpty()) InfoCard {
                Text("To raise an alarm", style = Civic.bodyBold, color = Tokens.Neutral900)
                Text("Hold the SOS button for 1 second, or press volume down 3 times quickly.", style = Civic.body, color = Tokens.Neutral900)
            }
        }
    }
    if (asking) BottomSheet({ asking = false; actions.stay() }) {
        Text("Sign off?", style = Civic.title, color = Tokens.Neutral900)
        Text("This phone will not send or receive alarms until you sign on again.", style = Civic.body, color = Tokens.Neutral900)
        PrimaryButton("Sign off", { asking = false; actions.signOff() })
        SecondaryButton("Stay signed on", { asking = false; actions.stay() })
    }
}

@Composable
private fun ConnectionRow(connection: Connection, lost: Boolean, now: Long) = when {
    lost -> SettingRow(R.drawable.ic_wifi_off, Problem.NoConnection.title, "Still trying") { StatusBadge(StatusKind.Warning, R.drawable.ic_triangle_alert, "OFF") }
    connection is Connection.Live -> SettingRow(R.drawable.ic_signal, "Connection", "Live, checked ${ago(now - connection.heardAt)}") { StatusBadge(StatusKind.Ok, R.drawable.ic_check, "ON") }
    else -> SettingRow(R.drawable.ic_signal, "Connection", "Connecting") { StatusBadge(StatusKind.Neutral, R.drawable.ic_refresh_cw, "WAIT") }
}

private fun ago(ms: Long) = (ms / 1000).coerceAtLeast(0).let { if (it < 60) "$it s ago" else "${it / 60} min ago" }

@Composable
private fun BigCard(kind: StatusKind, icon: Int, title: String, detail: String, more: String? = null) = Panel(kind.back, kind.edge) {
    Icon(icon, 60.dp, kind.text)
    Text(title, style = Civic.display, color = kind.text)
    Text(detail, style = Civic.body, color = kind.text, textAlign = TextAlign.Center)
    if (more != null) Text(more, style = Civic.bodyBold, color = kind.text, textAlign = TextAlign.Center)
}

@Composable
private fun Panel(back: Color, edge: Color, content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().background(back, RoundedCornerShape(8.dp)).border(1.dp, edge, RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 24.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    horizontalAlignment = Alignment.CenterHorizontally,
) { content() }

@Composable
fun SignedOffScreen(who: String, state: HomeState.SignedOff, onSignOn: () -> Unit, now: Long = System.currentTimeMillis()) = Screen {
    AppHeader("Duress Alarm", who)
    Body(end = { PrimaryButton(if (state.reason == EndReason.Replaced) "Sign on with this phone" else "Sign on", onSignOn) }) {
        StatusBadge(StatusKind.Neutral, R.drawable.ic_log_out, "SIGNED OFF")
        if (state.reason != EndReason.SignedOff) endedText(state.reason, state.at, now).let { (title, body) -> Notice(StatusKind.Warning, title, body) }
        Panel(Tokens.Surface, Tokens.Neutral200) {
            Icon(R.drawable.ic_shield, 60.dp)
            Text("Alarms are off", style = Civic.title, color = Tokens.Neutral900, modifier = Modifier.padding(vertical = 8.dp))
            Text("This phone cannot send or receive alarms.", style = Civic.body, color = Tokens.Neutral900, textAlign = TextAlign.Center)
        }
    }
}
