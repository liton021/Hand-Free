package com.handfree.app.agent

/** The main-thread owner invalidates outstanding work before allowing another turn. */
class LiveControl {
    data class Ticket(val generation: Long, val id: String)

    private var generation = 0L
    private var outstanding: Ticket? = null
    private val seen = linkedSetOf<String>()
    private var actions = 0
    var waitingForSpeech = true
        private set

    fun invalidate() {
        generation++
        outstanding = null
        actions = 0
        waitingForSpeech = true
    }

    fun userSpoke() {
        waitingForSpeech = false
        actions = 0
    }

    fun cancel(id: String): Boolean {
        if (id.isBlank()) return false
        remember(id)
        if (outstanding?.id != id) return false
        invalidate()
        return true
    }

    fun start(id: String, changesDevice: Boolean): Ticket? {
        // Without a stable call ID a write cannot be de-duplicated across reconnects.
        if (changesDevice && id.isBlank()) return null
        if (id.isNotBlank() && !remember(id)) return null
        if (outstanding != null || waitingForSpeech || actions >= 24) return null
        if (changesDevice) actions++
        return Ticket(generation, id).also { outstanding = it }
    }

    fun valid(ticket: Ticket): Boolean = ticket === outstanding && ticket.generation == generation

    fun finish(ticket: Ticket) {
        if (valid(ticket)) outstanding = null
    }

    private fun remember(id: String): Boolean {
        if (!seen.add(id)) return false
        if (seen.size > 512) seen.remove(seen.first())
        return true
    }
}

/** A single send budget covers periodic frames, action refreshes, and canvas changes. */
class LiveFrameBudget {
    private var lastSent: Long? = null
    private var lastInspected: Long? = null
    private var refresh = true

    fun afterAction() { refresh = true }

    fun due(now: Long, changed: Boolean): Boolean {
        if (lastSent?.let { now - it < 1_000 } == true) return false
        if (lastInspected?.let { now - it < 450 } == true) return false
        return changed || refresh || lastInspected?.let { now - it >= 2_000 } != false
    }

    fun inspected(now: Long) { lastInspected = now }

    fun sent(now: Long) {
        lastSent = now
        lastInspected = now
        refresh = false
    }
}

/** Results sent to the model distinguish Android accepting an action from proof of its effect. */
fun DeviceAction.observedEffect(before: ScreenSnapshot, after: ScreenSnapshot, result: ActionResult): String {
    if (!result.success) return "rejected"
    if (after.packageName in setOf("locked", "unavailable", "") || after.protectedWindow) return "unverified"
    return when (kind) {
        "launch_app" -> if (packageName == after.packageName) "app_visible" else "unverified"
        "type_text" -> {
            val original = before.nodes.firstOrNull { it.id == nodeId }
            if (original != null && after.sameWindowAs(before) && after.nodes.any {
                it.editable && !it.password && it.path == original.path && it.viewId == original.viewId &&
                    (it.label == text || it.label.startsWith("$text / "))
            }) "text_visible" else "unverified"
        }
        else -> if (before.sameScreenAs(after)) "unverified" else "screen_changed"
    }
}
