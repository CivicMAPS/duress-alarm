package com.civicmaps.duress.setup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.R
import com.civicmaps.duress.ui.AppHeader
import com.civicmaps.duress.ui.Body
import com.civicmaps.duress.ui.Civic
import com.civicmaps.duress.ui.Icon
import com.civicmaps.duress.ui.InfoCard
import com.civicmaps.duress.ui.Notice
import com.civicmaps.duress.ui.PrimaryButton
import com.civicmaps.duress.ui.RowCard
import com.civicmaps.duress.ui.Screen
import com.civicmaps.duress.ui.SecondaryButton
import com.civicmaps.duress.ui.SettingRow
import com.civicmaps.duress.ui.StatusBadge
import com.civicmaps.duress.ui.StatusKind
import com.civicmaps.duress.ui.Tokens

private val COUNT = SetupItem.entries.size

@Composable
fun SetupListScreen(checks: Map<SetupItem, Boolean>, onContinue: () -> Unit, onBack: (() -> Unit)?) = Screen {
    if (onBack != null) BackHandler(onBack = onBack)
    AppHeader("Set up this phone", "${checks.count { it.value }} of $COUNT done", onBack)
    Body(end = { PrimaryButton("Continue", onContinue) }) {
        RowCard(*SetupItem.entries.map<SetupItem, @Composable () -> Unit> { item ->
            {
                SettingRow(item.icon, item.title, item.purpose) {
                    if (checks[item] == true) StatusBadge(StatusKind.Ok, R.drawable.ic_check, "DONE")
                    else StatusBadge(StatusKind.Warning, R.drawable.ic_triangle_alert, "TO DO")
                }
            }
        }.toTypedArray())
    }
}

@Composable
fun SetupStepScreen(item: SetupItem, onOpen: () -> Unit, onLater: () -> Unit, onBack: () -> Unit, tap: String = item.tap) = Screen {
    BackHandler(onBack = onBack)
    AppHeader(item.title, "Step ${item.ordinal + 1} of $COUNT", onBack)
    Body(end = {
        PrimaryButton("Open settings", onOpen)
        SecondaryButton("Do this later", onLater)
    }) {
        Icon(item.icon, 48.dp, Tokens.Primary)
        Text(item.heading, style = Civic.title, color = Tokens.Neutral900, modifier = Modifier.semantics { heading() })
        Text(item.why, style = Civic.body, color = Tokens.Neutral900)
        if (item != SetupItem.Battery) item.note?.let { Notice(StatusKind.Info, it) }
        InfoCard {
            Text("On the next screen", style = Civic.bodyBold, color = Tokens.Neutral900)
            Text(tap, style = Civic.body, color = Tokens.Neutral900)
        }
        if (item == SetupItem.Battery) item.note?.let {
            InfoCard {
                Text("Then do one more thing", style = Civic.bodyBold, color = Tokens.Neutral900)
                Text(it, style = Civic.body, color = Tokens.Neutral900)
            }
        }
        if (item.canBeGrey) InfoCard {
            Text("Is the switch grey?", style = Civic.bodyBold, color = Tokens.Neutral900)
            Text(
                "Open Settings, Apps, Duress. Tap the three dots at the top right, then Allow restricted settings. Then come back here.",
                style = Civic.body, color = Tokens.Neutral900,
            )
        }
    }
}

@Composable
fun WrongProfileScreen() = Screen {
    AppHeader("Duress Alarm")
    Body {
        Notice(
            StatusKind.Warning, "Install it in your personal profile",
            "This copy is in a work profile or Secure Folder, where alarms may not arrive. Remove it, then install the app in your personal profile.",
        )
    }
}
