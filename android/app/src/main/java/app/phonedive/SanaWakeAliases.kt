package app.phonedive

/** Explicit phrases for the fixed Sana identity. Each pronunciation is independently enrolled. */
internal object SanaWakeAliases {
    val phrases = listOf("يا سنا", "هاي سنا", "Hey Sana")
    fun index(text: String): Int = phrases.indexOfFirst { Words.norm(it) == Words.norm(text) }
    fun accepted(text: String): Boolean = index(text) >= 0

    // Arabic ASR can join the vocative particle or spell Sana with a taa marbuta.
    // Keep exact whole utterances, not substring, sound-alike names or arbitrary commands.
    private val recognitionForms = setOf("ياسنا", "ياسنه", "ياسناء", "ياسنن", "ياسينا", "هايسنا", "هايسنه", "haisana", "heysana")
    fun recognized(text: String): Boolean {
        val compact = Words.norm(text).replace(" ", "")
        if (compact in recognitionForms) return true
        // Repeating the call without a break is also a wake request. Never accept arbitrary suffixes.
        return recognitionForms.any { first ->
            compact.startsWith(first) && compact.removePrefix(first) in recognitionForms
        }
    }
}
