package com.civicmaps.duress.session

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

sealed interface SignOnResult {
    data class Ok(val session: Session) : SignOnResult
    data object WrongDetails : SignOnResult
    data object NewPasswordNeeded : SignOnResult
    data class PasswordRule(val message: String) : SignOnResult
    data class TooManyTries(val seconds: Int) : SignOnResult
    data object NoConnection : SignOnResult
    data object ServerProblem : SignOnResult
}

sealed interface PasswordResult {
    data object Changed : PasswordResult
    data object WrongPassword : PasswordResult
    data class Rule(val message: String) : PasswordResult
    data class TooManyTries(val seconds: Int) : PasswordResult
    data object Failed : PasswordResult
}

/** The server's own words for a token it no longer accepts. */
val SESSION_OVER = listOf("signed_off", "not_signed_on")

/** Requests to the server. Never log a request or reply: they carry passwords and tokens. */
class Api(private val base: HttpUrl, private val http: OkHttpClient, private val appVersion: String) {
    private class Reply(val code: Int, val body: JsonObject) {
        val error get() = text("error")
        fun text(name: String) = body[name]?.jsonPrimitive?.content
        fun wait() = body["retryAfterSeconds"]?.jsonPrimitive?.int ?: 60
    }

    suspend fun signOn(code: String, login: String, password: String, newPassword: String?): SignOnResult = try {
        val sent = mapOf("code" to code.trim(), "login" to login.trim(), "password" to password, "appVersion" to appVersion)
        val reply = post("sign-on", if (newPassword == null) sent else sent + ("newPassword" to newPassword))
        when (reply.error) {
            null -> if (reply.code == 200) SignOnResult.Ok(session(reply.body, code.trim())) else SignOnResult.ServerProblem
            "wrong_details" -> SignOnResult.WrongDetails
            "new_password_needed" -> SignOnResult.NewPasswordNeeded
            "password_rule" -> SignOnResult.PasswordRule(reply.text("message") ?: "Choose a different password.")
            "too_many_tries" -> SignOnResult.TooManyTries(reply.wait())
            else -> SignOnResult.ServerProblem
        }
    } catch (_: IOException) {
        SignOnResult.NoConnection
    } catch (_: RuntimeException) {
        SignOnResult.ServerProblem // The reply was not what this app expects.
    }

    private fun session(body: JsonObject, code: String): Session {
        val officer = body.getValue("officer").jsonObject
        fun JsonObject.need(name: String) = getValue(name).jsonPrimitive.content
        return Session(body.need("token"), officer.need("lastName"), officer.need("number"), body.need("clientName"), code)
    }

    /** True when the server no longer accepts [token]. */
    suspend fun signOff(token: String): Boolean = try {
        // A Wi-Fi sign-in page can also answer 401.
        post("sign-off", emptyMap(), token).let { it.code == 204 || it.code == 401 && it.error in SESSION_OVER }
    } catch (_: RuntimeException) {
        false
    } catch (_: IOException) {
        false
    }

    suspend fun changePassword(token: String, password: String, newPassword: String): PasswordResult = try {
        val reply = post("password", mapOf("password" to password, "newPassword" to newPassword), token)
        when {
            reply.code == 204 -> PasswordResult.Changed
            reply.error == "wrong_details" -> PasswordResult.WrongPassword
            reply.error == "password_rule" -> PasswordResult.Rule(reply.text("message") ?: "Choose a different password.")
            reply.error == "too_many_tries" -> PasswordResult.TooManyTries(reply.wait())
            else -> PasswordResult.Failed
        }
    } catch (_: IOException) {
        PasswordResult.Failed
    } catch (_: RuntimeException) {
        PasswordResult.Failed
    }

    private suspend fun post(path: String, fields: Map<String, String>, token: String? = null): Reply = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(base.newBuilder().addPathSegments("api/officer/$path").build())
            .post(JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString().toRequestBody("application/json".toMediaType()))
        if (token != null) request.header("Authorization", "Bearer $token")
        http.newCall(request.build()).execute().use { reply ->
            val text = reply.body.string()
            Reply(reply.code, runCatching { Json.parseToJsonElement(text).jsonObject }.getOrDefault(JsonObject(emptyMap())))
        }
    }
}
