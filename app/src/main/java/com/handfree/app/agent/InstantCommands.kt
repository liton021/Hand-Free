package com.handfree.app.agent

data class InstantCommand(
    val action: DeviceAction,
    val repeat: Int = 1,
)

/** Match a complete request. Anything ambiguous stays with the planner. */
object InstantCommands {
    private val whitespace = Regex("\\s+")
    private val address = Regex("^(?:hey hand free|hand free|হ্যান্ড ফ্রি)(?:,|\\s)+", RegexOption.IGNORE_CASE)
    private val openApp = Regex(
        "(?:open|খোলো|খুলো|খুলুন) (.{1,60})|(.{1,60}) (?:খোলো|খুলো|খুলুন)",
        RegexOption.IGNORE_CASE,
    )
    private val countWords = mapOf(
        "one" to 1, "এক" to 1, "১" to 1,
        "two" to 2, "দুই" to 2, "২" to 2,
        "three" to 3, "তিন" to 3, "৩" to 3,
        "four" to 4, "চার" to 4, "৪" to 4,
        "five" to 5, "পাঁচ" to 5, "৫" to 5,
    )
    private val englishScroll = Regex(
        "scroll (up|down)(?: ([1-5]|one|two|three|four|five)(?: (?:times?|steps?|notches?|lines?))?)?",
    )
    private val bengaliScroll = Regex(
        "(?:(নিচে|নীচে|উপরে|ওপরে) স্ক্রল|স্ক্রল (নিচে|নীচে|উপরে|ওপরে))(?: করো| করুন| কর)?" +
            "(?: (এক|দুই|তিন|চার|পাঁচ|[1-5১-৫])(?: (?:বার|ধাপ|লাইন))?)?",
    )
    private val earlyKinds = setOf("home", "back", "recents", "notifications")
    private val smallScroll = Regex("(?:একটু|আরেকটু) (নিচে|নীচে|উপরে|ওপরে)(?: স্ক্রল(?: করো| করুন)?| নামাও| ওঠাও| যাও)?")

    fun match(raw: String, resolveApp: (String) -> String? = { null }): InstantCommand? {
        if (raw.length > 100 || raw.any { it == '\n' || it == '\r' }) return null
        val text = raw.trim().trimEnd('.', '!', '।').trim().replace(whitespace, " ")
            .replaceFirst(address, "")
        val normalized = text.lowercase()

        fun global(kind: String, description: String) = InstantCommand(DeviceAction(kind, description))

        when (normalized) {
            "home", "go home", "home screen", "মূল স্ক্রিন", "মূল স্ক্রিনে যাও", "হোম", "হোমে যাও", "হোমে ফিরে যাও", "হোমে ফিরো" ->
                return global("home", "হোম স্ক্রিনে যাচ্ছি")
            "back", "go back", "previous page", "আগের পেজে যাও", "পেছনে যাও", "পিছনে যাও", "ফিরে যাও" ->
                return global("back", "আগের স্ক্রিনে ফিরছি")
            "recents", "recent apps", "recent applications", "সাম্প্রতিক অ্যাপ", "খোলা অ্যাপ দেখাও" ->
                return global("recents", "সাম্প্রতিক অ্যাপ দেখাচ্ছি")
            "notifications", "open notifications", "নোটিফিকেশন", "নোটিফিকেশন দেখাও", "নোটিফিকেশন খুলুন" ->
                return global("notifications", "নোটিফিকেশন দেখাচ্ছি")
        }

        smallScroll.matchEntire(normalized)?.let { return scroll(it.groupValues[1], null, 0.15f) }
        englishScroll.matchEntire(normalized)?.let {
            return scroll(it.groupValues[1], it.groups[2]?.value, if (normalized.endsWith("line") || normalized.endsWith("lines")) 0.1f else null)
        }
        bengaliScroll.matchEntire(normalized)?.let {
            return scroll(it.groups[1]?.value ?: it.groupValues[2], it.groups[3]?.value, if (normalized.endsWith("লাইন")) 0.1f else null)
        }

        val launch = openApp.matchEntire(text) ?: return null
        val name = (launch.groups[1]?.value ?: launch.groupValues[2]).trim()
        val resolvedName = name.removeSuffix(" অ্যাপ")
        val packageName = resolveApp(resolvedName) ?: return null
        return InstantCommand(DeviceAction("launch_app", "$name খুলছি", packageName = packageName))
    }

    /** Only exact global navigation can skip the final speech result. */
    fun canStartEarly(raw: String): Boolean = match(raw)?.action?.kind in earlyKinds

    private fun scroll(word: String, countWord: String?, amount: Float? = null): InstantCommand {
        val down = word in setOf("down", "নিচে", "নীচে")
        val direction = if (down) "down" else "up"
        val count = countWord?.let { countWords[it] ?: it.singleOrNull()?.digitToIntOrNull() } ?: 1
        return InstantCommand(
            DeviceAction("scroll", if (down) "নিচে স্ক্রল করছি" else "উপরে স্ক্রল করছি", direction = direction, scrollAmount = amount),
            count,
        )
    }
}
