package com.civicmaps.duress.alarm

import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

@Serializable
enum class Outcome(val key: String) {
    @SerialName("threat_resolved") ThreatResolved("threat_resolved"),
    @SerialName("false_alarm") FalseAlarm("false_alarm"),
    @SerialName("activated_in_error") ActivatedInError("activated_in_error"),
    @SerialName("closed_by_administrator") ClosedByAdministrator("closed_by_administrator"),
}

@Serializable
data class Responder(val lastName: String, val number: String, val at: String)

/** [phoneId] and [otherPhones], those that can sound it now, are given only for this officer's own alarms. [endedBy] is a last name, or "administrator". */
@Serializable
data class Alarm(
    val id: String, val lastName: String, val number: String, val raisedAt: String, val endedAt: String? = null, val outcome: Outcome? = null,
    val endedBy: String? = null, val phoneId: String? = null, val responding: Boolean = false, val responders: List<Responder> = emptyList(),
    val otherPhones: Int? = null,
) {
    val active get() = endedAt == null
}

@Serializable
data class Answer(val revision: Long, val alarm: Alarm)

/** Every active alarm and those that ended lately, newest first. */
@Serializable
data class AlarmNews(val revision: Long, val alarms: List<Alarm>)

/** The server's time on this phone's clock face. */
fun clock(at: String, seconds: Boolean = false): String = runCatching {
    Instant.parse(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(if (seconds) "HH:mm:ss" else "HH:mm"))
}.getOrDefault("")

/** Something a later server adds must not stop an alarm from being read. */
val AlarmJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

fun interface AlarmApi {
    /** Throws [IOException] unless the server itself answered. */
    suspend fun send(path: String, fields: Map<String, String>): Answer
}

class HttpAlarmApi(private val base: HttpUrl, http: OkHttpClient, private val token: () -> String?) : AlarmApi {
    // Each try gets a connection of its own: one that died unnoticed would swallow every try sent over it.
    // A try stuck looking up the address cannot be stopped, so it must not hold up the next ones either.
    private val http = http.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 64 }).build()

    override suspend fun send(path: String, fields: Map<String, String>): Answer {
        val signedOn = token() ?: throw IOException("not signed on")
        val request = Request.Builder().url(base.newBuilder().addPathSegments("api/officer/$path").build()).header("Authorization", "Bearer $signedOn")
            .post(JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString().toRequestBody("application/json".toMediaType())).build()
        return suspendCancellableCoroutine { waiting ->
            val call = http.newCall(request)
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    val answer = runCatching { response.use { if (it.code == 200) AlarmJson.decodeFromString<Answer>(it.body.string()) else throw IOException() } }
                    answer.fold({ waiting.resumeWith(Result.success(it)) }, { waiting.resumeWithException(IOException("not the server's answer")) })
                }
            })
        }
    }
}
