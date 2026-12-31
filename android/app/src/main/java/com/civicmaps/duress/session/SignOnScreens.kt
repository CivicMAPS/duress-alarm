package com.civicmaps.duress.session

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.R
import com.civicmaps.duress.ui.AppHeader
import com.civicmaps.duress.ui.Body
import com.civicmaps.duress.ui.Civic
import com.civicmaps.duress.ui.CodeField
import com.civicmaps.duress.ui.InfoCard
import com.civicmaps.duress.ui.Notice
import com.civicmaps.duress.ui.PasswordField
import com.civicmaps.duress.ui.PrimaryButton
import com.civicmaps.duress.ui.Screen
import com.civicmaps.duress.ui.StatusKind
import com.civicmaps.duress.ui.Tokens

@Composable
fun SignOnScreen(model: SignOnModel) {
    if (model.choosing) return ChoosePassword(model)
    Screen(back = Tokens.PrimaryDark) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    buildAnnotatedString { append("Civic"); withStyle(SpanStyle(Tokens.Accent)) { append("MAPS") } },
                    style = Civic.title, color = Tokens.Surface,
                )
                Text("Duress Alarm", style = Civic.heading, color = Tokens.Surface)
            }
            InfoCard {
                model.problem?.let { Notice(StatusKind.Warning, "Not signed on", it) }
                val next = KeyboardOptions(imeAction = ImeAction.Next)
                CodeField("Organisation code", model.code, next.copy(capitalization = KeyboardCapitalization.Characters))
                CodeField("Email or officer number", model.login, next.copy(keyboardType = KeyboardType.Email))
                PasswordField("Password", model.password, onDone = model::signOn)
                if (model.problem == null) PrimaryButton("Sign on", model::signOn, busy = model.busy)
                else PrimaryButton("Try again", model::signOn, icon = R.drawable.ic_refresh_cw, busy = model.busy)
                Text("Accounts are provided by your administrator.", style = Civic.small, color = Tokens.Neutral600)
            }
        }
    }
}

@Composable
private fun ChoosePassword(model: SignOnModel) = Screen {
    BackHandler(onBack = model::back)
    AppHeader("Choose a password", model.login.text.toString(), onBack = model::back)
    Body(end = { PrimaryButton("Save and continue", model::signOn, busy = model.busy) }) {
        Text("Your administrator gave you a temporary password. Replace it to finish signing on.", style = Civic.body, color = Tokens.Neutral900)
        model.problem?.let { Notice(StatusKind.Warning, "Not saved", it) }
        NewPasswordCard(model.newPassword, model.newAgain, model::signOn)
    }
}

@Composable
fun NewPasswordCard(first: TextFieldState, again: TextFieldState, onDone: () -> Unit) = InfoCard {
    PasswordField("New password", first, ImeAction.Next)
    PasswordField("New password again", again, onDone = onDone)
    Text("At least 12 characters. A few unrelated words work well.", style = Civic.small, color = Tokens.Neutral600)
}
