package com.civicmaps.duress.session

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** Rounded up, so nobody is told to try again too early. */
fun minutes(seconds: Int): String = (((seconds + 59) / 60).coerceAtLeast(1)).let { if (it == 1) "1 minute" else "$it minutes" }

class SignOnModel(
    private val store: SessionStore,
    private val ask: suspend (code: String, login: String, password: String, newPassword: String?) -> SignOnResult,
) : ViewModel() {
    val code = TextFieldState(store.ended.value?.code ?: "")
    val login = TextFieldState(store.ended.value?.number ?: "")
    val password = TextFieldState()
    val newPassword = TextFieldState()
    val newAgain = TextFieldState()

    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** Replacing a temporary password, the last step of a first sign-on. */
    var choosing by mutableStateOf(false)
        private set

    /** New passwords sent without a reply, any of which the server may have saved, and for whom. */
    private val sent = mutableSetOf<String>()
    private var sentFor: String? = null
    private val officer get() = "${code.typed.trim()} ${login.typed.trim()}".uppercase()

    fun signOn() {
        if (busy) return
        val missing = if (choosing) listOf(newPassword, newAgain) else listOf(code, login, password)
        problem = when {
            missing.any { it.text.isBlank() } -> if (choosing) "Type the new password twice." else "Fill in all three."
            choosing && !newPassword.text.contentEquals(newAgain.text) -> "The two passwords are different."
            else -> null
        }
        if (problem != null) return
        busy = true
        viewModelScope.launch {
            try {
                val chosen = if (choosing) newPassword.typed else null
                val result = ask(code.typed, login.typed, password.typed, chosen)
                if (chosen != null && result in listOf(SignOnResult.NoConnection, SignOnResult.ServerProblem)) {
                    sent += chosen
                    sentFor = officer
                }
                show(if (result == SignOnResult.WrongDetails && chosen in sent) ask(code.typed, login.typed, chosen!!, null) else result)
            } finally {
                busy = false
            }
        }
    }

    fun back() {
        choosing = false
        problem = null
        forget()
    }

    private fun show(result: SignOnResult) {
        when (result) {
            is SignOnResult.Ok -> {
                store.save(result.session)
                sentFor = null
                choosing = false
                forget()
            }
            SignOnResult.NewPasswordNeeded -> choosing = true
            is SignOnResult.PasswordRule -> problem = result.message
            SignOnResult.WrongDetails -> {
                choosing = false
                forget()
                problem = if (sentFor == officer) "Your new password may already be saved. Try signing on with it. If that fails, ask your administrator for a new password."
                else "Check the organisation code, number and password. If they are right, ask your administrator for a new password."
            }
            is SignOnResult.TooManyTries -> problem = "Too many tries. Try again in ${minutes(result.seconds)}."
            SignOnResult.NoConnection -> problem = "No connection to the server. This phone cannot send or receive alarms."
            SignOnResult.ServerProblem -> problem = "The server has a problem. This phone cannot send or receive alarms. Try again soon."
        }
    }

    private fun forget() {
        sent.clear()
        listOf(password, newPassword, newAgain).forEach { it.clearText() }
    }

    private val TextFieldState.typed get() = text.toString()
}
