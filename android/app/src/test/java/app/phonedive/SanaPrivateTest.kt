package app.phonedive

import org.junit.Assert.*
import org.junit.Test

class SanaPrivateTest {
    @Test fun moneyIsExactAndBounded() {
        assertEquals(12550L,SanaMoney.parse("١٢٫٥٥"))
        assertEquals(300000L,SanaMoney.parse("300"))
        assertEquals(1L,SanaMoney.parse("0.001"))
        for(text in listOf("-1","0","1.2345","1,000","NaN","1e4","1000000000000"))assertNull(text,SanaMoney.parse(text))
    }
    @Test fun bankParserFailsClosed() {
        assertEquals(SanaKind.DEBIT to 12500L,SanaBankParser.parse("تم خصم ١٢٫٥ دينار"))
        assertEquals(SanaKind.CREDIT to 300000L,SanaBankParser.parse("Credited JOD 300"))
        assertNull(SanaBankParser.parse("Your OTP is 123456 for debited JOD 20"))
        assertNull(SanaBankParser.parse("Balance JOD 20"))
        assertNull(SanaBankParser.parse("Credited JOD 20; balance JOD 100"))
        assertNull(SanaBankParser.parse("Debited USD 20"))
        assertNull(SanaBankParser.parse("Debited JOD 1.2345"))
        assertNull(SanaBankParser.parse("تم خصم 10 دينار وتم إيداع 20 دينار"))
    }
    @Test fun walletAndActions() {
        val a=SanaRequest.parse("يا سنا، نزل لي راتب ٣٠٠") as SanaRequest.Money
        assertEquals(SanaKind.CREDIT,a.kind);assertEquals(300000L,a.fils)
        val b=SanaRequest.parse("سددت ١٢٫٥ : فاتورة") as SanaRequest.Money
        assertEquals(SanaKind.DEBIT,b.kind);assertEquals(12500L,b.fils)
        assertNull(SanaRequest.parse("لا تخصم 10"))
        assertEquals("wallet",(SanaRequest.parse("افتح المحفظة") as SanaRequest.Screen).page)
        assertEquals(SanaRequest.MicOff,SanaRequest.parse("وقف المايك والكاميرا"))
        assertEquals("tomorrow",(SanaRequest.parse("شو عندي بكرا") as SanaRequest.Screen).query)
    }
    @Test fun routineNeverExecutesExternalActions() {
        assertEquals(listOf("Calculator","Calendar"),SanaRoutine.safeApps("open Calculator; open Calendar"))
        assertNull(SanaRoutine.safeApps("open WhatsApp; send to X: secret"))
        assertNull(SanaRoutine.safeApps("open Calculator\nrun something"))
        assertNull(SanaRequest.parse("احفظ اختصار شراء : open Shop; pay"))
    }
    @Test fun scheduleCrossesMidnight() {
        assertTrue(FocusSchedule.active("22:00-06:00",23*60))
        assertTrue(FocusSchedule.active("22:00-06:00",2*60))
        assertFalse(FocusSchedule.active("22:00-06:00",12*60))
        assertFalse(FocusSchedule.active("99:00-06:00",1))
        assertEquals(30,FocusRequest.parse("وقف تطبيق Instagram لمدة 30 دقيقة")?.durationMinutes)
        assertEquals("09:00-17:00",FocusRequest.parse("block app Instagram daily from 09:00 to 17:00")?.dailyRange)
    }
    @Test fun validDateOnly() {
        assertNotNull(SanaRequest.parse("ذكرني 2027-01-07 09:00 : امتحان"))
        assertNull(SanaRequest.parse("ذكرني 2027-02-30 25:00 : خطأ"))
    }
    @Test fun backupRoundtripAndMoneySum() {
        val a=SanaEntry(id="a",kind=SanaKind.CREDIT,title="salary",fils=300000)
        val b=SanaEntry(id="b",kind=SanaKind.DEBIT,title="meal",fils=4500)
        val rows=listOf(a,b)
        assertEquals(295500,SanaMoney.balance(rows).toInt())
        val pass="test-passphrase-123".toCharArray()
        val bytes=SanaBackup.encrypt(rows,pass)
        assertFalse(bytes.toString(Charsets.UTF_8).contains("salary"))
        assertEquals(rows,SanaBackup.decrypt(bytes,pass))
        assertTrue(runCatching{SanaBackup.decrypt(bytes,"wrong-passphrase".toCharArray())}.isFailure)
        bytes[bytes.lastIndex]=(bytes.last().toInt() xor 1).toByte()
        assertTrue(runCatching{SanaBackup.decrypt(bytes,pass)}.isFailure)
    }
}
