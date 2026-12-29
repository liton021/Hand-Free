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
            appendLine("A previous Live connection ended or rotated. Continue the SAME user task without asking the user to repeat it.")
            if (goal.isNotBlank()) appendLine("Current goal / last user request: $goal")
            if (currentApp.isNotBlank()) appendLine("Current foreground package: $currentApp")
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
            if (pendingConfirmation.isNotBlank()) appendLine("Pending confirmation shown to the user: $pendingConfirmation")
            appendLine("If an action outcome is uncertain, call get_screen and verify the current screen before acting. Do not repeat an action that already succeeded. Never claim success without tool confirmation.")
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

object LiveRotationPolicy {
    const val MAX_CONSECUTIVE_RETRIES = 3

    /** Rotate before the context is exhausted; the margin leaves room for a tool turn and summary. */
    fun shouldRotate(totalTokens: Int, contextLimit: Int): Boolean {
        if (totalTokens <= 0 || contextLimit <= 0) return false
        return totalTokens.toLong() * 5 >= contextLimit.toLong() * 4
    }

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

    fun retryDelayMillis(attempt: Int): Long = when (attempt.coerceAtLeast(0)) {
        0 -> 120L
        1 -> 400L
        else -> 900L
    }
}
