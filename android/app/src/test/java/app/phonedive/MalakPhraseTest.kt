package app.phonedive
import org.junit.Assert.*
import org.junit.Test

class MalakPhraseTest {
    @Test fun exactSanaCalls() {
        listOf("يا سَنا", "هاي سنا!", "Hey Sana", "HEY SANA?").forEach {
            assertTrue(it, SanaWakeAliases.accepted(it))
        }
        assertEquals(0, SanaWakeAliases.index("يا سَنا"))
        assertEquals(1, SanaWakeAliases.index("هاي سنا!"))
        assertEquals(2, SanaWakeAliases.index("Hey Sana"))
    }
    @Test fun rejectIncidentalSpeech() {
        listOf("سنا", "يا ملك", "يا سنا افتح واتساب", "سلم لي على سنا", "Hey Jarvis", "").forEach {
            assertFalse(it, SanaWakeAliases.accepted(it))
        }
    }
    @Test fun reelsExactOnly() {
        assertEquals(QuickCommand.ScrollDown, QuickCommandMatcher.match("انزل تحت"))
        assertEquals(QuickCommand.ScrollDown, QuickCommandMatcher.match("الريل اللي بعده"))
        assertEquals(QuickCommand.ScrollUp, QuickCommandMatcher.match("الريل السابق"))
        assertNull(QuickCommandMatcher.match("انزل تحت وحط لايك"))
        assertNull(QuickCommandMatcher.match("لا تنزل تحت"))
    }
    @Test fun jordanianLocale() {
        assertEquals("ar-JO", VoiceLanguages.bcp47Locale("ar"))
        assertEquals("fr-FR", VoiceLanguages.bcp47Locale("fr"))
    }
}
