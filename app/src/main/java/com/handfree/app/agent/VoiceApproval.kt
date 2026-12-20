package com.handfree.app.agent

/**
 * The spoken yes/no that gates an action. Kept separate from the UI so the
 * approval wording and parsing can be unit tested without Android.
 */
object VoiceApproval {
    const val TAIL = "নিশ্চিত করতে হ্যাঁ, বাতিল করতে না বলুন।"

    fun prompt(summary: String) = "অনুমতি দেবেন? ${summary.take(1_600)}। $TAIL"

    fun retryPrompt() = "হ্যাঁ অথবা না বলুন।"

    fun parse(text: String): Boolean? = VoiceCommands.approval(text)
}
