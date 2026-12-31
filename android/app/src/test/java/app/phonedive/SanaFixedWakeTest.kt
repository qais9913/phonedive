package app.phonedive

import org.junit.Assert.*
import org.junit.Test

class SanaFixedWakeTest {
    @Test fun ArabicPhraseWithDiacritics() {
        assertTrue(SanaWakeAliases.recognized("يَا سَنَا!"))
        assertTrue(SanaWakeAliases.recognized("يا سنا"))
    }
    @Test fun AlternativeSpellingFromJordanianSpeech() {
        assertTrue(SanaWakeAliases.recognized("يا سنة"))
        assertTrue(SanaWakeAliases.recognized("ياسنة"))
        assertTrue(SanaWakeAliases.recognized("يأسنا"))
        assertTrue(SanaWakeAliases.recognized("يأسنن"))
        assertTrue(SanaWakeAliases.recognized("يا سناء"))
        assertTrue(SanaWakeAliases.recognized("يأسينا"))
        assertTrue(SanaWakeAliases.recognized("يا سنا يا سنة"))
    }
    @Test fun RejectSimilarNames() {
        for (s in listOf("يا سامي", "يا سالم", "يا سارة", "يا سمك", "يا نام", "يا سناء الدين", "يا أسامة"))
            assertFalse(s, SanaWakeAliases.recognized(s))
    }
    @Test fun RejectIncidentalSpeechAndUnrelatedAudio() {
        for (s in listOf("", "سنا", "سنة جديدة", "السلام عليكم", "مرحبا يا سنا", "يا سنا افتح واتساب", "يا سيا مي"))
            assertFalse(s, SanaWakeAliases.recognized(s))
    }
    @Test fun RecognizeExplicitEnglishAliases() {
        assertTrue(SanaWakeAliases.recognized("Hey Sana"))
        assertTrue(SanaWakeAliases.recognized("هاي سنا"))
    }
}
