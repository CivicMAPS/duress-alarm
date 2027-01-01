package com.civicmaps.duress

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.civicmaps.duress.alarm.AlarmActions
import com.civicmaps.duress.alarm.AlarmMap
import com.civicmaps.duress.alarm.AlarmPages
import com.civicmaps.duress.alarm.AlarmScreen
import com.civicmaps.duress.alarm.ButtonPlace
import com.civicmaps.duress.alarm.CancelCheck
import com.civicmaps.duress.alarm.DrawMap
import com.civicmaps.duress.alarm.Where
import com.civicmaps.duress.alarm.mapKey
import com.civicmaps.duress.alarm.mapWorks
import com.civicmaps.duress.live.LiveService
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.directions
import com.civicmaps.duress.session.PasswordModel
import com.civicmaps.duress.session.SignOnModel
import com.civicmaps.duress.session.SignOnScreen
import com.civicmaps.duress.setup.AfterAnswer
import com.civicmaps.duress.setup.Ask
import com.civicmaps.duress.setup.SetupChecks
import com.civicmaps.duress.setup.SetupItem
import com.civicmaps.duress.setup.SetupListScreen
import com.civicmaps.duress.setup.SetupModel
import com.civicmaps.duress.setup.SetupStepScreen
import com.civicmaps.duress.setup.WrongProfileScreen
import com.civicmaps.duress.ui.DuressTheme
import com.civicmaps.duress.ui.HomeActions
import com.civicmaps.duress.ui.HomeScreen
import com.civicmaps.duress.ui.HomeState
import com.civicmaps.duress.ui.PasswordScreen
import com.civicmaps.duress.ui.SettingsScreen
import com.civicmaps.duress.ui.SignedOffScreen
import com.civicmaps.duress.ui.homeState
import com.civicmaps.duress.ui.isOlder
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val signOn by viewModels<SignOnModel> { viewModelFactory { initializer { SignOnModel(duress.store, duress.api::signOn) } } }
    private val password by viewModels<PasswordModel> { viewModelFactory { initializer { PasswordModel(duress.store, duress.api::changePassword) } } }
    private enum class Page { Home, Setup, Settings, Password }
    private var page by mutableStateOf(Page.Home)
    private var signingOn by mutableStateOf(false)
    private var askSignOff by mutableStateOf(false)
    private lateinit var setup: SetupModel
    private var pages by mutableStateOf(AlarmPages())

    /** Goes up each time the officer comes back, when settings may have changed. */
    private var returns by mutableIntStateOf(0)
    private var asked: Pair<SetupItem, String>? = null

    private val questions: ActivityResultLauncher<Array<String>> = registerForActivityResult(RequestMultiplePermissions()) { answers ->
        val (item, name) = asked ?: return@registerForActivityResult
        val now = SetupChecks.read(this)
        when (SetupChecks.afterAnswer(answers[name] == true, now[item] == true, shouldShowRequestPermissionRationale(name))) {
            AfterAnswer.AskNext -> turnOn(item)
            AfterAnswer.OpenAppInfo -> startActivity(SetupChecks.appInfo(this))
            AfterAnswer.Stay -> setup.returned(now)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val allowedHere = SetupChecks.inPersonalProfile(this)
        setup = SetupModel(SetupChecks.read(this))
        askSignOff = intent.action == SIGN_OFF && savedInstanceState == null
        intent.getStringExtra(ALARM)?.let { pages = pages.opened(it) }
        setContent { DuressTheme { if (allowedHere) Pages() else WrongProfileScreen() } }
    }

    @Composable
    private fun Pages() {
        val session by duress.store.current.collectAsState()
        val ended by duress.store.ended.collectAsState()
        val s = session
        if (s == null) {
            // Signing on leads to setup when anything is off.
            SideEffect { page = if (setup.checks.all { it.value }) Page.Home else Page.Setup }
            val e = ended
            return if (e != null && !signingOn) SignedOffScreen("${e.lastName} ${e.number}", HomeState.SignedOff(e.reason, e.at), { signingOn = true })
            else SignOnScreen(signOn)
        }
        LaunchedEffect(s) {
            signingOn = false
            LiveService.check(this@MainActivity)
        }
        val state by duress.desk.state.collectAsState()
        val at = pages.after(state)
        SideEffect {
            pages = at
            if (state.own != null) askSignOff = false
        }
        at.page(state)?.let { return AlarmScreen(it, s.number, check.needed, alarmActions, where(), map()) }
        val lowest by duress.live.minAppVersion.collectAsState()
        when (page) {
            Page.Setup -> SetupPages()
            Page.Password -> PasswordScreen(password) { password.reset(); page = Page.Settings }
            Page.Settings -> SettingsScreen(
                s, setup.checks, BuildConfig.VERSION_NAME, isOlder(BuildConfig.VERSION_NAME, lowest),
                onPassword = { page = Page.Password }, onSiren = { LiveService.testSiren(this) }, onButton = { ButtonPlace(this).reset(); LiveService.check(this) }, onSetup = ::openSetup, onBack = { page = Page.Home },
            )
            Page.Home -> {
                val connection by duress.live.state.collectAsState()
                val now = now(connection)
                HomeScreen(
                    s, homeState(null, setup.checks, connection, now, lowest, BuildConfig.VERSION_NAME), connection, now,
                    HomeActions(fix = { openSetup(); setup.begin() }, signOff = { askSignOff = false; duress.signOff() }, settings = { page = Page.Settings }, stay = { askSignOff = false }, alarms = { pages = pages.reopened() }),
                    confirmSignOff = askSignOff, alarms = state.others.count { it.active },
                )
            }
        }
    }

    /** Counts on every second, and at once when [news] changes. */
    @Composable
    private fun now(news: Any): Long {
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(news) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(1_000)
            }
        }
        return now
    }

    @Composable
    private fun where(): Where {
        val places by duress.places.collectAsState()
        val mine by duress.mine.collectAsState()
        val now = now(places)
        // Location can be switched off without leaving the app.
        val allowed = remember(now, returns) { SetupChecks.isOn(this, SetupItem.Location) }
        val directions = remember(returns) { directions(this, Fix(0.0, 0.0, 0f, 0)) != null }
        return Where(now, places, mine, allowed, directions)
    }

    /** Once there is a map it stays for this alarm, even if the connection drops. Until then this looks every few seconds. */
    @Composable
    private fun map(): DrawMap? {
        var works by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (mapKey(this@MainActivity).isEmpty()) return@LaunchedEffect
            while (!mapWorks(this@MainActivity)) delay(5_000)
            works = true
        }
        return if (works) { pins, line, modifier -> AlarmMap(pins, line, modifier) } else null
    }

    private val check = CancelCheck(this)
    private val alarmActions = AlarmActions(
        acknowledge = { duress.desk.acknowledge(it) },
        open = { pages = pages.opened(it) },
        cancelling = { pages = pages.cancelling() },
        cancel = { reason -> check.ask { duress.desk.cancel(reason) } },
        back = {
            val state = duress.desk.state.value
            if (state.own == null && state.ended != null) duress.desk.seen() else pages = pages.back(state)
        },
        directions = { to ->
            try {
                directions(this, to)?.let(::startActivity)
            } catch (_: ActivityNotFoundException) {
                returns++ // The map app has gone, so the button goes too.
            }
        },
        allowLocation = { turnOn(SetupItem.Location) },
    )

    private fun openSetup() {
        setup = SetupModel(SetupChecks.read(this))
        page = Page.Setup
    }

    @Composable
    private fun SetupPages() {
        val step = setup.step
        when {
            setup.finished -> SideEffect { page = Page.Home }
            step == null -> SetupListScreen(setup.checks, setup::begin, onBack = { page = Page.Home })
            else -> {
                val tap = remember(step, returns) { (SetupChecks.ask(this, step) as? Ask.Page)?.tap ?: step.tap }
                SetupStepScreen(step, { turnOn(step) }, setup::later, setup::back, tap)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pages = pages.reopened().let { intent.getStringExtra(ALARM)?.let(it::opened) ?: it }
        if (intent.action != SIGN_OFF) return
        page = Page.Home
        askSignOff = true
    }

    override fun onResume() {
        super.onResume()
        visible = true
        returns++
        setup.returned(SetupChecks.read(this))
        LiveService.check(this)
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    private fun turnOn(item: SetupItem) = when (val ask = SetupChecks.ask(this, item)) {
        is Ask.Permissions -> {
            asked = item to ask.names.first()
            questions.launch(ask.names.toTypedArray())
        }
        is Ask.Page -> try {
            startActivity(ask.intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(SetupChecks.appInfo(this))
        }
    }

    companion object {
        /** Opens with the "Sign off?" question. */
        const val SIGN_OFF = "com.civicmaps.duress.SIGN_OFF"
        private const val ALARM = "alarm"

        /** Opens on [alarm], or on whatever alarm there is. */
        fun open(context: Context, alarm: String? = null) =
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(ALARM, alarm))

        @Volatile var visible = false
            private set
    }
}
