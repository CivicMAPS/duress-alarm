package com.civicmaps.duress.alarm

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.R
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.OLD_MS
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.location.ROUTE_OLD_MS
import com.civicmaps.duress.location.age
import com.civicmaps.duress.location.distance
import com.civicmaps.duress.location.metres
import com.civicmaps.duress.location.minutes
import com.civicmaps.duress.ui.AppHeader
import com.civicmaps.duress.ui.Body
import com.civicmaps.duress.ui.Civic
import com.civicmaps.duress.ui.Icon
import com.civicmaps.duress.ui.InfoCard
import com.civicmaps.duress.ui.MapBody
import com.civicmaps.duress.ui.Notice
import com.civicmaps.duress.ui.PrimaryButton
import com.civicmaps.duress.ui.RoundIcon
import com.civicmaps.duress.ui.RowCard
import com.civicmaps.duress.ui.Screen
import com.civicmaps.duress.ui.SecondaryButton
import com.civicmaps.duress.ui.SettingRow
import com.civicmaps.duress.ui.StatusBadge
import com.civicmaps.duress.ui.StatusKind
import com.civicmaps.duress.ui.Tokens
import java.time.Year
import kotlin.math.ceil
import kotlinx.coroutines.delay

class AlarmActions(
    val acknowledge: (String) -> Unit, val open: (String) -> Unit, val cancelling: () -> Unit, val cancel: (Outcome) -> Unit, val back: () -> Unit,
    val directions: (Fix) -> Unit, val allowLocation: () -> Unit,
)

/**
 * What this phone knows about positions [now]. [mine] is its own, [allowed] is false when it may not read that,
 * and [directions] is false without a map app.
 */
data class Where(val now: Long, val places: Map<String, Places> = emptyMap(), val mine: Fix? = null, val allowed: Boolean = true, val directions: Boolean = true) {
    fun old(at: Long) = now - at > OLD_MS
    /** Never the way from where this phone used to be. */
    fun route(alarm: String) = places[alarm]?.route?.takeIf { now - it.at <= ROUTE_OLD_MS && mine?.let { m -> !old(m.at) } == true }
    fun ago(at: Long) = "${age(now - at)} ago"
}

private val Alarm.who get() = "$lastName $number"
private val Responder.who get() = "$lastName $number"

/** [me] is this officer's number. Without a [map], or a position to put on it, the pages say the same in words. */
@Composable
fun AlarmScreen(page: AlarmPage, me: String, screenLock: Boolean, actions: AlarmActions, where: Where, map: DrawMap? = null) = when (page) {
    is AlarmPage.Mine -> MyAlarm(page.own, page.others, actions, where, map)
    AlarmPage.Cancel -> CancelScreen(screenLock, actions)
    is AlarmPage.One -> OneAlarm(page.alarm, page.telling, me, actions, where, map)
    is AlarmPage.Several -> SeveralAlarms(page, actions)
    is AlarmPage.Ended -> EndedAlarm(page.alarm, actions)
}

/** C6. Nothing red, as others may see this screen. */
@Composable
private fun MyAlarm(own: Own, others: List<Alarm>, actions: AlarmActions, where: Where, map: DrawMap?) = Screen {
    val active = own as? Own.Active
    AppHeader("Your alarm", active?.let { "Raised ${clock(it.alarm.raisedAt, seconds = true)}" })
    val seen = active?.let { where.places[it.alarm.id] }
    val you = seen?.officer?.let { pin("You", Tokens.AccentLight, it, where) }
    val end: @Composable ColumnScope.() -> Unit = { if (own !is Own.Cancelling) SecondaryButton("Cancel alarm", actions.cancelling) }
    val content: @Composable ColumnScope.() -> Unit = {
        when (own) {
            is Own.Sending -> {
                Notice(StatusKind.Warning, "Not sent yet", "Still trying. Use your radio if you can.")
                if (!where.allowed) LocationOff(actions, seen = false)
            }
            is Own.Cancelling -> Notice(StatusKind.Warning, "Not cancelled yet", "Still trying. Hold the SOS button if you need help again.")
            is Own.Active -> {
                val coming = own.alarm.responders
                val places = where.places[own.alarm.id] ?: Places()
                if (coming.isNotEmpty()) {
                    RowCard(*coming.map<Responder, @Composable () -> Unit> {
                        {
                            val at = places.coming[it.number]
                            val old = at != null && where.old(at.at)
                            val way = at?.way?.takeUnless { old }
                            val sub = when {
                                at == null -> "Answered ${clock(it.at, seconds = true)}"
                                way != null -> "${minutes(way.seconds)}${if (way.walk) " on foot" else ""}, ${distance(way.metres)}, ${where.ago(at.at)}"
                                else -> "${distance(at.metres)}, ${where.ago(at.at)}"
                            }
                            if (old) SettingRow(R.drawable.ic_navigation, it.who, "Old position: $sub", subColor = StatusKind.Warning.text) { Responding() }
                            else SettingRow(R.drawable.ic_navigation, it.who, sub) { Responding() }
                        }
                    }.toTypedArray())
                    if (coming.any { places.coming[it.number]?.run { way != null && !where.old(at) } == true }) ByGoogle()
                } else if (own.alarm.otherPhones == 0) {
                    Notice(StatusKind.Warning, "No other phone can sound your alarm", "Your alarm was sent, but nobody can hear it. Use your radio.")
                } else {
                    Notice(StatusKind.Info, "No one has responded yet", "Your alarm was sent.")
                }
                val seen = places.officer != null
                if (where.allowed || seen) WhatColleaguesSee(own.alarm.id, places.officer, where)
                if (!where.allowed) LocationOff(actions, seen)
            }
        }
        if (others.isNotEmpty()) {
            RowCard(*others.map<Alarm, @Composable () -> Unit> { { SettingRow(R.drawable.ic_users, it.who, "Also needs help. Raised ${clock(it.raisedAt, seconds = true)}") {} } }.toTypedArray())
        }
    }
    if (map == null || active == null || you == null) return@Screen Body(end, content)
    val coming = active.alarm.responders.mapNotNull { r -> seen.coming[r.number]?.let { pin(r.who, Tokens.StatusActive, it.fix, where) } }
    MapBody({ key(own.alarm.id) { map(listOf(you) + coming, null, Modifier.fillMaxSize()) } }, over = {}, end, content)
}

private fun pin(name: String, colour: Color, at: Fix, where: Where) = Pin(name, colour, at, if (where.old(at.at)) age(where.now - at.at) else null)

/** [seen] when a position was shared already. It may even go on, if only "all the time" is missing. */
@Composable
private fun LocationOff(actions: AlarmActions, seen: Boolean) {
    if (seen) Notice(StatusKind.Warning, "Location is off or limited", "Your position may stop updating.")
    else Notice(StatusKind.Warning, "Location is off", "Colleagues cannot see where you are.")
    PrimaryButton("Fix now", actions.allowLocation)
}

/** True once this has been on screen for 30 seconds. */
@Composable
private fun waitedLong(alarm: String, where: Where): Boolean {
    val since = rememberSaveable(alarm) { where.now }
    return where.old(since)
}

/** [seen] is this officer's position as the server has it, so it is what colleagues see. */
@Composable
private fun WhatColleaguesSee(alarm: String, seen: Fix?, where: Where) {
    val long = waitedLong(alarm, where)
    when {
        seen == null && !long -> Notice(StatusKind.Neutral, "Finding your position")
        seen == null -> Notice(StatusKind.Warning, "Colleagues cannot see where you are yet", "Still trying. Say where you are by radio.")
        where.old(seen.at) -> Notice(StatusKind.Warning, "Your position is ${age(where.now - seen.at)} old", "Still trying to update. Say where you are by radio.")
        else -> Notice(StatusKind.Neutral, "Colleagues can see where you are", "${within(seen)}, ${where.ago(seen.at)}.")
    }
}

private fun within(fix: Fix) = "Within ${ceil(fix.accuracy).toInt()} m"

@Composable
private fun Responding() = StatusBadge(StatusKind.Ok, R.drawable.ic_check, "RESPONDING")

private val REASONS = listOf(
    Triple(Outcome.ThreatResolved, "Threat resolved", "I am safe now"),
    Triple(Outcome.FalseAlarm, "False alarm", "There was no threat"),
    Triple(Outcome.ActivatedInError, "Activated in error", "The button or keys were pressed by mistake"),
)

/** C7 */
@Composable
private fun CancelScreen(screenLock: Boolean, actions: AlarmActions) = Screen {
    var chosen by rememberSaveable { mutableStateOf<Outcome?>(null) }
    BackHandler(onBack = actions.back)
    AppHeader("Cancel alarm", "Choose a reason", onBack = actions.back)
    Body(end = {
        PrimaryButton("Confirm and cancel alarm", { chosen?.let(actions.cancel) }, busy = chosen == null)
        SecondaryButton("Keep alarm active", actions.back)
    }) {
        Column(Modifier.selectableGroup()) {
            RowCard(*REASONS.map<Triple<Outcome, String, String>, @Composable () -> Unit> { (outcome, title, sub) ->
                {
                    Row(
                        Modifier.fillMaxWidth().selectable(chosen == outcome, role = Role.RadioButton) { chosen = outcome }.heightIn(min = 72.dp).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(chosen == outcome, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Tokens.Primary, unselectedColor = Tokens.Neutral500))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = Civic.bodyBold, color = Tokens.Neutral900)
                            Text(sub, style = Civic.small, color = Tokens.Neutral600)
                        }
                    }
                }
            }.toTypedArray())
        }
        if (screenLock) Notice(StatusKind.Neutral, "Your fingerprint or screen lock is needed.", "This stops someone else cancelling your alarm.")
    }
}

/** The red strip of the Code 1 banner, inside the app. */
@Composable
private fun CodeOneHeader(text: String, onBack: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(flashingRed()).heightIn(min = 76.dp).padding(start = 4.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    RoundIcon(R.drawable.ic_chevron_left, "Back", Tokens.Surface, onBack)
    Icon(R.drawable.ic_siren, 28.dp, Tokens.Surface)
    Text(text, style = Civic.heading, color = Tokens.Surface, modifier = Modifier.weight(1f))
}

/** D3 until this officer has answered, then D4. */
@Composable
private fun OneAlarm(alarm: Alarm, telling: Boolean, me: String, actions: AlarmActions, where: Where, map: DrawMap?) = Screen {
    BackHandler(onBack = actions.back)
    val answered = telling || alarm.responding
    if (answered) AppHeader(alarm.who, "Raised ${clock(alarm.raisedAt, seconds = true)}", onBack = actions.back) { CodeOneBadge() }
    else CodeOneHeader("${alarm.who} needs help", actions.back)
    val at = where.places[alarm.id]?.officer
    val end: @Composable ColumnScope.() -> Unit = {
        if (!answered) PrimaryButton(ACKNOWLEDGE, { actions.acknowledge(alarm.id) })
        else if (at != null && where.directions) PrimaryButton("Open in Google Maps", { actions.directions(at) }, icon = R.drawable.ic_navigation)
    }
    if (map != null && at != null) {
        val you = where.mine?.takeIf { answered && !where.old(it.at) }?.let { pin("You", Tokens.StatusActive, it, where) }
        val pins = listOfNotNull(pin(alarm.who, Tokens.StatusEmergency, at, where), you)
        return@Screen MapBody({ key(alarm.id) { map(pins, where.route(alarm.id)?.line, Modifier.fillMaxSize()) } }, over = { if (alarm.responding) AlsoResponding(alarm, me) }, end) {
            if (telling) NotToldYet(alarm)
            if (!answered) Text("Raised ${clock(alarm.raisedAt, seconds = true)}", style = Civic.body, color = Tokens.Neutral900)
            if (where.old(at.at)) OldPosition(alarm, at, where)
            HowFar(alarm, at, answered, where)
            WhoResponds(alarm, me)
            if (answered && !where.allowed) LocationOff(actions, seen = where.mine != null)
        }
    }
    Body(end) {
        if (alarm.responding) AlsoResponding(alarm, me)
        InfoCard {
            Text(alarm.who, style = Civic.title, color = Tokens.Neutral900)
            Text("Raised ${clock(alarm.raisedAt, seconds = true)}", style = Civic.body, color = Tokens.Neutral900)
            if (alarm.responding) Text("You are responding", style = Civic.bodyBold, color = Tokens.StatusActiveStrong)
            WhoResponds(alarm, me)
        }
        if (telling) NotToldYet(alarm)
        WhereOfficerIs(alarm, at, answered, where)
        if (answered && !where.allowed) LocationOff(actions, seen = where.mine != null)
    }
}

@Composable
private fun WhoResponds(alarm: Alarm, me: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
    Icon(R.drawable.ic_users, 20.dp, Tokens.Neutral600)
    Text(responding(alarm, me), style = Civic.small, color = Tokens.Neutral600)
}

@Composable
private fun NotToldYet(alarm: Alarm) = Notice(StatusKind.Warning, "${alarm.lastName} has not been told yet", "Still trying. Use your radio if you can.")

/** The distance only once this officer has answered: until then this phone does not read its own position. */
@Composable
private fun WhereOfficerIs(alarm: Alarm, at: Fix?, answered: Boolean, where: Where) {
    val long = waitedLong(alarm.id, where)
    if (at == null) {
        return if (long) Notice(StatusKind.Warning, "No position yet. Ask by radio.", "Still trying.") else Notice(StatusKind.Neutral, "Locating ${alarm.lastName}")
    }
    if (where.old(at.at)) OldPosition(alarm, at, where)
    InfoCard { HowFar(alarm, at, answered, where) }
}

@Composable
private fun OldPosition(alarm: Alarm, at: Fix, where: Where) =
    Notice(StatusKind.Warning, "Position is ${age(where.now - at.at)} old", "${alarm.lastName} may have moved. Still trying to update.")

/** Google asks for these words wherever its routes are shown. */
@Composable
private fun ByGoogle() = Text("Powered by Google, ©${Year.now()} Google", style = Civic.small, color = Tokens.Neutral600)

@Composable
private fun HowFar(alarm: Alarm, at: Fix, answered: Boolean, where: Where) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val old = where.old(at.at)
    Column(Modifier.weight(1f)) {
        val way = if (answered) where.route(alarm.id)?.way else null
        val straight = where.mine?.takeUnless { where.old(it.at) }?.let { distance(metres(it, at)) }
        val far = if (way != null) minutes(way.seconds) + if (old) " to last position" else "" else straight?.let { it + if (old) " to last position" else " away" }
        val title = when {
            !answered -> "Position found"
            far != null -> far
            where.allowed -> "Finding the distance"
            else -> "Distance not known"
        }
        Text(title, style = if (answered && far != null && !old) Civic.display else Civic.title, color = Tokens.Neutral900)
        val how = when {
            way != null -> "${distance(way.metres)} ${if (way.walk) "on foot" else "by the fastest route"}"
            answered && straight != null -> "In a straight line"
            else -> null
        }
        if (how != null) Text(how, style = Civic.body, color = Tokens.Neutral900)
        Text(within(at), style = Civic.body, color = Tokens.Neutral900)
        if (way?.walk == true) Text("Google may not know every footpath.", style = Civic.small, color = Tokens.Neutral600)
        if (way != null) ByGoogle()
    }
    if (!old) StatusBadge(StatusKind.Ok, R.drawable.ic_map_pin, where.ago(at.at).uppercase())
}

private fun responding(alarm: Alarm, me: String) = alarm.responders.let { all ->
    if (all.isEmpty()) "No one responding" else "${all.size} responding: " + all.sortedByDescending { it.number == me }.joinToString { if (it.number == me) "you" else it.who }
}

/** D5: a quiet word, for a few seconds. */
@Composable
private fun AlsoResponding(alarm: Alarm, me: String) {
    val others = alarm.responders.filter { it.number != me }
    var known by remember(alarm.id) { mutableStateOf(others) }
    val fresh = others - known.toSet()
    if (fresh.isEmpty()) return
    LaunchedEffect(others) {
        delay(7_000)
        known = others
    }
    Notice(StatusKind.Info, fresh.joinToString { it.who } + if (fresh.size == 1) " is also responding" else " are also responding")
}

@Composable
private fun CodeOneBadge() = StatusBadge(StatusKind.Alarm, R.drawable.ic_siren, "CODE 1")

/** D7 */
@Composable
private fun SeveralAlarms(page: AlarmPage.Several, actions: AlarmActions) = Screen {
    BackHandler(onBack = actions.back)
    CodeOneHeader("${page.alarms.size} active alarms", actions.back)
    Body {
        for (alarm in page.alarms) InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(alarm.who, style = Civic.bodyBold, color = Tokens.Neutral900)
                    val state = when {
                        alarm.id in page.telling -> "Not told yet. Still trying."
                        alarm.responding -> "You are responding."
                        alarm.responders.isEmpty() -> "No one responding."
                        else -> "${alarm.responders.size} responding."
                    }
                    Text("Raised ${clock(alarm.raisedAt, seconds = true)}. $state", style = Civic.small, color = Tokens.Neutral600)
                }
                CodeOneBadge()
            }
            if (alarm.responding || alarm.id in page.telling) SecondaryButton("Open alarm", { actions.open(alarm.id) })
            else PrimaryButton(ACKNOWLEDGE, { actions.acknowledge(alarm.id); actions.open(alarm.id) })
        }
    }
}

/** D8 */
@Composable
private fun EndedAlarm(alarm: Alarm, actions: AlarmActions) = Screen {
    BackHandler(onBack = actions.back)
    AppHeader("Alarm ended", alarm.who)
    Body(end = { PrimaryButton("Done", actions.back) }) {
        InfoCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(R.drawable.ic_circle_check, 64.dp, Tokens.StatusActiveStrong)
                val why = if (alarm.outcome == Outcome.ClosedByAdministrator) "Closed" else REASONS.find { it.first == alarm.outcome }?.second ?: "Over"
                Text(why, style = Civic.title, color = Tokens.StatusActiveStrong)
                if (alarm.endedBy == null) {
                    val unknown = "It ended while this phone was not connected. Hold the SOS button if you still need help."
                    Text(unknown, style = Civic.body, color = Tokens.Neutral900, textAlign = TextAlign.Center)
                    return@Column
                }
                val who = if (alarm.outcome == Outcome.ClosedByAdministrator) "an administrator" else alarm.endedBy.orEmpty()
                Text("Ended by $who at ${clock(alarm.endedAt.orEmpty(), seconds = true)}", style = Civic.body, color = Tokens.Neutral900, textAlign = TextAlign.Center)
            }
        }
        Notice(StatusKind.Neutral, "All locations from this alarm have been deleted.")
    }
}
