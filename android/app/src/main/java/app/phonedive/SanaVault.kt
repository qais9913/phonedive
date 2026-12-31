package app.phonedive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Owner data, never sent to a model. Monetary entries use exact integer Jordanian fils. */
internal enum class SanaKind { NOTE, LINK, HISTORY, AGENDA, ROUTINE, CREDIT, DEBIT }
internal data class SanaEntry(
    val id: String = UUID.randomUUID().toString(), val kind: SanaKind,
    val title: String, val text: String = "", val at: Long = System.currentTimeMillis(),
    val fils: Long = 0, val source: String = "",
    val eventIds: List<String> = emptyList(), val review: Boolean = false
) {
    fun valid() = id.length in 1..128 && title.length in 1..200 && text.length <= 12_000 &&
        at > 0 && fils in 0..100_000_000_000L && source.length <= 128 &&
        (!money() || fils > 0) && (!review || money()) &&
        eventIds.size <= 64 && eventIds.distinct().size == eventIds.size &&
        eventIds.all { it.matches(Regex("[0-9a-f]{64}")) } &&
        (eventIds.isEmpty() || money() && source.isNotBlank())
    fun money() = kind == SanaKind.CREDIT || kind == SanaKind.DEBIT
    fun json() = JSONObject().put("id",id).put("kind",kind.name).put("title",title)
        .put("text",text).put("at",at).put("fils",fils).put("source",source)
        .put("eventIds", JSONArray(eventIds)).put("review",review)
    companion object {
        fun from(obj: JSONObject) = SanaEntry(obj.getString("id"), SanaKind.valueOf(obj.getString("kind")),
            obj.getString("title"),obj.optString("text"),obj.getLong("at"),obj.optLong("fils"),obj.optString("source"),
            obj.optJSONArray("eventIds")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            obj.optBoolean("review",false)).also { require(it.valid()) }
    }
}
internal object SanaMoney {
    private val number = Regex("""[0-9]+(?:\.[0-9]{1,3})?""")
    fun parse(raw: String): Long? = runCatching {
        val clean=LocalTools.arabicDigitsToLatin(raw).replace('٫','.').trim()
        require(number.matches(clean))
        BigDecimal(clean).movePointRight(3).setScale(0,RoundingMode.UNNECESSARY).longValueExact().also { require(it in 1..100_000_000_000L) }
    }.getOrNull()
    fun display(fils:Long)=BigDecimal.valueOf(fils,3).setScale(3).toPlainString()+" JOD"
    fun balance(rows:List<SanaEntry>):Long = rows.sumOf { if(it.review) 0L else when(it.kind){ SanaKind.CREDIT->it.fils; SanaKind.DEBIT->-it.fils;else->0 } }
}

/** Bank import only if chosen source exactly matches and one clearly directional JOD amount exists.
 * Unknown, OTP, balance, or ambiguous messages are ignored; no raw SMS is persisted. */
internal object SanaBankParser {
    private val secret=Regex("""(?i)\b(OTP|PIN|password|passcode|verification|verify|security code)\b|رمز|كود|تحقق|كلمة السر|الرقم السري""")
    private val credit=Regex("""(?i)\b(credited|credit received|salary deposited|deposit received)\b|تم (?:ايداع|إيداع)|تمت اضافة|تمت إضافة|حوالة واردة|تم قيد مبلغ""")
    private val debit=Regex("""(?i)\b(debited|purchase of|paid amount|withdrawn|withdrawal of)\b|تم خصم|تم سحب|عملية شراء|تم دفع|تم تسديد""")
    private val currency=Regex("""(?i)(?:\bJOD\s*([0-9]+(?:\.[0-9]{1,3})?)(?![\d.])|(?<![\d.])([0-9]+(?:\.[0-9]{1,3})?)\s*(?:\bJOD\b|دينار(?:اً|ا)?(?: أردني)?|د[.]?أ))""")
    fun sensitive(text:String)=secret.containsMatchIn(text)
    fun parse(raw:String): Pair<SanaKind,Long>? {
        val text=LocalTools.arabicDigitsToLatin(raw).replace('٫','.')
        if(sensitive(text) || text.length>1200 || text.contains(',')) return null
        val c=credit.containsMatchIn(text);val d=debit.containsMatchIn(text)
        if(c==d)return null
        val matches=currency.findAll(text).toList()
        if(matches.size!=1)return null
        val value=SanaMoney.parse(matches[0].groupValues[1].ifBlank { matches[0].groupValues[2] })?:return null
        return (if(c)SanaKind.CREDIT else SanaKind.DEBIT) to value
    }
    private fun hash(text:String)=MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
    fun fingerprint(pkg:String,sender:String,text:String)=hash(pkg+"\n"+sender+"\n"+Words.norm(text))
    // Notification identity and message contents are hashed in memory. The raw values are never saved.
    fun eventFingerprint(pkg:String,key:String,postedAt:Long,bodyHash:String)=hash(pkg+"\n"+key+"\n"+postedAt+"\n"+bodyHash)
}

/** Versioned, bounded, atomic encrypted local collection. */
internal class SanaVault(context:Context) {
    private val file=AtomicFile(File(context.filesDir,"sana_vault_v1.enc"))
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(KEY,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }
    fun read():Result<List<SanaEntry>> = synchronized(LOCK){runCatching{
        if(!file.baseFile.exists()) return@runCatching emptyList()
        val bytes=file.readFully();require(bytes.size in 28..MAX_BYTES)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))}
        decode(cipher.doFinal(bytes.copyOfRange(12,bytes.size)))
    }}
    private fun write(rows:List<SanaEntry>):Boolean=runCatching{
        require(rows.size<=MAX_ROWS && rows.all{it.valid()} && rows.map{it.id}.distinct().size==rows.size)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key())}
        val bytes=cipher.iv+cipher.doFinal(encode(rows));require(bytes.size <= MAX_BYTES)
        val out=file.startWrite()
        try{out.write(bytes);file.finishWrite(out)}catch(t:Throwable){file.failWrite(out);throw t}
    }.isSuccess
    /** Create non-financial rows; editing money can change a note only, not its amount or matching status. */
    fun put(entry:SanaEntry):Boolean=synchronized(LOCK){
        if(!entry.valid())return@synchronized false
        val rows=read().getOrElse{return@synchronized false}
        val existing=rows.firstOrNull{it.id==entry.id}
        if(entry.money() || existing?.money()==true){
            if(existing==null||existing.copy(title=entry.title,text=entry.text)!=entry)return@synchronized false
        }
        write((listOf(entry)+rows.filterNot{it.id==entry.id}).sortedByDescending{it.at})
    }
    /** Financial admission and duplicate detection share one lock with the atomic encrypted write. */
    fun putMoney(entry:SanaEntry):SanaMoneyOutcome=synchronized(LOCK){
        val rows=read().getOrElse{return@synchronized SanaMoneyOutcome.FAILED}
        val result=SanaReconcile.admit(rows,entry)
        val row=result.row ?:return@synchronized result.outcome
        if(write((listOf(row)+rows).sortedByDescending{it.at}))result.outcome else SanaMoneyOutcome.FAILED
    }
    fun resolveMoney(reviewId:String,matchId:String?):Boolean=synchronized(LOCK){
        val rows=read().getOrElse{return@synchronized false}
        val resolved=SanaReconcile.resolve(rows,reviewId,matchId)?:return@synchronized false
        write(resolved.sortedByDescending{it.at})
    }
    fun delete(id:String):Boolean=synchronized(LOCK){
        val rows=read().getOrElse{return@synchronized false}
        if(rows.none{it.id==id})return@synchronized false
        write(rows.filterNot{it.id==id})
    }
    /** Non-destructive backup merge; money entries with existing IDs are kept, not overwritten. */
    fun merge(rows:List<SanaEntry>):Boolean=synchronized(LOCK){
        val current=read().getOrElse{return@synchronized false}
        val merged=current.toMutableList()
        for(row in rows){
            if(merged.any{it.id==row.id})continue
            if(!row.valid())return@synchronized false
            if(!row.money())merged.add(row)
            else {
                val admitted=SanaReconcile.admit(merged,row,matchPool=current)
                if(admitted.outcome==SanaMoneyOutcome.FAILED)return@synchronized false
                admitted.row?.let{merged.add(it)}
            }
        }
        write(merged.sortedByDescending{it.at})
    }
    companion object {
        private val LOCK=Any()
        private const val KEY="sana.vault.aes.v1"
        private const val MAX_ROWS=2000
        const val MAX_BYTES=12*1024*1024
        fun encode(rows:List<SanaEntry>)=JSONArray().apply{rows.forEach{put(it.json())}}.toString().toByteArray(Charsets.UTF_8)
        fun decode(bytes:ByteArray):List<SanaEntry>{
            require(bytes.size<=MAX_BYTES)
            val array=JSONArray(bytes.toString(Charsets.UTF_8));require(array.length()<=MAX_ROWS)
            return (0 until array.length()).map{SanaEntry.from(array.getJSONObject(it))}.also{require(it.map{row->row.id}.distinct().size==it.size)}
        }
    }
}

/** Password-encrypted portable backups; never export Keystore key, provider keys, or raw bank notifications. */
internal object SanaBackup {
    private val magic="SANA-VAULT-1".toByteArray()
    private fun key(pass:CharArray,salt:ByteArray):SecretKeySpec {
        require(pass.size>=12)
        val spec=PBEKeySpec(pass,salt,310_000,256)
        return try{SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,"AES")}finally{spec.clearPassword()}
    }
    fun encrypt(rows:List<SanaEntry>,pass:CharArray):ByteArray {
        val salt=ByteArray(16).also{SecureRandom().nextBytes(it)}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key(pass,salt));updateAAD(magic)}
        return magic+salt+cipher.iv+cipher.doFinal(SanaVault.encode(rows))
    }
    fun decrypt(bytes:ByteArray,pass:CharArray):List<SanaEntry>{
        val h=magic.size;require(bytes.size in h+44..SanaVault.MAX_BYTES && bytes.copyOfRange(0,h).contentEquals(magic))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.DECRYPT_MODE,key(pass,bytes.copyOfRange(h,h+16)),GCMParameterSpec(128,bytes.copyOfRange(h+16,h+28)));updateAAD(magic)}
        return SanaVault.decode(cipher.doFinal(bytes.copyOfRange(h+28,bytes.size)))
    }
}
