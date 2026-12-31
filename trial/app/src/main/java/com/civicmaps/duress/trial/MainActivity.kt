package com.civicmaps.duress.trial

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { TrialScreen(this@MainActivity) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        TrialService.restore(this, "app opened")
    }
}

@Composable
private fun TrialScreen(activity: Activity) {
    val context = LocalContext.current
    val updater = remember { Updater(context.applicationContext) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var states by remember { mutableStateOf(setupItems.map { it.isOn(context) }) }
    var log by remember { mutableStateOf(TrialLog.of(context).lines()) }
    var running by remember { mutableStateOf(TrialService.running) }
    var volumeKeys by remember { mutableStateOf(TrialService.volumeKeysOn) }
    // Settings change outside the app, so look again every second while it is on screen.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                states = setupItems.map { it.isOn(context) }
                log = TrialLog.of(context).lines()
                running = TrialService.running
                volumeKeys = TrialService.volumeKeysOn
                delay(1000)
            }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // After two refusals Android stops asking, so App info is the only way left.
        val stuck = answers.any { (name, granted) -> !granted && !activity.shouldShowRequestPermissionRationale(name) }
        if (stuck) context.startActivity(appDetails(context))
    }

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text("TRIAL: does not alert anyone", style = MaterialTheme.typography.titleLarge)
            Text("Version ${versionName(context)}")
        }
        item { Heading("1. Allow these") }
        item {
            Text(
                "If a setting is greyed out or blocked: open App info, tap the three dots at the top " +
                    "right, choose \"Allow restricted settings\", then try again.",
            )
            OutlinedButton(onClick = { context.startActivity(appDetails(context)) }) { Text("App info") }
        }
        items(setupItems.indices.toList()) { index ->
            val item = setupItems[index]
            SetupRow(item.label, states[index]) {
                when {
                    item.permission == Manifest.permission.ACCESS_FINE_LOCATION ->
                        ask.launch(arrayOf(item.permission, Manifest.permission.ACCESS_COARSE_LOCATION))
                    item.permission != null -> ask.launch(arrayOf(item.permission))
                    else -> item.settings?.let { openSettings(context, it(context)) }
                }
            }
        }
        item { Heading("2. Test") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        context.trialLog("Start pressed")
                        TrialService.start(context)
                    },
                    enabled = !running,
                ) { Text("Start") }
                OutlinedButton(onClick = { TrialService.stop(context) }, enabled = running) { Text("Stop") }
            }
        }
        item {
            Button(onClick = { TrialService.triggerIn15Seconds(context) }, enabled = running) {
                Text("Siren in 15 seconds")
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Volume down three times", Modifier.weight(1f))
                Switch(
                    checked = volumeKeys,
                    enabled = running,
                    onCheckedChange = {
                        TrialService.volumeKeysOn = it
                        volumeKeys = TrialService.volumeKeysOn
                    },
                )
            }
        }
        if (updater.available) {
            item {
                Button(onClick = { TrialService.startLockedTest() }, enabled = running) {
                    Text("Locked test: lock the phone, leave it 3 minutes")
                }
            }
            item { Button(onClick = updater::installBundledUpdate) { Text("Install version ${versionName(context).toInt() + 1}") } }
        }
        item { Heading("Log") }
        item {
            Button(onClick = { shareLog(context) }) { Text("Share log") }
        }
        items(log) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)

@Composable
private fun SetupRow(label: String, on: Boolean?, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val mark = when (on) {
            true -> "ON"
            false -> "OFF"
            null -> "CHECK"
        }
        Text("$mark  $label", Modifier.weight(1f))
        if (on != true) OutlinedButton(onClick = onOpen) { Text("Open") }
    }
}

fun versionName(context: Context): String =
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

private fun openSettings(context: Context, page: Intent) = try {
    context.startActivity(page)
} catch (_: ActivityNotFoundException) {
    context.startActivity(appDetails(context))
}

private fun shareLog(context: Context) {
    val summary = setupItems.joinToString("\n") { "${it.isOn(context)}  ${it.label}" }
    val text = "Duress TRIAL version ${versionName(context)}\n$summary\n\n" +
        TrialLog.of(context).lines().joinToString("\n")
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share log"))
}
