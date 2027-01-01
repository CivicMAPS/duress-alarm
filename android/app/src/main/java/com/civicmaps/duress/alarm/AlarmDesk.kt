package com.civicmaps.duress.alarm

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

enum class Trigger(val key: String) { Button("button"), Volume("volume") }

/** This officer's own alarm. */
sealed interface Own {
    data class Sending(val phoneId: String) : Own
    data class Active(val alarm: Alarm) : Own
    data class Cancelling(val phoneId: String, val outcome: Outcome) : Own
}

/** [telling] holds the alarms this officer has acknowledged but the server has not confirmed. [ended] is the officer's own, until seen. */
data class DeskState(val own: Own? = null, val others: List<Alarm> = emptyList(), val telling: Set<String> = emptySet(), val ended: Alarm? = null) {
    /** Null until the server knows this officer's alarm. */
    val ownId get() = (own as? Own.Active)?.alarm?.id
}

/** Every alarm this phone knows of. What the officer decides is sent until the server answers, also after a restart. */
class AlarmDesk(private val file: File, private val api: AlarmApi, private val scope: CoroutineScope) {
    /** Not yet known to the server: an alarm, or with [outcome] the end of one. [first] must be answered before it is sent. */
    @Serializable
    private data class Unsent(val phoneId: String, val by: String, val outcome: Outcome? = null, val first: Unsent? = null)

    /** This officer's active alarm, so that a restart without a signal does not hide it. */
    private val activeFile = File(file.path + ".active")
    private var kept: Alarm? = runCatching { AlarmJson.decodeFromString<Alarm>(activeFile.readText()) }.getOrNull()
    private val now = MutableStateFlow(DeskState(own = kept?.let(Own::Active)))
    val state: StateFlow<DeskState> get() = now

    private val connections = MutableStateFlow(0)
    private var unsent: Unsent? = runCatching { AlarmJson.decodeFromString<Unsent>(file.readText()) }.getOrNull()
    private var sending: Job? = null
    private val acknowledging = mutableMapOf<String, Job>()
    private var revision = Long.MIN_VALUE
    private var mine = emptyList<Alarm>()

    init {
        unsent?.let(::start)
    }

    /** False when this officer already has an alarm. One that is being cancelled does not count: help may be needed again. */
    @Synchronized
    fun raise(by: Trigger): Boolean {
        val own = now.value.own
        if (own != null && own !is Own.Cancelling) return false
        // The cancel goes first. Arriving after the new alarm, it could end that one.
        begin(Unsent(UUID.randomUUID().toString(), by.key, first = unsent))
        return true
    }

    @Synchronized
    fun cancel(outcome: Outcome) {
        val phoneId = when (val own = now.value.own) {
            is Own.Sending -> own.phoneId
            is Own.Active -> own.alarm.phoneId
            else -> null
        } ?: return
        begin(Unsent(phoneId, unsent?.by ?: Trigger.Button.key, outcome, unsent?.first))
    }

    private fun begin(next: Unsent) {
        unsent = next
        // Kept first, so that a phone that dies now still sends it. A full disk must not stop the sending.
        keep(file, AlarmJson.encodeToString(next))
        start(next)
    }

    private fun keep(file: File, text: String) {
        runCatching {
            val new = File(file.path + ".new")
            FileOutputStream(new).use {
                it.write(text.toByteArray())
                it.fd.sync()
            }
            check(new.renameTo(file))
        }.onFailure { file.delete() }
    }

    private fun keepActive(alarm: Alarm?) {
        if (alarm == kept) return
        kept = alarm
        if (alarm == null) activeFile.delete() else keep(activeFile, AlarmJson.encodeToString(alarm))
    }

    private fun start(it: Unsent) {
        now.update { s -> s.copy(own = if (it.outcome == null) Own.Sending(it.phoneId) else Own.Cancelling(it.phoneId, it.outcome)) }
        sending?.cancel()
        sending = scope.launch { answered(it, send(it)) }
    }

    private suspend fun send(it: Unsent): Answer {
        it.first?.let { first -> send(first) }
        return untilAnswered(
            if (it.outcome == null) "alarms" else "alarms/cancel",
            mapOf("phoneId" to it.phoneId, if (it.outcome == null) "by" to it.by else "outcome" to it.outcome.key),
        )
    }

    @Synchronized
    private fun answered(sent: Unsent, answer: Answer) {
        if (unsent !== sent) return
        forget()
        // A list newer than this answer knows better.
        val alarm = mine.find { it.id == answer.alarm.id && answer.revision < revision } ?: answer.alarm
        revision = maxOf(revision, answer.revision)
        keepActive(alarm.takeIf { it.active })
        now.update { if (alarm.active) it.copy(own = Own.Active(alarm), ended = null) else it.copy(own = null, ended = alarm) }
    }

    private fun forget() {
        unsent = null
        file.delete()
    }

    /** Quiet on this phone at once. */
    @Synchronized
    fun acknowledge(id: String) {
        if (acknowledging[id] != null || now.value.others.none { it.id == id && it.active && !it.responding }) return
        now.update { it.copy(telling = it.telling + id) }
        acknowledging[id] = scope.launch { acknowledged(id, untilAnswered("alarms/$id/acknowledge", emptyMap())) }
    }

    @Synchronized
    private fun acknowledged(id: String, answer: Answer) {
        if (acknowledging.remove(id) == null) return
        val news = answer.revision >= revision
        if (news) revision = answer.revision
        now.update { s -> s.copy(telling = s.telling - id, others = if (news) s.others.map { if (it.id == id) answer.alarm else it } else s.others) }
    }

    /** The server's list. One older than what this phone knows is ignored. */
    @Synchronized
    fun received(news: AlarmNews) {
        if (news.revision < revision) return
        revision = news.revision
        val (own, others) = news.alarms.partition { it.phoneId != null }
        mine = own
        for (id in acknowledging.keys.filter { id -> others.none { it.id == id && it.active && !it.responding } }) acknowledging.remove(id)?.cancel()
        // What is being sent is settled by its answer.
        val settled = unsent == null
        val before = now.value.own as? Own.Active
        val active = own.find { it.active }
        if (settled) keepActive(active)
        // One change, so that nobody ever sees a colleague's alarm without this officer's own beside it: that would sound the siren.
        now.update {
            val next = it.copy(others = others, telling = acknowledging.keys.toSet())
            when {
                !settled -> next
                active != null -> next.copy(own = Own.Active(active), ended = null)
                // The list holds ended alarms for an hour. After that only the end itself is known.
                before != null -> next.copy(own = null, ended = own.find { a -> a.id == before.alarm.id } ?: before.alarm.copy(endedAt = ""))
                else -> next
            }
        }
    }

    /** A new connection: try again now, and take its first list whatever its number, as the server may have been restored. */
    @Synchronized
    fun connected() {
        revision = Long.MIN_VALUE
        connections.update { it + 1 }
    }

    /** The officer has read how their alarm ended. */
    fun seen() = now.update { it.copy(ended = null) }

    /** What was still to be sent, if anything. */
    @Synchronized
    fun sessionEnded(): Own? {
        val lost = now.value.own.takeUnless { it is Own.Active }
        sending?.cancel()
        acknowledging.values.forEach { it.cancel() }
        acknowledging.clear()
        mine = emptyList()
        revision = Long.MIN_VALUE
        forget()
        keepActive(null)
        now.value = DeskState()
        return lost
    }

    /**
     * A dead connection must not hold up the next try, and a slow one must get the time it needs. So tries
     * overlap, and the first answer ends them all. The server takes repeats as one.
     */
    private suspend fun untilAnswered(path: String, fields: Map<String, String>): Answer = channelFlow {
        while (true) {
            val connection = connections.value
            val sent = launch {
                try {
                    send(withTimeout(TRY_MS) { api.send(path, fields) })
                } catch (_: IOException) {
                } catch (_: TimeoutCancellationException) {
                }
            }
            withTimeoutOrNull(NEXT_MS) { sent.join() }
            withTimeoutOrNull(WAIT_MS) { connections.first { it != connection } }
        }
    }.first()

    private companion object {
        const val TRY_MS = 20_000L
        const val NEXT_MS = 5_000L
        const val WAIT_MS = 2_000L
    }
}
