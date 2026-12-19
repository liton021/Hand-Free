package com.handfree.app.agent

/**
 * Small, deterministic commands that never need a model round trip.
 *
 * These are intentionally exact phrases. A sentence such as "scroll down and
 * open YouTube" stays on the planner path so a short partial transcript cannot
 * perform only its first clause by accident.
 */
data class InstantCommand(
    val action: DeviceAction,
    val key: String,
    val repeat: Int = 1,
)

object InstantCommands {
    private val conjunction = Regex("\\b(and|then|into|to|with|for)\\b|এবং|তারপর|দিকে|দিয়ে|জন্য")
    private val countWords = mapOf(
        "one" to 1, "এক" to 1,
        "two" to 2, "দুই" to 2,
        "three" to 3, "তিন" to 3,
        "four" to 4, "চার" to 4,
        "five" to 5, "পাঁচ" to 5,
    )

    fun match(raw: String): InstantCommand? {
        if (raw.length > 100 || raw.contains('\n')) return null
        var text = raw.lowercase().trim()
            .trim('.', '!', '?', '।', ' ', '၊')
            .replace(Regex("\\s+"), " ")
        text = text.removePrefix("hey hand free ").removePrefix("hand free ")
            .removePrefix("হ্যান্ড ফ্রি ").trim()
        if (text.isBlank() || conjunction.containsMatchIn(text)) return null

        fun global(kind: String, key: String, description: String) = InstantCommand(
            DeviceAction(kind, description), key,
        )

        when (text) {
            "home", "go home", "home screen", "মূল স্ক্রিন", "মূল স্ক্রিনে যাও", "হোম", "হোমে যাও", "হোমে ফিরে যাও", "হোমে ফিরো" ->
                return global("home", "home", "হোম স্ক্রিনে যাচ্ছি")
            "back", "go back", "previous page", "আগের পেজে যাও", "পেছনে যাও", "পিছনে যাও", "ফিরে যাও" ->
                return global("back", "back", "আগের স্ক্রিনে ফিরছি")
            "recents", "recent apps", "recent applications", "সাম্প্রতিক অ্যাপ", "খোলা অ্যাপ দেখাও" ->
                return global("recents", "recents", "সাম্প্রতিক অ্যাপ দেখাচ্ছি")
            "notifications", "open notifications", "নোটিফিকেশন", "নোটিফিকেশন দেখাও", "নোটিফিকেশন খুলুন" ->
                return global("notifications", "notifications", "নোটিফিকেশন দেখাচ্ছি")
        }

        val openName = when {
            text.startsWith("open ") -> text.removePrefix("open ").trim()
            text.startsWith("অ্যাপ খুলো ") -> text.removePrefix("অ্যাপ খুলো ").trim()
            text.startsWith("অ্যাপ খুলুন ") -> text.removePrefix("অ্যাপ খুলুন ").trim()
            text.startsWith("খুলো ") -> text.removePrefix("খুলো ").trim()
            text.startsWith("খুলুন ") -> text.removePrefix("খুলুন ").trim()
            else -> ""
        }
        if (openName.isNotBlank() && openName.length <= 60 && openName.split(' ').size <= 4 && !conjunction.containsMatchIn(openName)) {
            return InstantCommand(DeviceAction("launch_app", "$openName খুলছি", appName = openName), "open-$openName")
        }

        val scrollWords = text.split(' ')
        val direction = when {
            scrollWords.any { it in setOf("down", "নিচে") } -> "down"
            scrollWords.any { it in setOf("up", "উপরে") } -> "up"
            else -> null
        }
        val scrollPhrase = text.startsWith("scroll ") || text.startsWith("স্ক্রল ") ||
            text.startsWith("নিচে স্ক্রল") || text.startsWith("উপরে স্ক্রল")
        if (scrollPhrase && direction != null && scrollWords.size <= 5) {
            val count = scrollWords.firstNotNullOfOrNull { word -> countWords[word] ?: word.toIntOrNull() } ?: 1
            if (count in 1..5) return InstantCommand(
                DeviceAction("scroll", if (direction == "down") "নিচে স্ক্রল করছি" else "উপরে স্ক্রল করছি", direction = direction),
                "scroll-$direction-$count",
                count,
            )
        }
        return null
    }

    /** Only unambiguous global navigation starts before speech recognition finishes. */
    fun canStartEarly(raw: String): Boolean = match(raw)?.key in setOf("home", "back", "recents", "notifications")
}
