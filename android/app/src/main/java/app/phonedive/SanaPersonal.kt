package app.phonedive

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal sealed interface SanaRequest {
    data class Money(val kind:SanaKind,val fils:Long,val note:String):SanaRequest
    data class Save(val kind:SanaKind,val title:String,val text:String):SanaRequest
    data class Agenda(val at:Long,val title:String):SanaRequest
    data class Screen(val page:String,val query:String=""):SanaRequest
    data class Routine(val name:String):SanaRequest
    data object MicOff:SanaRequest
    companion object {
        private val prefix=Regex("""^(?:يا\s+س[َ]?نا|هاي\s+سنا|hey\s+sana)[،,:]?\s+""",RegexOption.IGNORE_CASE)
        private val money=Regex("""^(?:تم\s+)?(نزل(?:\s+لي)?\s+راتب|استلمت(?:\s+راتب)?|دخل|اضف دخل|أضف دخل|credit|income|سددت|سداد|دفعت|اشتريت|اخصم|خصم|debit|expense)(?:\s+مبلغ)?\s+([\d٠-٩۰-۹.٫]+)(?:\s*(?:دينار(?:ا|اً)?|JOD))?(?:\s*[:،]\s*(.{1,150}))?$""",RegexOption.IGNORE_CASE)
        private val agenda=Regex("""^(?:ذكرني|ذكّرني|اضف موعد|أضف موعد|remind me|add event)\s+(\d{4}-\d{2}-\d{2})\s+(\d{2}:\d{2})\s*[:،]\s*(.{1,180})$""",RegexOption.IGNORE_CASE)
        private val shortcut=Regex("""^(?:احفظ اختصار|سجل اختصار|save routine)\s+(.{1,60}?)\s*[:،]\s*(.{1,400})$""",RegexOption.IGNORE_CASE)
        private val run=Regex("""^(?:شغل اختصار|نفذ اختصار|نفّذ اختصار|run routine)\s+(.{1,60})$""",RegexOption.IGNORE_CASE)
        private val note=Regex("""^(?:احفظ ملاحظة|احفظ رابط|save note|save link)\s*[:،]?\s+(.{1,2000})$""",RegexOption.IGNORE_CASE)
        fun parse(raw:String):SanaRequest?{
            val q=raw.trim().replaceFirst(prefix,"")
            val norm=Words.norm(q)
            val page=when(norm){
                "افتح المحفظه","محفظتي","شو رصيدي بالمحفظه","show wallet","open wallet","wallet balance"->"wallet"
                "افتح الذاكره","اعرض الذاكره","افتح ملاحظاتي","show memory","open memory"->"memory"
                "افتح سجل المحادثات","المحادثات","show history","open history"->"history"
                "جدول الامتحانات","اعرض المواعيد","show agenda"->"agenda"
                "افتح الاختصارات","show routines","open routines"->"routines"
                "افتح صلاحيات سنا","open sana permissions"->"permissions"
                "وضع الجامعه","university mode"->"university"
                "وضع الدوام","work mode"->"work"
                "افتح الملفات","open documents"->"documents"
                else->null
            }
            if(page!=null)return Screen(page)
            if(norm in setOf("جدول اليوم","ملخص اليوم","today s agenda","today summary"))return Screen("agenda","today")
            if(norm in setOf("شو عندي بكره","شو عندي بكرا","tomorrow s agenda"))return Screen("agenda","tomorrow")
            if(norm in setOf("وقف المايك والكاميرا","اطفي المايك والكاميرا","وقف مشاركه الشاشه والمايك","stop mic and camera","stop microphone and screen sharing"))return MicOff
            if(norm.startsWith("ابحث في الذاكره ")||norm.startsWith("search memory ")){
                val query=q.split(Regex("\\s+"),limit=if(norm.startsWith("search "))3 else 4).last()
                return Screen("memory",query.take(200))
            }
            money.matchEntire(q)?.let{
                val amount=SanaMoney.parse(it.groupValues[2])?:return null
                val verb=Words.norm(it.groupValues[1])
                val credit=verb.startsWith("نزل")||verb.startsWith("استلمت")||verb in setOf("دخل","اضف دخل","credit","income")
                val memo=it.groupValues[3].ifBlank{if(credit)"دخل" else "مصروف"}
                if(SanaBankParser.sensitive(memo))return null
                return Money(if(credit)SanaKind.CREDIT else SanaKind.DEBIT,amount,memo)
            }
            agenda.matchEntire(LocalTools.arabicDigitsToLatin(q))?.let {
                val at=runCatching{LocalDateTime.parse(it.groupValues[1]+" "+it.groupValues[2],DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()}.getOrNull()?:return null
                return Agenda(at,it.groupValues[3].trim())
            }
            shortcut.matchEntire(q)?.let{
                if(SanaRoutine.safeApps(it.groupValues[2])==null)return null
                return Save(SanaKind.ROUTINE,it.groupValues[1].trim(),it.groupValues[2].trim())
            }
            run.matchEntire(q)?.let{return Routine(it.groupValues[1].trim())}
            note.matchEntire(q)?.let{
                val content=it.groupValues[1].trim()
                if(SanaBankParser.sensitive(content))return null
                val link=content.startsWith("https://")||content.startsWith("http://")
                return Save(if(link)SanaKind.LINK else SanaKind.NOTE,content.take(80),content)
            }
            return null
        }
    }
}
internal object SanaRoutine {
    /** Imported shortcuts never become arbitrary command strings, messages, payments or hidden actions. */
    fun safeApps(body:String):List<String>?{
        val rows=body.split(';','؛').map{it.trim()}
        if(rows.size !in 1..5)return null
        val rx=Regex("""^(?:open|افتح|شغل)\s+([\p{L}\p{N} ._+-]{1,60})$""",RegexOption.IGNORE_CASE)
        return rows.map{rx.matchEntire(it)?.groupValues?.get(1)?.trim()?:return null}.takeIf{it.all{app->app.isNotBlank()}}
    }
}

internal object SanaPersonal {
    private fun result(ar:Boolean,arabic:String,en:String)=if(ar)arabic else en
    fun execute(svc:AgentService,raw:String):String?{
        val request=SanaRequest.parse(raw)?:return null
        val ar=Words.hasArabic(raw)
        if(!svc.isDeviceInteractiveAndUnlocked())return result(ar,"افتح قفل الهاتف أولاً","Unlock the phone first.")
        val vault=SanaVault(svc)
        return when(request){
            is SanaRequest.Money->{
                when(vault.putMoney(SanaEntry(kind=request.kind,title=request.note,fils=request.fils))){
                    SanaMoneyOutcome.RECORDED->result(ar,"سجلت العملية بالمحفظة: ","Recorded in wallet: ")+SanaMoney.display(request.fils)
                    SanaMoneyOutcome.REVIEW->result(ar,"في قيد مشابه. حفظتها للمطابقة بالمحفظة وما حسبتها مرة ثانية.","Similar entry found. Saved for wallet review, not counted twice.")
                    SanaMoneyOutcome.DUPLICATE->result(ar,"العملية مسجلة من قبل.","Already recorded.")
                    SanaMoneyOutcome.FAILED->result(ar,"تعذر الحفظ.","Could not save.")
                }
            }
            is SanaRequest.Save->if(vault.put(SanaEntry(kind=request.kind,title=request.title,text=request.text)))
                result(ar,"تم الحفظ محليًا.","Saved locally.") else result(ar,"تعذر الحفظ.","Could not save.")
            is SanaRequest.Agenda->{
                if(request.at<=System.currentTimeMillis()) return result(ar,"حدد موعدًا مستقبليًا.","Choose a future time.")
                val entry=SanaEntry(kind=SanaKind.AGENDA,title=request.title,at=request.at)
                if(!vault.put(entry))return result(ar,"تعذر الحفظ.","Could not save.")
                val armed=SanaReminder.schedule(svc,entry)
                if(armed)result(ar,"تم حفظ الموعد والتذكير. قد يتأخر التنبيه قليلًا.","Event saved; reminder may be delayed by Android.")
                else result(ar,"تم حفظ الموعد. التنبيه غير متاح، راجع صلاحية الإشعارات.","Event saved. Reminder unavailable; check notifications permission.")
            }
            is SanaRequest.Screen->{
                // Never show private entries while cloud streaming or screen capture is active.
                svc.endSession("private Sana workspace")
                runCatching{svc.startActivity(Intent(svc,SanaHubActivity::class.java).putExtra("page",request.page)
                    .putExtra("query",request.query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{SanaHubActivity.visible=false}
                result(ar,"فتحت المساحة الخاصة.","Opened the private workspace.")
            }
            is SanaRequest.Routine->{
                val entry=vault.read().getOrElse{return result(ar,"تعذر القراءة.","Could not read routines.")}
                    .filter{it.kind==SanaKind.ROUTINE&&Words.norm(it.title)==Words.norm(request.name)}.singleOrNull()
                    ?:return result(ar,"الاختصار غير موجود أو الاسم مكرر.","No unique shortcut has that name.")
                val apps=SanaRoutine.safeApps(entry.text)?:return result(ar,"هذا الاختصار غير مدعوم.","Unsupported shortcut.")
                val components=apps.map{svc.apps.find(it)?:return result(ar,"ما لقيت التطبيق: ","App not found: ")+it}
                if(components.any{FocusBlock(svc).isBlocked(it.packageName)})return result(ar,"أحد التطبيقات محظور.","A shortcut app is blocked.")
                svc.agent.stopLive()
                svc.agent.runSanaRoutine(apps)
                result(ar,"بدأت الاختصار.","Shortcut started.")
            }
            SanaRequest.MicOff->{
                svc.endSession("owner stopped mic and camera")
                result(ar,"تم إيقاف المايك ومشاركة الشاشة.","Microphone and screen sharing stopped.")
            }
        }
    }
}

/** Approximate scheduled local reminders; Android controls exact delivery. No auto actions. */
internal object SanaReminder {
    private const val channel="sana.private.reminders"
    private fun pending(ctx:Context,id:String,flags:Int)=PendingIntent.getBroadcast(ctx,id.hashCode(),
        Intent(ctx,SanaReminderReceiver::class.java).setData(android.net.Uri.parse("sana://reminder/$id")).putExtra("id",id),flags or PendingIntent.FLAG_IMMUTABLE)
    fun schedule(ctx:Context,row:SanaEntry):Boolean=runCatching{
        require(row.kind==SanaKind.AGENDA && row.at>System.currentTimeMillis())
        if(Build.VERSION.SDK_INT>=33&&ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return false
        val am=ctx.getSystemService(AlarmManager::class.java)?:return false
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,row.at,pending(ctx,row.id,PendingIntent.FLAG_UPDATE_CURRENT))
        true
    }.getOrDefault(false)
    fun cancel(ctx:Context,id:String){runCatching{ctx.getSystemService(AlarmManager::class.java)?.cancel(pending(ctx,id,PendingIntent.FLAG_UPDATE_CURRENT))}}
    fun post(ctx:Context,id:String){
        val row=SanaVault(ctx).read().getOrNull()?.firstOrNull{it.id==id&&it.kind==SanaKind.AGENDA}?:return
        // Hide content in lock screen preview; the user opens the private agenda.
        val nm=ctx.getSystemService(NotificationManager::class.java)?:return
        nm.createNotificationChannel(NotificationChannel(channel,"Sana reminders",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(ctx,id.hashCode(),Intent(ctx,SanaHubActivity::class.java).putExtra("page","agenda").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        runCatching{nm.notify(id.hashCode(),Notification.Builder(ctx,channel).setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("سَنا • تذكير").setContentText("عندك موعد مسجل. افتح جدولك الخاص.")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())}
    }
}
class SanaReminderReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action==Intent.ACTION_BOOT_COMPLETED){
            SanaVault(context).read().getOrNull()?.filter{it.kind==SanaKind.AGENDA&&it.at>System.currentTimeMillis()}?.forEach{SanaReminder.schedule(context,it)}
        }else intent.getStringExtra("id")?.let{SanaReminder.post(context,it)}
    }
}
