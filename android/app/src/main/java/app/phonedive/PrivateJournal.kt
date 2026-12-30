package app.phonedive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Owner-entered notes only; no inferred notes, screenshots, chat history, or audio. */
internal data class JournalNote(val at: Long, val text: String)

internal sealed interface JournalRequest {
    data class Save(val text: String): JournalRequest
    data class Read(val today: Boolean): JournalRequest
    companion object {
        fun parse(input: String): JournalRequest? {
            val q = input.trim().replaceFirst(Regex("^يا م[َُِ]?لك[،,:]?\\s+"), "")
            val normalized = Words.norm(q)
            if (normalized in setOf("شو سجلنا", "شو حفظنا", "شو سجلت اليوم", "شو حفظت اليوم", "شو سجلنا اليوم", "شو حفظنا اليوم", "شو ملاحظاتي", "اعرض ملاحظاتي", "افتح مذكراتي", "what did we save", "show my notes", "show today s notes"))
                return Read(normalized.contains("اليوم") || normalized.contains("today"))
            val pattern = Regex("^(?:[اإأ]حفظ(?: لي)?|[اإأ]حفظ ملاحظة|سجل(?: لي)? ملاحظة|اكتب(?: لي)? في ملاحظاتي|save(?: a)? note|remember this)\\s*[:：،]?\\s+(.+)$", RegexOption.IGNORE_CASE)
            val match = pattern.matchEntire(q.replaceFirst(Regex("^يا م[َُِ]?لك[،,:]?\\s+"), "")) ?: return null
            val body = match.groupValues[1].trim().removePrefix("ملاحظة ").removePrefix("لي ").trim()
            return body.takeIf { it.isNotBlank() && it.length <= 2000 }?.let(::Save)
        }
    }
}

/** AES-GCM key in Android Keystore; ciphertext is in private app storage. No cloud sync. */
internal class PrivateJournal(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "malak_private_journal.enc"))
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val old = ks.getKey(KEY, null) as? SecretKey
        if (old != null) return old
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return kg.generateKey()
    }

    fun read(): Result<List<JournalNote>> = synchronized(LOCK) {
        runCatching {
            if (!file.baseFile.exists()) return@runCatching emptyList()
            val encrypted = file.readFully()
            require(encrypted.size >= 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encrypted.copyOfRange(0,12)))
            val arr = JSONArray(cipher.doFinal(encrypted.copyOfRange(12, encrypted.size)).toString(Charsets.UTF_8))
            (0 until arr.length()).map { val item = arr.getJSONObject(it); JournalNote(item.getLong("at"), item.getString("text")) }
        }
    }

    fun add(text: String): Boolean = synchronized(LOCK) {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 2000) return@synchronized false
        val list = read().getOrElse { return@synchronized false }
        if (list.size >= 1000) return@synchronized false
        write(listOf(JournalNote(System.currentTimeMillis(), clean)) + list)
    }

    fun remove(note: JournalNote): Boolean = synchronized(LOCK) {
        val list = read().getOrElse { return@synchronized false }
        val index = list.indexOf(note)
        if (index < 0) return@synchronized false
        write(list.toMutableList().apply { removeAt(index) })
    }

    private fun write(notes: List<JournalNote>): Boolean = runCatching {
        val arr = JSONArray().apply { notes.forEach { put(JSONObject().put("at", it.at).put("text", it.text)) } }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(arr.toString().toByteArray(Charsets.UTF_8))
        val out = file.startWrite()
        try { out.write(bytes); file.finishWrite(out) } catch(t: Throwable) { file.failWrite(out); throw t }
    }.isSuccess

    companion object {
        private val LOCK = Any()
        private const val KEY = "malak.private.journal.v1"
        fun format(note: JournalNote): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(note.at)) + "\n" + note.text
        fun isToday(note: JournalNote): Boolean {
            val f = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
            return f.format(Date(note.at)) == f.format(Date())
        }
    }
}

/** The model can call a zero-argument tool, but only the independent user transcript authorizes it.
 * Note contents on reads are shown locally rather than returned to the cloud model. */
internal object JournalActions {
    fun execute(svc: AgentService, request: String): String? {
        if (!svc.isDeviceInteractiveAndUnlocked()) return null
        val parsed = JournalRequest.parse(request) ?: return null
        val localized = Strings.of(svc, Words.hasArabic(request))
        val journal = PrivateJournal(svc)
        val result = when (parsed) {
            is JournalRequest.Save -> if (journal.add(parsed.text)) localized.getString(R.string.journal_saved)
                else localized.getString(R.string.journal_error)
            is JournalRequest.Read -> {
                // Stop the provider before showing private notes; the contents never go in tool results.
                svc.agent.stopLive()
                val notes = journal.read().getOrElse {
                    svc.overlay.showAnswer(localized.getString(R.string.journal_error), null, onFollowUp = {})
                    return localized.getString(R.string.journal_error)
                }.filter { !parsed.today || PrivateJournal.isToday(it) }
                val body = notes.take(20).joinToString("\n\n", transform = PrivateJournal::format)
                    .ifBlank { localized.getString(R.string.journal_empty) }
                svc.overlay.showAnswer(body, null, onFollowUp = {})
                svc.armWakeIfEnabled()
                return localized.getString(R.string.journal_local_result, notes.size)
            }
        }
        svc.overlay.showAnswer(result, null, onFollowUp = {})
        return result
    }
}
