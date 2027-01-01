package com.civicmaps.duress.alarm

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal

/** Fingerprint or screen lock, so that nobody else can cancel the officer's alarm. */
class CancelCheck(private val activity: Activity) {
    /**
     * Without a screen lock the reason is enough, as an officer must never be stuck with an alarm.
     * Asked of the lock itself, so that a fault in the fingerprint reader cannot skip the check.
     */
    val needed get() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    fun ask(onPass: () -> Unit) {
        if (!needed) return onPass()
        // Android allows no "Cancel" button of our own together with the screen lock.
        BiometricPrompt.Builder(activity).setTitle("Cancel your alarm").setAllowedAuthenticators(ALLOWED).build()
            .authenticate(CancellationSignal(), activity.mainExecutor, answer(onPass))
    }

    companion object {
        private const val ALLOWED = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

        /** A failed or dismissed check does nothing, so the alarm stays active. */
        internal fun answer(onPass: () -> Unit) = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onPass()
        }
    }
}
