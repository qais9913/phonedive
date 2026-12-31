package app.phonedive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** Owner selects an exact app and notification title/sender. Inbound content is never interpreted as a command. */
internal object SanaBankImport {
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("sana_bank_optin",Context.MODE_PRIVATE)
    fun source(ctx:Context)=prefs(ctx).getString("pkg","").orEmpty()
    fun sender(ctx:Context)=prefs(ctx).getString("sender","").orEmpty()
    fun enabled(ctx:Context)=prefs(ctx).getBoolean("enabled",false)
    fun configure(ctx:Context,pkg:String,title:String){
        require(pkg.isNotBlank()&&title.isNotBlank()&&title.length<=80)
        prefs(ctx).edit().putString("pkg",pkg).putString("sender",title.trim()).putLong("enabledAt",System.currentTimeMillis()).putBoolean("enabled",true).apply()
    }
    fun disable(ctx:Context){prefs(ctx).edit().putBoolean("enabled",false).apply()}
    fun handle(ctx:Context,pkg:String,title:String,body:String,postedAt:Long,notificationKey:String):Boolean{
        if(!enabled(ctx)||source(ctx)!=pkg||!sender(ctx).equals(title.trim(),ignoreCase=true))return false
        if(postedAt<prefs(ctx).getLong("enabledAt",Long.MAX_VALUE))return true
        val parsed=SanaBankParser.parse(body)?:return true // bank channel is private even when no transaction matches
        val source=SanaBankParser.fingerprint(pkg,title,body)
        val event=SanaBankParser.eventFingerprint(pkg,notificationKey,postedAt,source)
        val row=SanaEntry(kind=parsed.first,title=if(parsed.first==SanaKind.CREDIT)"إيداع من إشعار" else "خصم من إشعار",
            at=postedAt.coerceAtLeast(1),fils=parsed.second,source=source,eventIds=listOf(event))
        val outcome=SanaVault(ctx).putMoney(row)
        if(outcome==SanaMoneyOutcome.RECORDED||outcome==SanaMoneyOutcome.REVIEW){
            val nm=ctx.getSystemService(NotificationManager::class.java)
            val channel="sana.wallet.import"
            nm?.createNotificationChannel(NotificationChannel(channel,"Sana wallet",NotificationManager.IMPORTANCE_DEFAULT))
            val pi=PendingIntent.getActivity(ctx,250,Intent(ctx,SanaHubActivity::class.java).putExtra("page","wallet").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            runCatching{nm?.notify(250,Notification.Builder(ctx,channel).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("سَنا • المحفظة الخاصة").setContentText(if(outcome==SanaMoneyOutcome.REVIEW)
                    "عملية تحتاج مطابقة. لم تُحتسب مرتين." else "تم تسجيل عملية. يمكنك إضافة ملاحظة أو تصحيحها.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(pi).build())}
        }
        return true
    }
}
internal object SanaHistory {
    fun enabled(ctx:Context)=ctx.getSharedPreferences("sana_history",Context.MODE_PRIVATE).getBoolean("enabled",false)
    fun set(ctx:Context,on:Boolean){ctx.getSharedPreferences("sana_history",Context.MODE_PRIVATE).edit().putBoolean("enabled",on).apply()}
    private val privateTerms=Regex("""(?i)\b(bank|banking|wallet|payment|pin|password|otp|passcode|token)\b|بنك|مصرف|محفظ|رمز|كلمة السر|الرقم السري|رقم البطاقة""")
    fun record(ctx:Context,turn:ConversationTurn){
        if(!enabled(ctx))return
        val combined=turn.userText+" "+turn.agentMessage.orEmpty()+" "+turn.summary+" "+turn.app
        if(privateTerms.containsMatchIn(combined)||SanaBankParser.sensitive(combined)||Regex("(?<![0-9])[0-9]{6,}(?![0-9])").containsMatchIn(combined))return
        // Save only user/assistant text & outcome; no screenshots/audio/UI dumps.
        val text=listOf(turn.agentMessage.orEmpty(),turn.summary.take(500)).filter{it.isNotBlank()}.joinToString("\n")
        if(turn.userText.isBlank())return
        SanaVault(ctx).put(SanaEntry(id="turn-"+turn.atMs,kind=SanaKind.HISTORY,title=turn.userText.take(200),text=text.take(3000),at=turn.atMs))
    }
}
