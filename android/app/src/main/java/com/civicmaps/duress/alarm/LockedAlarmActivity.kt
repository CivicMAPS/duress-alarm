package com.civicmaps.duress.alarm

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.civicmaps.duress.MainActivity
import com.civicmaps.duress.R
import com.civicmaps.duress.duress
import com.civicmaps.duress.ui.Civic
import com.civicmaps.duress.ui.DuressTheme
import com.civicmaps.duress.ui.Icon
import com.civicmaps.duress.ui.SecondaryButton
import com.civicmaps.duress.ui.Tokens
import kotlinx.coroutines.delay

/** D2: shown over the lock screen. The officer can answer without unlocking. */
class LockedAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only answering, or the end of the alarm, closes this.
        onBackPressedDispatcher.addCallback(this) {}
        setContent {
            DuressTheme {
                val state by duress.desk.state.collectAsState()
                var answered by rememberSaveable { mutableStateOf<String?>(null) }
                val next = unanswered(state).firstOrNull()
                val mine = state.others.find { it.id == answered && it.active && state.own == null }
                when {
                    next != null -> LockedAlarm(next) {
                        answered = next.id
                        duress.desk.acknowledge(next.id)
                    }
                    mine != null -> LockedAnswered(mine, mine.id in state.telling) { unlock(mine.id) }
                    else -> LaunchedEffect(Unit) { finish() }
                }
            }
        }
    }

    private fun unlock(alarm: String) {
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, null)
        MainActivity.open(this, alarm)
        finish()
    }

    override fun onStart() {
        super.onStart()
        showing = true
    }

    override fun onStop() {
        showing = false
        super.onStop()
    }

    companion object {
        @Volatile var showing = false
            private set
    }
}

/** Red that changes as the banner does, or solid when the phone reduces motion. */
@Composable
fun flashingRed(): Color {
    var deep by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (ValueAnimator.areAnimatorsEnabled()) {
            delay(FLASH_MS)
            deep = !deep
        }
    }
    return if (deep) Tokens.StatusEmergencyDeep else Tokens.StatusEmergency
}

@Composable
fun LockedAlarm(alarm: Alarm, onAcknowledge: () -> Unit) = LockedPage(flashingRed(), R.drawable.ic_siren, { SecondaryButton(ACKNOWLEDGE, onAcknowledge) }) {
    Text("CODE 1", style = Civic.title, color = Tokens.Surface)
    Text(alarm.lastName, style = Civic.display, color = Tokens.Surface, textAlign = TextAlign.Center)
    Text(alarm.number, style = Civic.mono, color = Tokens.Surface)
    Text("Needs help. Raised ${clock(alarm.raisedAt)}.", style = Civic.heading, color = Tokens.Surface, textAlign = TextAlign.Center)
}

@Composable
fun LockedAnswered(alarm: Alarm, telling: Boolean, onOpen: () -> Unit) =
    LockedPage(Tokens.Primary, if (telling) R.drawable.ic_refresh_cw else R.drawable.ic_check, { SecondaryButton("Unlock to open the alarm", onOpen) }) {
        Text(if (telling) "Telling ${alarm.lastName} you are responding" else "You are responding", style = Civic.title, color = Tokens.Surface, textAlign = TextAlign.Center)
        Text("${alarm.lastName} ${alarm.number}", style = Civic.heading, color = Tokens.Surface)
        if (telling) Text("Not sent yet. Still trying.", style = Civic.body, color = Tokens.Surface)
    }

@Composable
private fun LockedPage(back: Color, icon: Int, button: @Composable () -> Unit, content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().background(back).safeDrawingPadding().padding(horizontal = 20.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    if (BuildConfig.TEST_COPY) Text("TEST COPY. NOT FOR EMERGENCIES.", style = Civic.badge, color = Tokens.Surface)
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Assertive },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, 96.dp, Tokens.Surface)
        content()
    }
    Spacer(Modifier.padding(6.dp))
    button()
}
