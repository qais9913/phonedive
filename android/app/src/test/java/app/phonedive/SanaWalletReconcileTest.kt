package app.phonedive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SanaWalletReconcileTest {
    private val now=1_800_000_000_000L
    private val source=SanaBankParser.fingerprint("test.bank","Test bank","Debited JOD 12.50")
    private fun bank(id:String,at:Long=now,bodyHash:String=source,key:String=id,kind:SanaKind=SanaKind.DEBIT)=
        SanaEntry(id=id,kind=kind,title="خصم من إشعار",at=at,fils=12_500,source=bodyHash,
            eventIds=listOf(SanaBankParser.eventFingerprint("test.bank",key,at,bodyHash)))
    private fun manual(id:String,at:Long=now)=SanaEntry(id=id,kind=SanaKind.DEBIT,title="غداء",at=at,fils=12_500)
    private fun admit(rows:List<SanaEntry>,row:SanaEntry,outcome:SanaMoneyOutcome):SanaEntry{
        val r=SanaReconcile.admit(rows,row)
        assertEquals(outcome,r.outcome)
        return r.row!!
    }
    @Test fun manualThenBankReviewAndExplicitMerge(){
        val m=admit(emptyList(),manual("manual"),SanaMoneyOutcome.RECORDED)
        val b=admit(listOf(m),bank("alert",now+1000),SanaMoneyOutcome.REVIEW)
        assertTrue(b.review)
        assertEquals(-12500L,SanaMoney.balance(listOf(m,b)))
        val merged=SanaReconcile.resolve(listOf(m,b),"alert","manual")!!
        assertEquals(1,merged.size)
        assertEquals("غداء",merged.single().title)
        assertEquals(b.eventIds,merged.single().eventIds)
        assertEquals(source,merged.single().source)
        assertEquals(-12500L,SanaMoney.balance(merged))
        val repeated=b.copy(id="replay",review=false)
        assertEquals(SanaMoneyOutcome.DUPLICATE,SanaReconcile.admit(merged,repeated).outcome)
    }
    @Test fun bankThenManualReviewAndPreserveNote(){
        val b=bank("bank").copy(title="بطاقة")
        val m=admit(listOf(b),manual("manual",now+10_000).copy(text="الوجبة"),SanaMoneyOutcome.REVIEW)
        val merged=SanaReconcile.resolve(listOf(b,m),"manual","bank")!!.single()
        assertEquals("غداء",merged.title)
        assertTrue(merged.text.contains("بطاقة"))
        assertTrue(merged.text.contains("الوجبة"))
        assertEquals(b.eventIds,merged.eventIds)
        assertFalse(merged.review)
    }
    @Test fun exactReplayOnlyIsSuppressedEvenWhenAwaitingReview(){
        val m=manual("manual")
        val b=admit(listOf(m),bank("alert"),SanaMoneyOutcome.REVIEW)
        assertEquals(SanaMoneyOutcome.DUPLICATE,SanaReconcile.admit(listOf(m,b),b.copy(id="replay",review=false)).outcome)
        assertNull(SanaReconcile.admit(listOf(m,b),b.copy(id="replay",review=false)).row)
    }
    @Test fun identicalBodyDistinctOccurrenceCanBeCountedSeparately(){
        val a=bank("a")
        val b=admit(listOf(a),bank("b",now+2000,key="new-notification"),SanaMoneyOutcome.REVIEW)
        assertEquals(-12500L,SanaMoney.balance(listOf(a,b)))
        val resolved=SanaReconcile.resolve(listOf(a,b),"b",null)!!
        assertEquals(2,resolved.size)
        assertEquals(-25000L,SanaMoney.balance(resolved))
        assertTrue(resolved.none{it.review})
    }
    @Test fun similarBankAlertsCanBeMergedWithoutLosingEitherEvent(){
        val a=bank("a")
        val b=admit(listOf(a),bank("b",now+1000,key="updated"),SanaMoneyOutcome.REVIEW)
        val merged=SanaReconcile.resolve(listOf(a,b),"b","a")!!.single()
        assertEquals((a.eventIds+b.eventIds).toSet(),merged.eventIds.toSet())
        assertEquals(SanaMoneyOutcome.DUPLICATE,SanaReconcile.admit(listOf(merged),b.copy(id="replay")).outcome)
    }
    @Test fun distinctSameAmountTransactionsRemainSeparateByDefault(){
        val a=bank("a")
        val other=SanaBankParser.fingerprint("test.bank","Test bank","Purchase of JOD 12.50 different merchant")
        assertEquals(SanaMoneyOutcome.RECORDED,SanaReconcile.admit(listOf(a),bank("b",bodyHash=other)).outcome)
        assertEquals(SanaMoneyOutcome.RECORDED,SanaReconcile.admit(listOf(manual("m1")),manual("m2")).outcome)
        assertEquals(SanaMoneyOutcome.RECORDED,SanaReconcile.admit(listOf(manual("m1")),bank("credit",kind=SanaKind.CREDIT)).outcome)
        assertEquals(SanaMoneyOutcome.RECORDED,SanaReconcile.admit(listOf(manual("m1")),bank("later",now+600001)).outcome)
    }
    @Test fun rejectsMergingWrongDirectionOrAmountAndCannotDoubleCountOverlappingEvent(){
        val a=bank("a")
        val b=admit(listOf(a),bank("b",now+1000),SanaMoneyOutcome.REVIEW)
        assertNull(SanaReconcile.resolve(listOf(a,b,manual("wrong").copy(fils=1)),"b","wrong"))
        val distinct=bank("c",now+2000)
        val overlap=a.copy(id="backup",eventIds=a.eventIds+distinct.eventIds)
        val pending=admit(listOf(a),overlap,SanaMoneyOutcome.REVIEW)
        assertNull(SanaReconcile.resolve(listOf(a,pending),"backup",null))
        assertNotNull(SanaReconcile.resolve(listOf(a,pending),"backup","a"))
    }
    @Test fun backupPreservesReviewAndOldEntriesDefaultToConfirmed(){
        val m=manual("manual")
        val pending=admit(listOf(m),bank("alert"),SanaMoneyOutcome.REVIEW)
        val rows=listOf(m,pending)
        val pass="private-wallet-test-password".toCharArray()
        assertEquals(rows,SanaBackup.decrypt(SanaBackup.encrypt(rows,pass),pass))
        val legacy=JSONObject().put("id","old").put("kind","DEBIT").put("title","old purchase").put("at",now).put("fils",12500)
        val decoded=SanaEntry.from(legacy)
        assertFalse(decoded.review)
        assertTrue(decoded.eventIds.isEmpty())
        assertEquals(-12500L,SanaMoney.balance(listOf(decoded)))
        // Confirmed separate transactions in a single backup should not be reclassified merely by restoring together.
        val one=bank("one")
        val two=bank("two",now+1000)
        assertEquals(SanaMoneyOutcome.RECORDED,SanaReconcile.admit(listOf(one),two,matchPool=emptyList()).outcome)
    }
    @Test fun hashesDoNotExposeRawNotificationIdentity(){
        val raw="test-notification-key-PRIVATE"
        val hash=SanaBankParser.eventFingerprint("test.bank",raw,now,source)
        assertTrue(hash.matches(Regex("[0-9a-f]{64}")))
        assertFalse(hash.contains(raw))
        assertNotEquals(hash,SanaBankParser.eventFingerprint("test.bank",raw,now+1,source))
    }
}
