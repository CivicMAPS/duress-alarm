package com.civicmaps.duress.session

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class PasswordModel(private val store: SessionStore, private val ask: suspend (token: String, old: String, new: String) -> PasswordResult) : ViewModel() {
    val old = TextFieldState()
    val next = TextFieldState()
    val again = TextFieldState()
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var changed by mutableStateOf(false)
        private set

    init {
        // What one officer typed must not be there for the next.
        viewModelScope.launch { store.current.map { it?.token }.distinctUntilChanged().collect { reset() } }
    }

    fun save() {
        val token = store.current.value?.token
        if (busy || token == null) return
        problem = when {
            listOf(old, next, again).any { it.text.isBlank() } -> "Fill in all three."
            !next.text.contentEquals(again.text) -> "The two new passwords are different."
            else -> null
        }
        if (problem != null) return
        busy = true
        viewModelScope.launch {
            try {
                val result = ask(token, old.text.toString(), next.text.toString())
                if (store.current.value?.token != token) return@launch
                when (result) {
                    PasswordResult.Changed -> {
                        reset()
                        changed = true
                    }
                    PasswordResult.WrongPassword -> problem = "The current password is wrong."
                    is PasswordResult.Rule -> problem = result.message
                    is PasswordResult.TooManyTries -> problem = "Too many tries. Try again in ${minutes(result.seconds)}."
                    PasswordResult.Failed -> problem = "The server did not answer. Your password may not have changed. Try again."
                }
            } finally {
                busy = false
            }
        }
    }

    /** Forgets everything typed. */
    fun reset() {
        listOf(old, next, again).forEach { it.clearText() }
        problem = null
        changed = false
    }
}
