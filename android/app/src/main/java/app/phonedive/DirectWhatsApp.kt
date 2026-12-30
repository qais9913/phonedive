package app.phonedive

import java.text.Normalizer

internal data class DirectTextIntent(val recipient: String, val message: String, val replyTo: String? = null)

internal object DirectWhatsApp {
    private val packages = setOf("com.whatsapp", "com.whatsapp.w4b")
    private fun clean(s: String) = Normalizer.normalize(s.trim(), Normalizer.Form.NFC)
    private val pattern = Regex("^(?:يا (?:ملك|سنا)[،,:]?\\s+)?(?:ابعث|ابعت|ارسل|أرسل|send)(?:لي)?\\s*(?:لي\\s+)?(?:رسالة\\s+|message\\s+)?(?:الى|إلى|لـ?|to\\s+)\\s*(.+?)\\s*(?:[:：]|(?:اكتب (?:له|لها)|قول (?:له|لها)|احكيله|احكيلها|نص الرسالة|message:)\\s+)\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val replyPattern = Regex("^(?:يا (?:ملك|سنا)[،,:]?\\s+)?رد\\s+على\\s+(.+?)\\s+في\\s+(?:جروب|مجموعة|قروب)\\s+(.+?)\\s*(?:[:：]|اكتب(?:\\s+له)?\\s+)\\s*(.+)$")
    fun parse(request: String): DirectTextIntent? {
        val q = request.trim()
        replyPattern.matchEntire(q)?.let { m ->
            val sender = m.groupValues[1].trim()
            if (Words.norm(sender) in setOf("اخر رساله", "اخر مسج", "الرساله الاخيره")) return null // exact quoted sender not established
            return validated(m.groupValues[2], m.groupValues[3], sender)
        }
        val m = pattern.matchEntire(q) ?: return null
        return validated(m.groupValues[1], m.groupValues[2], null)
    }
    private fun validated(target: String, body: String, reply: String?): DirectTextIntent? {
        val name = target.trim().removePrefix("جروب ").removePrefix("مجموعة ").removePrefix("قروب ").removePrefix("واتساب ").trim()
        val msg = body.trim().trim('"', '«', '»', '“', '”').trim()
        if (name.isBlank() || name.length > 80 || msg.isBlank() || msg.length > 500 ||
            name.contains(Regex("[،,;؛\\n]")) || Words.norm(name) in setOf("الكل","لكل","كل","الجميع","لجميع","جميع","كل الناس","جميع الناس","كل الاعضاء","جميع الاعضاء","everyone","all","all contacts","everybody","المجموعة","لمجموعه","له","لها") ||
            msg.contains(Regex("\\b(otp|password|passcode|pin)\\b|كلمة السر|رمز التحقق", RegexOption.IGNORE_CASE))) return null
        return DirectTextIntent(name,msg,reply)
    }
    internal fun matches(intent: DirectTextIntent, pkg: String, headers: List<String>, drafts: List<String>,
                          quotedSenders: List<String>, sensitive: Boolean, exactSendControl: Boolean): Boolean =
        pkg in packages && !sensitive && exactSendControl &&
            headers.distinct().singleOrNull()?.let { Words.norm(it) == Words.norm(intent.recipient) } == true &&
            drafts.singleOrNull()?.let { clean(it) == clean(intent.message) } == true &&
            if (intent.replyTo == null) quotedSenders.isEmpty()
            else quotedSenders.distinct().singleOrNull()?.let { Words.norm(it) == Words.norm(intent.replyTo) } == true

    private fun viewTag(el: Element) = el.viewId.substringAfterLast('/').lowercase()
    fun isSendControl(el: Element?): Boolean {
        if (el == null || "disabled" in el.flags || el.editable) return false
        return viewTag(el) == "send" || Words.norm(el.label) in setOf("send","ارسال","ارسل")
    }
    fun canSend(request: String, obs: Observation, cmd: Cmd? = null): Boolean {
        val intent = parse(request) ?: return false
        val headers = obs.elements.filter { viewTag(it) in setOf("conversation_contact_name", "conversation_title", "toolbar_title", "contact_name") &&
            it.bounds.top < obs.height / 4 && it.label.isNotBlank() }.map { it.label }
        val drafts = obs.elements.filter { it.editable && !it.password && viewTag(it) in setOf("entry","message_edit_text","compose_text") }
            .map { it.value.ifBlank { it.label } }
        val quoted = obs.elements.filter { viewTag(it) in setOf("quoted_message_sender","quoted_message_author","quoted_sender") }
            .map { it.label.ifBlank { it.value } }.filter { it.isNotBlank() }
        // If an unknown quote preview appears, refuse direct send rather than accidentally reply.
        val hasQuote = obs.elements.any { viewTag(it).startsWith("quoted_message") || viewTag(it) == "quoted_sender" }
        if (intent.replyTo == null && hasQuote) return false
        val target = if (cmd == null) obs.elements.filter(::isSendControl).singleOrNull()
            else if (cmd.verb == "tap" && cmd.nums.isEmpty()) cmd.ref?.let(obs::element) ?: obs.findByLabel(cmd.text.orEmpty())
            else null
        return matches(intent,obs.pkg,headers,drafts,quoted,obs.sensitiveSystemDialog,isSendControl(target))
    }
    fun isWhatsApp(pkg: String) = pkg in packages
}

/** One direct send per actual user request revision. A model's text is never authorization. */
internal class DirectSendGate {
    private var consumed = Long.MIN_VALUE
    @Synchronized fun allow(request: String, revision: Long, obs: Observation, cmd: Cmd): Boolean {
        if (consumed == revision || !DirectWhatsApp.canSend(request,obs,cmd)) return false
        consumed = revision
        return true
    }
    @Synchronized fun canSkipPrompt(request: String, revision: Long, obs: Observation, question: String): Boolean =
        consumed != revision && Words.norm(question) in setOf("send message","send the message","send whatsapp message","ارسال الرساله","ارسال رساله","ارسال") &&
            DirectWhatsApp.canSend(request, obs)
}
