package app.phonedive

/** Explicit phrases for the fixed Sana identity. Each pronunciation is independently enrolled. */
internal object SanaWakeAliases {
    val phrases = listOf("يا سنا", "هاي سنا", "Hey Sana")
    fun index(text: String): Int = phrases.indexOfFirst { Words.norm(it) == Words.norm(text) }
    fun accepted(text: String): Boolean = index(text) >= 0
}
