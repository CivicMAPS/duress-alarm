package com.civicmaps.duress.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.ImeAction
import com.civicmaps.duress.R
import com.civicmaps.duress.session.NewPasswordCard
import com.civicmaps.duress.session.PasswordModel
import com.civicmaps.duress.session.Session
import com.civicmaps.duress.setup.SetupItem

@Composable
fun SettingsScreen(
    session: Session, setup: Map<SetupItem, Boolean>, version: String, oldApp: Boolean, onPassword: () -> Unit, onSiren: () -> Unit, onButton: () -> Unit, onSetup: () -> Unit, onBack: () -> Unit,
) = Screen {
    BackHandler(onBack = onBack)
    AppHeader("Settings", onBack = onBack)
    Body {
        RowCard(
            { SettingRow(R.drawable.ic_user, session.lastName, "${session.number}, ${session.clientName}") },
            { SettingRow(R.drawable.ic_lock, "Change password", "You stay signed on", onPassword) },
        )
        val off = SetupItem.entries.count { setup[it] != true }
        val all = SetupItem.entries.size
        RowCard(
            { SettingRow(R.drawable.ic_volume_2, "Test siren and vibration", "This phone only, 3 seconds", onSiren) },
            { SettingRow(R.drawable.ic_circle_dot, "SOS button position", "Return it to the right edge", onButton) },
            { SettingRow(R.drawable.ic_circle_check, "Phone setup", if (off == 0) "All $all checks passed" else "$off of $all need fixing", onSetup) },
        )
        RowCard({
            SettingRow(R.drawable.ic_download, "App version", version) {
                if (oldApp) StatusBadge(StatusKind.Warning, R.drawable.ic_triangle_alert, "OLD")
            }
        })
    }
}

@Composable
fun PasswordScreen(model: PasswordModel, onBack: () -> Unit) = Screen {
    BackHandler(onBack = onBack)
    AppHeader("Change password", onBack = onBack)
    if (model.changed) return@Screen Body(end = { PrimaryButton("Done", onBack) }) {
        Notice(StatusKind.Ok, "Password changed", "You are still signed on.")
    }
    Body(end = { PrimaryButton("Save", model::save, busy = model.busy) }) {
        model.problem?.let { Notice(StatusKind.Warning, "Not changed", it) }
        InfoCard { PasswordField("Current password", model.old, ImeAction.Next) }
        NewPasswordCard(model.next, model.again, model::save)
        Text("Your administrator can reset a forgotten password.", style = Civic.small, color = Tokens.Neutral600)
    }
}
