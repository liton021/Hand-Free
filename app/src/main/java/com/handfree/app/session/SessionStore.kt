package com.handfree.app.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class SessionPhase(val label: String) {
    Idle("প্রস্তুত"), Listening("শুনছি"), Thinking("পরের ধাপ ভাবছি"), Acting("কাজ করছি"),
    Speaking("উত্তর বলছি"), Confirming("আপনার অনুমতির অপেক্ষায়"), Paused("কথা বলতে আইকনে চাপুন"), Error("সেশন থেমেছে"),
}

enum class SessionControl { Listen, Pause }

data class SessionEvent(val id: Int, val type: String, val text: String)

data class SessionState(
    val active: Boolean = false,
    val phase: SessionPhase = SessionPhase.Idle,
    val partial: String = "",
    val confirmation: String? = null,
    val error: String? = null,
    val events: List<SessionEvent> = emptyList(),
    val utterance: String = "",
    val response: String = "",
)

val SessionState.caption: String
    get() = confirmation ?: partial.ifBlank { response }.ifBlank { utterance }

object SessionStore {
    private val mutable = MutableStateFlow(SessionState())
    val state = mutable.asStateFlow()
    private var pendingApproval: CompletableDeferred<Boolean>? = null
    val controls = Channel<SessionControl>(Channel.CONFLATED)

    fun begin() {
        while (controls.tryReceive().isSuccess) { /* Drop controls from an ended session. */ }
        mutable.value = SessionState(active = true, phase = SessionPhase.Listening)
    }
    fun phase(phase: SessionPhase) {
        mutable.update {
            val response = if (phase == SessionPhase.Thinking || phase == SessionPhase.Acting) "" else it.response
            it.copy(phase = phase, partial = "", utterance = "", response = response)
        }
    }
    fun speaking(text: String) { mutable.update { it.copy(phase = SessionPhase.Speaking, partial = "", utterance = text.take(2000), response = text.take(2000)) } }
    fun responseDelta(text: String) {
        if (text.isEmpty()) return
        mutable.update {
            if (it.active && it.phase == SessionPhase.Thinking) it.copy(response = (it.response + text).take(2000)) else it
        }
    }
    fun response(text: String) { mutable.update { it.copy(response = text.take(2000)) } }
    fun clearResponse() { mutable.update { it.copy(response = "") } }
    fun requestListen() { if (mutable.value.active) controls.trySend(SessionControl.Listen) }
    fun requestPause() { if (mutable.value.active) controls.trySend(SessionControl.Pause) }
    fun partial(text: String) {
        mutable.update {
            val response = if (it.phase == SessionPhase.Listening && text.isNotBlank()) "" else it.response
            it.copy(partial = text.take(400), response = response)
        }
    }
    fun event(type: String, text: String) {
        mutable.update { it.copy(events = (it.events + SessionEvent((it.events.lastOrNull()?.id ?: 0) + 1, type, text.take(2000))).takeLast(40)) }
    }
    fun failure(message: String) { mutable.update { it.copy(phase = SessionPhase.Error, error = message) } }
    fun finish() {
        pendingApproval?.complete(false)
        pendingApproval = null
        mutable.update { it.copy(active = false, confirmation = null, partial = "", utterance = "", response = "", phase = if (it.error == null) SessionPhase.Idle else SessionPhase.Error) }
    }
    fun clear() { if (!mutable.value.active) mutable.value = SessionState() }
    fun requestApproval(message: String): CompletableDeferred<Boolean> {
        pendingApproval?.complete(false)
        return CompletableDeferred<Boolean>().also { pendingApproval = it; mutable.update { state -> state.copy(phase = SessionPhase.Confirming, confirmation = message) } }
    }
    fun resolveApproval(approved: Boolean) { pendingApproval?.complete(approved) }
    fun clearApproval() { pendingApproval = null; mutable.update { it.copy(confirmation = null) } }
}
