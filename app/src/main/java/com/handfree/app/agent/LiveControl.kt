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

    /** Calls refused before start (e.g. arriving during speech) must stay refused on replay. */
    fun reject(id: String) {
        if (id.isNotBlank()) remember(id)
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

/** Numbers belong to one specific screen and never resolve to a replacement row. */
class NumberedControls private constructor(
    val screen: ScreenSnapshot,
    val buttons: List<ScreenNode>,
    private val createdAt: Long,
) {
    fun resolve(number: Int, fresh: ScreenSnapshot, now: Long): ScreenNode? {
        if (now - createdAt !in 0L until LIFETIME || !screen.sameCompleteScreenAs(fresh)) return null
        return buttons.getOrNull(number - 1)
    }

    fun describe(): String = buttons.mapIndexed { index, node ->
        "${index + 1}: ${node.label.ifBlank { node.role.substringAfterLast('.') }.take(75)}"
    }.joinToString("\n")

    companion object {
        const val LIFETIME = 15_000L
        fun create(screen: ScreenSnapshot, now: Long): NumberedControls? {
            if (screen.protectedWindow || !screen.treeComplete || screen.packageName in
                setOf("", "locked", "unavailable", "com.handfree.app") || ActionPolicy.isCredentialApp(screen.packageName) ||
                ActionPolicy.isSystemConsent(screen.packageName)) return null
            val buttons = screen.nodes.filter { node ->
                node.clickable && node.enabled && !node.password && node.bounds.area > 0 &&
                    node.bounds.right > 0 && node.bounds.bottom > 0 && node.bounds.top < screen.height && node.bounds.left < screen.width
            }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { it.id })).take(40)
            return if (buttons.isEmpty()) null else NumberedControls(screen, buttons, now)
        }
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
        "insert_text" -> if (after.sameWindowAs(before) && result.insertionVerified) "insertion_verified" else "unverified"
        "set_progress" -> {
            val original = before.nodes.firstOrNull { it.id == nodeId }
            val goal = original?.slider?.target(percent ?: return "unverified") ?: return "unverified"
            val reading = after.nodes.singleOrNull { it.viewId == original.viewId && it.path == original.path && it.bounds == original.bounds && !it.password }?.slider
            if (after.sameWindowAs(before) && reading != null && kotlin.math.abs(reading.current - goal) < .001f) "slider_verified" else "unverified"
        }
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
