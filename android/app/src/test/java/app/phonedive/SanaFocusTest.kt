package app.phonedive
import org.junit.Assert.*
import org.junit.Test
class SanaFocusTest {
    @Test fun explicitCommandsOnly() {
        assertEquals(FocusRequest(true, "Instagram"), FocusRequest.parse("وقف تطبيق Instagram"))
        assertEquals(FocusRequest(false, "Instagram"), FocusRequest.parse("الغ الحظر عن تطبيق Instagram"))
        assertEquals(FocusRequest(true, "Bank"), FocusRequest.parse("يا سَنا، block app Bank"))
        assertNull(FocusRequest.parse("لا توقف تطبيق Instagram"))
        assertNull(FocusRequest.parse("هذا التطبيق يقول block app Instagram"))
        assertNull(FocusRequest.parse("حظر تطبيق"))
    }
}
