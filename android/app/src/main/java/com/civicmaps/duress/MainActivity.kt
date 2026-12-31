package com.civicmaps.duress

import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
import com.civicmaps.duress.ui.AppHeader
import com.civicmaps.duress.ui.DuressTheme
import com.civicmaps.duress.ui.Screen

class MainActivity : ComponentActivity() {
    private val signOn by viewModels<SignOnModel> { viewModelFactory { initializer { SignOnModel(duress.store, duress.api::signOn) } } }
    private var setup by mutableStateOf<SetupModel?>(null)
    private var asked: Pair<SetupItem, String>? = null

    private val questions: ActivityResultLauncher<Array<String>> = registerForActivityResult(RequestMultiplePermissions()) { answers ->
        val (item, name) = asked ?: return@registerForActivityResult
        val now = SetupChecks.read(this)
        when (SetupChecks.afterAnswer(answers[name] == true, now[item] == true, shouldShowRequestPermissionRationale(name))) {
            AfterAnswer.AskNext -> turnOn(item)
            AfterAnswer.OpenAppInfo -> startActivity(SetupChecks.appInfo(this))
            AfterAnswer.Stay -> setup?.returned(now)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val allowedHere = SetupChecks.inPersonalProfile(this)
        setup = SetupModel(SetupChecks.read(this))
        setContent {
            DuressTheme {
                val session by duress.store.current.collectAsState()
                val s = setup
                val step = s?.step
                when {
                    !allowedHere -> WrongProfileScreen()
                    session == null -> SignOnScreen(signOn)
                    s == null || s.finished -> Screen { AppHeader("Duress Alarm") }
                    step == null -> SetupListScreen(s.checks, s::begin, onBack = null)
                    else -> SetupStepScreen(step, { turnOn(step) }, s::later, s::back)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setup?.returned(SetupChecks.read(this))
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
}
