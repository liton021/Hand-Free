package com.handfree.app.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class SessionPhase(val label: String) {
    Teaching("দেখে শিখছি · ফোনে"),
    Connecting("সংযোগ হচ্ছে"),
    Standby("Hey Jarvis বলুন"),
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
    val approvalId: Long? = null,
    val sessionId: Long = 0,
    val taskId: Long = 0,
    val screenEnabled: Boolean = true,
) {
    val canUseScreen: Boolean get() = active && screenEnabled && when (phase) {
        SessionPhase.Standby, SessionPhase.Connecting, SessionPhase.Paused, SessionPhase.Idle, SessionPhase.Error -> false
        else -> true
    }
}

val SessionState.caption: String
    get() = confirmation ?: partial.ifBlank { response }.ifBlank { utterance }

object SessionStore {
    data class ApprovalPrompt(val id: Long, val response: CompletableDeferred<Boolean>)

    private val mutable = MutableStateFlow(SessionState())
    val state = mutable.asStateFlow()
    private var pendingApproval: ApprovalPrompt? = null
    private var nextApprovalId = 0L
    private var nextSessionId = 0L
    val controls = Channel<SessionControl>(Channel.CONFLATED)

    fun begin(phase: SessionPhase = SessionPhase.Listening) {
        cancelApproval()
        while (controls.tryReceive().isSuccess) { /* Drop controls from an ended session. */ }
        mutable.value = SessionState(active = true, phase = phase, sessionId = ++nextSessionId)
    }
    fun allowScreen(enabled: Boolean) { mutable.update { it.copy(screenEnabled = enabled) } }
    fun newTask() { mutable.update { it.copy(taskId = it.taskId + 1) } }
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
        cancelApproval()
        mutable.update { it.copy(active = false, confirmation = null, approvalId = null, partial = "", utterance = "", response = "", phase = if (it.error == null) SessionPhase.Idle else SessionPhase.Error) }
    }
    fun clear() { if (!mutable.value.active) mutable.value = SessionState() }
    fun requestApproval(message: String): ApprovalPrompt {
        cancelApproval()
        val prompt = ApprovalPrompt(++nextApprovalId, CompletableDeferred())
        if (mutable.value.active) {
            pendingApproval = prompt
            mutable.update { it.copy(phase = SessionPhase.Confirming, confirmation = message, approvalId = prompt.id) }
        } else prompt.response.complete(false)
        return prompt
    }
    fun resolveApproval(id: Long, approved: Boolean) {
        pendingApproval?.takeIf { it.id == id }?.response?.complete(approved)
    }
    fun clearApproval(prompt: ApprovalPrompt) {
        if (pendingApproval !== prompt) return
        pendingApproval = null
        prompt.response.complete(false)
        mutable.update { it.copy(confirmation = null, approvalId = null) }
    }
    fun cancelApproval() { pendingApproval?.let(::clearApproval) }
}
