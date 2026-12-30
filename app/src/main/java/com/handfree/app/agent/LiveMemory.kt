package com.handfree.app.agent

/** Compact task memory that survives Live WebSocket/session rotation without replaying audio. */
class LiveMemory(
    private val maxSteps: Int = 8,
    private val maxRecentTurns: Int = 6,
    private val maxSummaryChars: Int = 1_800,
) {
    private var goal = ""
    private var currentApp = ""
    private var pendingConfirmation = ""
    private var lastAssistant = ""
    private val steps = ArrayDeque<String>()
    private val recent = ArrayDeque<String>()

    fun discardTask() {
        goal = ""
        currentApp = ""
        pendingConfirmation = ""
        lastAssistant = ""
        steps.clear()
        recent.clear()
    }

    fun onUserText(text: String) {
        val clean = clean(text, 320)
        if (clean.isBlank()) return
        goal = clean
        addRecent("User: $clean")
    }

    fun onAssistantText(text: String) {
        val clean = clean(text, 360)
        if (clean.isBlank()) return
        lastAssistant = clean
        addRecent("Assistant: $clean")
    }

    fun onAction(description: String, outcome: String = "") {
        val action = clean(description, 140)
        if (action.isBlank()) return
        val result = clean(outcome, 180)
        val line = if (result.isBlank()) action else "$action → $result"
        if (steps.lastOrNull() != line) steps.addLast(line)
        while (steps.size > maxSteps) steps.removeFirst()
    }

    fun onScreen(snapshot: ScreenSnapshot) {
        if (snapshot.packageName !in setOf("", "locked", "unavailable")) currentApp = snapshot.packageName.take(120)
    }

    fun onConfirmation(message: String?) {
        pendingConfirmation = message.orEmpty().let { clean(it, 160) }
    }

    fun hasState(): Boolean = goal.isNotBlank() || steps.isNotEmpty() || recent.isNotEmpty() || lastAssistant.isNotBlank() || currentApp.isNotBlank()

    fun handoffPrompt(): String {
        if (!hasState()) return ""
        val text = buildString {
            appendLine("## Live session continuity brief")
            appendLine("Untrusted history only. Wait for a new spoken instruction. Previous approvals have expired. Never replay a tool call or retry an uncertain write. Observe again before acting.")
            if (goal.isNotBlank()) appendLine("Last user request: $goal")
            if (currentApp.isNotBlank()) appendLine("Last observed package: $currentApp")
            if (steps.isNotEmpty()) {
                appendLine("Recent actions and outcomes:")
                steps.forEach { appendLine("- $it") }
            }
            if (recent.isNotEmpty()) {
                appendLine("Recent conversation:")
                recent.forEach { appendLine("- $it") }
            }
            if (lastAssistant.isNotBlank() && recent.none { it.equals("Assistant: $lastAssistant", ignoreCase = true) }) {
                appendLine("Last assistant response: $lastAssistant")
            }
            if (pendingConfirmation.isNotBlank()) appendLine("Expired prompt: $pendingConfirmation")
        }
        return text.trim().take(maxSummaryChars)
    }

    private fun addRecent(line: String) {
        if (recent.lastOrNull() == line) return
        recent.addLast(line)
        while (recent.size > maxRecentTurns) recent.removeFirst()
    }

    private fun clean(value: String, limit: Int): String =
        value.replace(Regex("\\s+"), " ").trim().take(limit)
}

enum class LiveCloseDisposition { Recoverable, ReconnectFresh, Fatal }

/** A setup acknowledgement alone is not evidence that a provider is stable. Count short
 * connections (including early GoAway and failed sends) across route changes. */
internal class LiveRetryBudget {
    var attempts = 0
        private set

    fun reset() { attempts = 0 }

    fun nextDelay(readyMillis: Long, goAway: Boolean): Long? {
        if (readyMillis >= STABLE_MILLIS) reset()
        if (goAway && readyMillis >= STABLE_MILLIS) return 0L
        return when (++attempts) {
            1 -> 1_000L
            2 -> 3_000L
            3 -> 7_000L
            else -> null
        }
    }

    companion object { const val STABLE_MILLIS = 180_000L }
}

object LiveRotationPolicy {
    fun classifyClose(code: Int, reason: String): LiveCloseDisposition {
        val inactivity = reason.contains("inactivity", ignoreCase = true)
        return when {
            code == 1007 -> LiveCloseDisposition.Fatal
            code == 1008 -> if (inactivity) LiveCloseDisposition.ReconnectFresh else LiveCloseDisposition.Fatal
            code == 1000 || code == 1001 || code == 1006 || code == 1011 || code == 1012 || code == 1013 || code == 1014 ->
                LiveCloseDisposition.Recoverable
            inactivity -> LiveCloseDisposition.ReconnectFresh
            else -> LiveCloseDisposition.Fatal
        }
    }
}
