package com.civicmaps.duress.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Session(val token: String, val lastName: String, val number: String, val clientName: String, val code: String) {
    override fun toString() = "Session"
}

/** Why the server ended a session. [Unknown] covers a reason this version has not heard of. */
@Serializable
enum class EndReason {
    @SerialName("signed_off") SignedOff,
    @SerialName("replaced") Replaced,
    @SerialName("reset") Reset,
    @SerialName("disabled") Disabled,
    @SerialName("expired") Expired,
    @SerialName("unknown") Unknown;

    companion object {
        fun of(name: String?) = entries.find { it.name.equals(name?.replace("_", ""), ignoreCase = true) } ?: Unknown
    }
}

@Serializable
data class Ended(val reason: EndReason, val at: Long, val lastName: String, val number: String, val code: String)

/**
 * Who is signed on, encrypted with a key that never leaves the phone's secure hardware. If the file
 * or the key is lost, the officer signs on again. The key can also be out of reach for a moment.
 */
class SessionStore(private val file: File, private val key: () -> SecretKey = ::phoneKey) {
    @Serializable
    private class Stored(val session: Session? = null, val ended: Ended? = null, val since: Long = 0, val owed: List<String> = emptyList())

    private val signedOn = MutableStateFlow<Session?>(null)
    private val last = MutableStateFlow<Ended?>(null)
    val current: StateFlow<Session?> get() = signedOn
    val ended: StateFlow<Ended?> get() = last

    /** When this officer signed on. */
    @Volatile var since = 0L
        private set

    /** Tokens of sessions the officer signed off, that the server may not know of yet. */
    @Volatile var owed = emptyList<String>()
        private set

    /** There is a record of who is signed on, but it cannot be read now. */
    @Volatile var unreadable = file.exists()
        private set

    init {
        retry()
    }

    /** Reads the record again if it could not be read before. */
    @Synchronized
    fun retry() {
        if (!unreadable) return
        val stored = runCatching { Json.decodeFromString<Stored>(decrypt(file.readBytes())) }.getOrNull() ?: return
        unreadable = false
        since = stored.since
        owed = stored.owed
        last.value = stored.ended
        signedOn.value = stored.session
    }

    @Synchronized
    fun save(session: Session, at: Long = System.currentTimeMillis()) = keep(session, null, at)

    /** Does nothing when already signed off, so the first reason stands. */
    @Synchronized
    fun clear(reason: EndReason, at: Long = System.currentTimeMillis()) {
        val s = signedOn.value ?: return
        keep(null, Ended(reason, at, s.lastName, s.number, s.code), 0)
    }

    /** The officer signs off. The token is kept until the server is [told], in case it cannot be reached now. */
    @Synchronized
    fun signOff(at: Long = System.currentTimeMillis()) {
        val s = signedOn.value ?: return
        keep(null, Ended(EndReason.SignedOff, at, s.lastName, s.number, s.code), 0, owed + s.token)
    }

    @Synchronized
    fun told(token: String) = keep(signedOn.value, last.value, since, owed - token)

    private fun keep(session: Session?, ended: Ended?, at: Long, owed: List<String> = this.owed) {
        // An unwritable file must not leave the old session to come back after a restart.
        runCatching {
            val next = File(file.path + ".new")
            next.writeBytes(encrypt(Json.encodeToString(Stored(session, ended, at, owed))))
            check(next.renameTo(file))
        }.onFailure { file.delete() }
        unreadable = false
        since = at
        this.owed = owed
        last.value = ended
        signedOn.value = session
    }

    private fun encrypt(text: String): ByteArray {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(text.toByteArray())
    }

    private fun decrypt(bytes: ByteArray): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    }

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

private fun phoneKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey("session", null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder("session", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
}
