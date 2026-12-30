package app.phonedive

import org.junit.Assert.*
import org.junit.Test

class PersonalAssistantTest {
    @Test fun explicitNotesAndReadRequests() {
        assertEquals(JournalRequest.Save("اليوم اشتريت قهوة"),JournalRequest.parse("احفظ اليوم اشتريت قهوة"))
        assertEquals(JournalRequest.Read(false),JournalRequest.parse("شو سجلنا؟"))
        assertEquals(JournalRequest.Read(true),JournalRequest.parse("شو سجلنا اليوم؟"))
        assertNull(JournalRequest.parse("ما بدي تحفظ هاي الرسالة"))
    }
    @Test fun exactTextAndRecipientRequired() {
        val intent = DirectWhatsApp.parse("ابعت لسمرين: جاهز")!!
        assertEquals(DirectTextIntent("سمرين","جاهز"),intent)
        assertEquals(DirectTextIntent("صابر","جاهز"),DirectWhatsApp.parse("ابعت لي لصابر اكتب له جاهز"))
        fun verify(pkg: String="com.whatsapp",headers:List<String> = listOf("سمرين"),drafts:List<String> = listOf("جاهز"),quotes:List<String> = emptyList(),sensitive:Boolean=false,send:Boolean=true) =
            DirectWhatsApp.matches(intent,pkg,headers,drafts,quotes,sensitive,send)
        assertTrue(verify())
        assertFalse(verify(pkg="com.bank"))
        assertFalse(verify(headers=listOf("سمرين ب")))
        assertFalse(verify(headers=listOf("سمرين","صابر")))
        assertFalse(verify(drafts=listOf("جاهز غدًا")))
        assertFalse(verify(quotes=listOf("صابر")))
        assertFalse(verify(sensitive=true))
        assertFalse(verify(send=false))
        assertNull(DirectWhatsApp.parse("ابعت للجميع: جاهز"))
        assertNull(DirectWhatsApp.parse("لا تبعت لسمرين: جاهز"))
        assertNull(DirectWhatsApp.parse("ابعت لسمرين"))
    }
    @Test fun namedReplyRequiresExactQuoteAndGroup() {
        val intent=DirectWhatsApp.parse("رد على صابر في جروب دليفري: جاهز")!!
        assertTrue(DirectWhatsApp.matches(intent,"com.whatsapp",listOf("دليفري"),listOf("جاهز"),listOf("صابر"),false,true))
        assertFalse(DirectWhatsApp.matches(intent,"com.whatsapp",listOf("دليفري"),listOf("جاهز"),listOf("سمرين"),false,true))
        assertFalse(DirectWhatsApp.matches(intent,"com.whatsapp",listOf("دليفري"),listOf("جاهز"),emptyList(),false,true))
        assertNull(DirectWhatsApp.parse("رد على آخر رسالة في جروب دليفري: جاهز"))
    }
}
