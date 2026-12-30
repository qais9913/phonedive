package app.phonedive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class MalakPhraseTest {
    @Test fun exactArabicNames() {
        listOf("يا مَلَك", "يا أبو ملك", "يا ابو ملك!", "يا ملك؟").forEach { assertTrue(it, MalakPhrase.matches(it)) }
    }
    @Test fun rejectIncidentalSpeech() {
        listOf("ملك", "أبو ملك", "يا ملك افتح واتساب", "سلم لي على ابو ملك", "Hey Jarvis", "").forEach { assertFalse(it, MalakPhrase.matches(it)) }
    }
}
