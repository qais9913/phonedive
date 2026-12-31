package app.phonedive

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Owner-only, secure local workspace. No provider access while private content is displayed. */
class SanaHubActivity:Activity(){
    private lateinit var root:LinearLayout
    private lateinit var vault:SanaVault
    private var page="home"
    private var query=""
    private var backupPass:CharArray?=null
    private var backupExport=false
    private val prefs by lazy{getSharedPreferences("sana_hub",MODE_PRIVATE)}
    private val ar get()=Prefs(this).appLanguage=="ar"
    private fun t(a:String,e:String)=if(ar)a else e
    private val light get()=prefs.getString("theme","black")=="white"
    private val bg get()=if(light)0xFFF6F5F1.toInt() else 0xFF0D0E10.toInt()
    private val panel get()=if(light)Color.WHITE else 0xFF1D1F22.toInt()
    private val ink get()=if(light)0xFF121316.toInt() else Color.WHITE
    private val sub get()=if(light)0xFF48494F.toInt() else 0xFFB8BCC4.toInt()
    private val accent get()=if(prefs.getString("theme","black")=="gold")0xFFFFD340.toInt() else if(light)0xFF303136.toInt() else 0xFFECEEF3.toInt()
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun shape(color:Int,r:Int=18)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        visible=true
        AgentService.instance?.endSession("private Sana hub")
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        vault=SanaVault(this)
        page=(state?.getString("page")?:intent.getStringExtra("page")).orEmpty().ifBlank{"home"}
        query=intent.getStringExtra("query").orEmpty()
        render()
    }
    override fun onSaveInstanceState(outState:Bundle){outState.putString("page",page);super.onSaveInstanceState(outState)}
    private fun text(value:String,size:Float=15f,color:Int=ink,bold:Boolean=false)=TextView(this).apply{
        text=value;textSize=size;setTextColor(color);if(bold)setTypeface(typeface,Typeface.BOLD)
        setPadding(0,dp(5),0,dp(5));gravity=Gravity.START
    }
    private fun block(value:String){root.addView(text(value,14f,sub),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})}
    private fun button(title:String,action:()->Unit){
        root.addView(TextView(this).apply{
            text=title;setTextColor(ink);textSize=16f;setPadding(dp(16),dp(14),dp(16),dp(14));background=shape(panel)
            minHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;isClickable=true;isFocusable=true;setOnClickListener{action()}
        },LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    }
    private fun move(dest:String){page=dest;query="";render()}
    private fun heading(label:String){root.addView(text(label,21f,ink,true))}
    private fun message(value:String)=Toast.makeText(this,value,Toast.LENGTH_SHORT).show()
    private fun rows():List<SanaEntry>?=vault.read().getOrElse{message(t("تعذر قراءة البيانات المشفرة","Cannot read encrypted data."));null}
    private fun render(){
        val scroll=ScrollView(this).apply{setBackgroundColor(bg);isFillViewport=true;clipToPadding=false}
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(50),dp(20),dp(36));layoutDirection=if(ar)View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR}
        scroll.addView(root)
        setContentView(scroll)
        window.statusBarColor=bg;window.navigationBarColor=bg
        root.addView(text("سَنا  •  SANA",15f,accent,true))
        if(page!="home")button(t("الرئيسية الخاصة","Private home")){move("home")}
        when(page){
            "wallet"->wallet()
            "memory"->memory()
            "history"->history()
            "agenda","university","work"->agenda()
            "routines"->routines()
            "permissions"->permissions()
            "documents"->documents()
            else->home()
        }
    }
    private fun home(){
        root.addView(SanaFaceView(this,prefs.getString("theme","black")=="gold",Prefs(this).sanaPersona=="teacher",true),LinearLayout.LayoutParams(-1,dp(150)))
        heading(t("مساحتك الخاصة","Your private workspace"))
        block(t("البيانات محفوظة مشفرة محليًا. الأوامر الصوتية قد تستخدم مزود التعرف على الكلام؛ اكتب البيانات الخاصة يدويًا.","Entries are encrypted on-device. Voice recognition may use the selected provider; type sensitive data locally."))
        button(t("المحفظة • دخل ومصاريف","Wallet • income and expenses")){move("wallet")}
        button(t("الذاكرة والروابط","Memory and links")){move("memory")}
        button(t("سجل المحادثات","Conversation history")){move("history")}
        button(t("جدولك وتذكيراتك","Agenda and reminders")){move("agenda")}
        button(t("الاختصارات والروتين","Shortcuts and routines")){move("routines")}
        button(t("قراءة الملفات","Read documents")){move("documents")}
        button(t("الصلاحيات والتشخيص","Permissions and diagnostics")){move("permissions")}
        button(t("الصوت والشخصية","Voice and persona")){voiceSettings()}
        button(t("المظهر • أسود / أبيض / ذهبي","Appearance • Black / White / Gold")){
            val names=arrayOf(t("أسود","Black"),t("أبيض","White"),t("ذهبي","Gold"))
            AlertDialog.Builder(this).setTitle(t("الثيم","Theme")).setItems(names){_,i->prefs.edit().putString("theme",listOf("black","white","gold")[i]).apply();render()}.show()
        }
        button(t("تصدير نسخة احتياطية مشفرة","Export encrypted backup")){askBackup(true)}
        button(t("استيراد نسخة احتياطية مشفرة","Import encrypted backup")){askBackup(false)}
        button(t("العودة للمساعد","Return to assistant")){finish()}
    }
    private fun entry(row:SanaEntry,detail:String){
        val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=shape(panel);setPadding(dp(14),dp(8),dp(14),dp(8))}
        card.addView(text(row.title,16f,ink,true))
        card.addView(text(detail,14f,sub))
        val options=text(t("خيارات","Options"),13f,accent,true).apply{isClickable=true;setOnClickListener{
            val isMoney=row.kind in setOf(SanaKind.CREDIT,SanaKind.DEBIT)
            val opts=if(isMoney)arrayOf(t("إضافة ملاحظة","Add note"),t("حذف القيد","Delete entry"))else arrayOf(t("حذف","Delete"))
            AlertDialog.Builder(this@SanaHubActivity).setItems(opts){_,i->
                if(isMoney&&i==0) { val edit=EditText(this@SanaHubActivity).apply{setText(row.title);hint=t("ملاحظة","Note")}
                    AlertDialog.Builder(this@SanaHubActivity).setTitle(t("ملاحظة القيد","Transaction note")).setView(edit)
                        .setPositiveButton(t("حفظ","Save")){_,_->if(vault.put(row.copy(title=edit.text.toString().trim().take(200).ifBlank{row.title})))render()else message(t("تعذر الحفظ","Save failed"))}.setNegativeButton(android.R.string.cancel,null).show()
                }else AlertDialog.Builder(this@SanaHubActivity).setMessage(t("حذف هذا السجل؟","Delete this entry?"))
                    .setPositiveButton(t("حذف","Delete")){_,_->if(vault.delete(row.id)){if(row.kind==SanaKind.AGENDA)SanaReminder.cancel(this@SanaHubActivity,row.id);render()}}.setNegativeButton(android.R.string.cancel,null).show()
            }.show()
        }}
        card.addView(options)
        root.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
    }
    private fun date(ms:Long)=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm",Locale.US).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    private fun wallet(){
        heading(t("المحفظة الخاصة","Private wallet"))
        val all=rows()?:return
        val entries=all.filter{it.kind==SanaKind.CREDIT||it.kind==SanaKind.DEBIT}
        root.addView(text(SanaMoney.display(SanaMoney.balance(entries)),32f,accent,true))
        block(t("هذا رصيد السجل المؤكد فقط، وليس رصيد البنك الحقيقي. العمليات المشتبه بتطابقها تبقى للمراجعة دون احتسابها مرتين.","Confirmed ledger balance, not live bank balance. Possible matches remain pending until reviewed."))
        button(t("إضافة دخل","Add income")){moneyDialog(SanaKind.CREDIT)}
        button(t("إضافة مصروف","Add expense")){moneyDialog(SanaKind.DEBIT)}
        block(t("بالصوت: نزل لي راتب 300، أو سددت 12.50 : فاتورة. سجّل المبلغ بالدينار الأردني.","Voice: income 300 or expense 12.50 : bill. Amounts in JOD."))
        button(if(SanaBankImport.enabled(this))t("استيراد بنكي مفعل • تعديل المصدر","Bank import enabled • change source") else t("ربط إشعار بنكي محدد","Select transaction notification source")){bankSource()}
        if(SanaBankImport.enabled(this))button(t("وقف الاستيراد التلقائي","Disable auto-import")){SanaBankImport.disable(this);render()}
        val pending=entries.filter{it.review}
        if(pending.isNotEmpty()){
            heading(t("عمليات للمطابقة","Transactions to review")+" ("+pending.size+")")
            pending.forEach{row->
                entry(row,t("لم تُحتسب بعد","Not counted yet")+"  •  "+walletDetail(row))
                button(t("مراجعة ومطابقة العملية","Review transaction")){reviewMoney(row.id)}
            }
            heading(t("العمليات المؤكدة","Confirmed transactions"))
        }
        entries.filterNot{it.review}.take(100).forEach{entry(it,walletDetail(it))}
    }
    private fun walletDetail(row:SanaEntry)=(if(row.kind==SanaKind.CREDIT)"+ " else "− ")+
        SanaMoney.display(row.fils)+"  •  "+date(row.at)+if(row.text.isBlank())"" else "\n"+row.text
    private fun reviewMoney(id:String){
        val all=rows()?:return
        val pending=all.singleOrNull{it.id==id&&it.review&&it.money()}?:return
        val matches=SanaReconcile.candidates(all,pending)
        val choices=(matches.map{t("مطابقة مع: ","Match with: ")+it.title+" • "+walletDetail(it)}+
            t("عملية مستقلة، احتسبها","Separate transaction, count it")).toTypedArray()
        AlertDialog.Builder(this).setTitle(t("هل هذه العملية نفسها؟","Is this the same transaction?"))
            .setItems(choices){_,i->
                val match=matches.getOrNull(i)
                val explanation=if(match==null)t("سيُحتسب هذا المبلغ كعملية أخرى.","Count this as another transaction.")
                    else t("ستُحسب العملية مرة واحدة مع الاحتفاظ بالملاحظات.","Count once and retain notes.")
                AlertDialog.Builder(this).setMessage(explanation).setPositiveButton(t("تأكيد","Confirm")){_,_->
                    if(vault.resolveMoney(id,match?.id))render()
                    else message(t("تعذرت المطابقة؛ قد تكون نسخة من نفس الإشعار أو تغير السجل. راجع المحفظة.","Could not resolve; it may be an exact replay or the ledger changed. Review the wallet."))
                }.setNegativeButton(android.R.string.cancel,null).show()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun moneyDialog(kind:SanaKind){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,dp(18),0)}
        val amount=EditText(this).apply{hint="JOD";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL}
        val note=EditText(this).apply{hint=t("ملاحظة اختيارية","Optional note")}
        box.addView(amount);box.addView(note)
        AlertDialog.Builder(this).setTitle(t("إضافة قيد","Add entry")).setView(box).setPositiveButton(t("حفظ","Save")){_,_->
            val value=SanaMoney.parse(amount.text.toString())
            val label=note.text.toString().trim().take(200).ifBlank{if(kind==SanaKind.CREDIT)t("دخل","Income")else t("مصروف","Expense")}
            if(value==null||SanaBankParser.sensitive(label)){message(t("المبلغ أو الملاحظة غير صالحة","Invalid amount or note"));return@setPositiveButton}
            when(vault.putMoney(SanaEntry(kind=kind,title=label,fils=value))){
                SanaMoneyOutcome.RECORDED->render()
                SanaMoneyOutcome.REVIEW->{render();message(t("في عملية مشابهة محفوظة للمراجعة، لم يُحتسب المبلغ مرة ثانية.","Similar transaction saved for review, not counted twice."))}
                SanaMoneyOutcome.DUPLICATE->message(t("العملية مسجلة من قبل","Already recorded"))
                SanaMoneyOutcome.FAILED->message(t("تعذر الحفظ","Save failed"))
            }
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun bankSource(){
        val apps=packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .distinctBy{it.activityInfo.packageName}.sortedBy{it.loadLabel(packageManager).toString()}
        if(apps.isEmpty())return
        AlertDialog.Builder(this).setTitle(t("اختر تطبيق الرسائل أو البنك","Choose the bank or SMS app"))
            .setItems(apps.map{it.loadLabel(packageManager).toString()}.toTypedArray()){_,i->
                val pkg=apps[i].activityInfo.packageName
                val sender=EditText(this).apply{hint=t("العنوان/المرسل كما يظهر بالإشعار","Exact notification title/sender");if(pkg==SanaBankImport.source(this@SanaHubActivity))setText(SanaBankImport.sender(this@SanaHubActivity))}
                AlertDialog.Builder(this).setTitle(t("المرسل المحدد فقط","Selected sender only")).setMessage(t("نحلل محليًا إشعارًا واضحًا بمبلغ دينار أردني واتجاه خصم أو إيداع. لا نحفظ نص الرسالة ولا رموز التحقق.","Only clearly directional JOD transaction alerts are parsed locally. Raw message text and verification codes are not saved."))
                    .setView(sender).setPositiveButton(t("تفعيل","Enable")){_,_->val title=sender.text.toString().trim();if(title.isBlank()||title.length>80){message(t("حدد عنوانًا صحيحًا","Enter a valid title"));return@setPositiveButton};SanaBankImport.configure(this,pkg,title);openSetting(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);render()}
                    .setNegativeButton(android.R.string.cancel,null).show()
            }.show()
    }
    private fun search(onChanged:(String)->Unit){
        val field=EditText(this).apply{hint=t("بحث محلي","Search locally");setText(query);setSingleLine()}
        root.addView(field)
        button(t("بحث","Search")){query=field.text.toString();onChanged(query)}
        if(query.isNotBlank())button(t("مسح البحث","Clear search")){query="";render()}
    }
    private fun matches(a:String)=query.isBlank()||Words.norm(a).contains(Words.norm(query))
    private fun memory(){
        heading(t("الذاكرة الخاصة","Private memory"));search{render()}
        button(t("إضافة ملاحظة أو رابط","Add a note or link")){simpleEntry(SanaKind.NOTE)}
        val list=rows()?:return
        list.filter{it.kind==SanaKind.NOTE||it.kind==SanaKind.LINK}.filter{matches(it.title+" "+it.text)}.take(100).forEach{entry(it,it.text+"\n"+date(it.at))}
        // Preserve previously saved Malak/Sana journal without migration or duplication.
        PrivateJournal(this).read().getOrNull()?.filter{matches(it.text)}?.take(100)?.forEach{root.addView(text(PrivateJournal.format(it),14f,sub))}
    }
    private fun history(){
        heading(t("سجل المحادثات","Conversation history"));block(t("اختياري، نص المحادثة ونتيجة الأوامر فقط. لا يتم حفظ الصوت أو الشاشة أو رموز التحقق.","Opt-in text and action results only; no audio, screenshots or verification codes."))
        button(if(SanaHistory.enabled(this))t("إيقاف حفظ المحادثات","Disable history")else t("تفعيل حفظ المحادثات","Enable history")){SanaHistory.set(this,!SanaHistory.enabled(this));render()}
        search{render()}
        rows()?.filter{it.kind==SanaKind.HISTORY&&matches(it.title+" "+it.text)}?.take(100)?.forEach{entry(it,date(it.at)+"\n"+it.text)}
    }
    private fun agenda(){
        heading(if(page=="university")t("وضع الجامعة","University mode") else if(page=="work")t("وضع الدوام","Work mode")else t("جدولك وتذكيراتك","Agenda"))
        if(page=="university")root.addView(SanaFaceView(this,true,true,false),LinearLayout.LayoutParams(-1,dp(115)))
        block(t("مثال أمر: ذكرني 2027-01-07 09:00 : امتحان الوطنية. التنبيه تقريبي بحسب أندرويد.","Example: remind me 2027-01-07 09:00 : exam. Android may delay the reminder."))
        button(t("إضافة موعد","Add event")){eventDialog()}
        val all=rows()?:return
        val zone=ZoneId.systemDefault()
        val target=when(query){ "today"->java.time.LocalDate.now(zone); "tomorrow"->java.time.LocalDate.now(zone).plusDays(1);else->null}
        all.filter{it.kind==SanaKind.AGENDA&&(target==null||Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate()==target)}.sortedBy{it.at}.take(100).forEach{entry(it,date(it.at)+"\n"+(if(it.at>=System.currentTimeMillis())t("قادم","Upcoming")else t("انتهى الموعد","Past")))}
    }
    private fun eventDialog(){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,dp(18),0)}
        val name=EditText(this).apply{hint=t("عنوان الموعد","Title")}
        val date=EditText(this).apply{hint="2027-01-07 09:00";inputType=InputType.TYPE_CLASS_DATETIME}
        box.addView(name);box.addView(date)
        AlertDialog.Builder(this).setView(box).setTitle(t("موعد جديد","New event")).setPositiveButton(t("حفظ","Save")){_,_->
            val r=SanaRequest.parse("add event "+date.text.toString().trim()+" : "+name.text.toString().trim()) as? SanaRequest.Agenda
            if(r==null||r.at<=System.currentTimeMillis()){message(t("راجع التاريخ والوقت","Check the date and time"));return@setPositiveButton}
            val row=SanaEntry(kind=SanaKind.AGENDA,title=r.title,at=r.at)
            if(vault.put(row)){if(!SanaReminder.schedule(this,row))message(t("حُفظ الموعد؛ فعّل الإشعارات للتذكير","Saved; enable notifications for reminders"));render()}
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun routines(){
        heading(t("الاختصارات","Routines"));block(t("مثال: احفظ اختصار الدراسة : افتح الحاسبة؛ افتح التقويم. أوامر فتح تطبيقات فقط، ولا يتم تنفيذ رسائل أو مدفوعات تلقائيًا من الاختصار.","Example: save routine study : open Calculator; open Calendar. App launches only; no automatic messages or payments."))
        button(t("إضافة اختصار","Add shortcut")){simpleEntry(SanaKind.ROUTINE)}
        rows()?.filter{it.kind==SanaKind.ROUTINE}?.forEach{entry(it,it.text);button(t("تشغيل","Run")+" "+it.title){val svc=AgentService.instance;if(svc==null){openSetting(Settings.ACTION_ACCESSIBILITY_SETTINGS);return@button};finish();android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(!visible){svc.startSession(false);svc.agent.handle("run routine "+it.title)}},350)}}
    }
    private fun simpleEntry(kind:SanaKind){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,dp(18),0)}
        val title=EditText(this).apply{hint=t("عنوان","Title")}
        val body=EditText(this).apply{hint=if(kind==SanaKind.ROUTINE)"open Calculator; open Calendar" else t("نص أو رابط","Text or URL");minLines=3}
        box.addView(title);box.addView(body)
        AlertDialog.Builder(this).setTitle(t("إضافة","Add")).setView(box).setPositiveButton(t("حفظ","Save")){_,_->
            val a=title.text.toString().trim().take(200);val b=body.text.toString().trim()
            val k=if(kind==SanaKind.NOTE&&(b.startsWith("https://")||b.startsWith("http://")))SanaKind.LINK else kind
            if(a.isBlank()||b.isBlank()||SanaBankParser.sensitive(a+" "+b)||kind==SanaKind.ROUTINE&&SanaRoutine.safeApps(b)==null||!vault.put(SanaEntry(kind=k,title=a,text=b.take(12000))))message(t("تحقق من الحقول","Check the fields"))else render()
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun documents(){
        heading(t("قارئ الملفات","Document reader"));block(t("اختر ملف PDF نصي، TXT، CSV، JSON، HTML، DOCX، PPTX أو XLSX. المعاينة محليًا فقط. الملفات المصورة تحتاج OCR منفصل.","Select text PDF, TXT, CSV, JSON, HTML, DOCX, PPTX or XLSX. Local preview only. Scanned documents need separate OCR."))
        button(t("اختيار ملف","Choose file")){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),REQ_DOC)}
        button(t("التقط صورة لقراءة نصها","Capture text photo")){
            runCatching{startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),REQ_CAMERA)}
                .onFailure{message(t("الكاميرا غير متاحة","Camera unavailable"))}
        }
    }
    private fun voiceSettings(){
        val choice=arrayOf(t("صوت Gemini","Gemini voice"),t("صوت OpenAI","OpenAI voice"),t("الشخصية","Persona"),t("وضع توفير البطارية","Battery saver"))
        AlertDialog.Builder(this).setTitle(t("الصوت والشخصية","Voice and persona")).setItems(choice){_,i->
            val p=Prefs(this)
            when(i){
                0->{val voices=arrayOf("Kore","Puck","Aoede","Charon")
                    AlertDialog.Builder(this).setTitle(t("صوت Gemini • حسب توفر النموذج","Gemini voice • model-dependent")).setSingleChoiceItems(voices,voices.indexOf(p.geminiVoice)){d,n->p.geminiVoice=voices[n];d.dismiss();message(t("تم حفظ الاختيار","Saved"))}.show()}
                1->{val voices=arrayOf("alloy","ash","ballad","coral","echo","sage","shimmer","verse","marin","cedar")
                    AlertDialog.Builder(this).setTitle("OpenAI Realtime").setSingleChoiceItems(voices,voices.indexOf(p.openaiVoice)){d,n->p.openaiVoice=voices[n];d.dismiss();message(t("تم حفظ الاختيار","Saved"))}.show()}
                2->{val modes=arrayOf("friendly","teacher","formal");val labels=arrayOf(t("طبيعي","Friendly"),t("أستاذ","Teacher"),t("رسمي","Formal"))
                    AlertDialog.Builder(this).setTitle(t("الشخصية","Persona")).setSingleChoiceItems(labels,modes.indexOf(p.sanaPersona)){d,n->p.sanaPersona=modes[n];d.dismiss();render()}.show()}
                else->AlertDialog.Builder(this).setTitle(t("توفير البطارية","Battery saver")).setMessage(t("يقلل مدة الاستماع بعد الرد ولا يبقي المعالج مستيقظا أثناء القفل؛ قد يؤخر النداء والشاشة مقفلة.","Shortens follow-up listening and releases standby wake lock; wake word may be delayed while locked."))
                    .setPositiveButton(t("تفعيل","Enable")){_,_->p.sanaSaver=true}.setNegativeButton(t("تعطيل","Disable")){_,_->p.sanaSaver=false}.show()
            }
        }.show()
    }
    private fun permissions(){
        heading(t("الصلاحيات والتشخيص","Permissions and diagnostics"))
        val svc=AgentService.instance
        block(t("التحكم: ","Controls: ")+(svc!=null).toString()+"\n"+t("الميكروفون: ","Microphone: ")+(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED)+"\n"+t("الإشعارات: ","Notification listener: ")+PhoneBrain.isEnabled(this)+"\n"+t("الإنترنت: ","Network: ")+SanaConnectivity.online(this))
        button(t("التحكم وإمكانية الوصول","Accessibility controls")){openSetting(Settings.ACTION_ACCESSIBILITY_SETTINGS)}
        button(t("أذونات التطبيق والمايك","App and microphone permissions")){runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+packageName)))}}
        button(t("مساعد النظام الافتراضي","Default digital assistant")){openSetting(Settings.ACTION_VOICE_INPUT_SETTINGS)}
        button(t("التطبيقات الخاصة • لا تتم مشاركتها","Private apps • excluded from sharing")){
            val apps=packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                .distinctBy{it.activityInfo.packageName}.filter{it.activityInfo.packageName!=packageName}.sortedBy{it.loadLabel(packageManager).toString()}
            val selected=SanaPrivacy.chosen(this).toMutableSet()
            AlertDialog.Builder(this).setTitle(t("تطبيقات يجب فتحها يدويًا","Apps to open manually"))
                .setMultiChoiceItems(apps.map{it.loadLabel(packageManager).toString()}.toTypedArray(),BooleanArray(apps.size){apps[it].activityInfo.packageName in selected}){_,i,on->val pkg=apps[i].activityInfo.packageName;if(on)selected.add(pkg)else selected.remove(pkg)}
                .setPositiveButton(t("حفظ","Save")){_,_->SanaPrivacy.set(this,selected);render()}
                .setNegativeButton(android.R.string.cancel,null).show()
        }
        button(t("الوصول للإشعارات","Notification access")){openSetting(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)}
        button(t("إعدادات البطارية","Battery settings")){openSetting(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)}
        button(t("إيقاف المايك ومشاركة الشاشة","Stop microphone and sharing")){svc?.endSession("owner privacy stop");message(t("تم الإيقاف","Stopped"))}
        if(android.os.Build.VERSION.SDK_INT>=33)button(t("إذن تنبيهات سَنا","Allow Sana reminder notifications")){requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),77)}
    }
    private fun openSetting(action:String){runCatching{startActivity(Intent(action))}.onFailure{message(t("افتح الإعداد من إعدادات الهاتف","Open this setting from Android settings"))}}
    private fun askBackup(export:Boolean){
        val field=EditText(this).apply{hint=t("عبارة مرور 12 حرفاً على الأقل","Passphrase, at least 12 characters");inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
        AlertDialog.Builder(this).setTitle(t("نسخة مشفرة","Encrypted backup")).setMessage(t("احتفظ بعبارة المرور. لا يمكن استعادتها. لا تتضمن النسخة مفاتيح الحسابات.","Keep the passphrase. It cannot be recovered. Provider keys are not included.")).setView(field)
            .setPositiveButton(t("متابعة","Continue")){_,_->val p=field.text.toString().toCharArray();field.text.clear()
                if(p.size<12){p.fill('\u0000');message(t("عبارة المرور قصيرة","Passphrase too short"));return@setPositiveButton}
                backupPass?.fill('\u0000');backupPass=p;backupExport=export
                val i=if(export)Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"sana-backup.sanavault")else Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE),REQ_BACKUP)
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    @Deprecated("Android Activity result API")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==REQ_BACKUP){
            val pass=backupPass;backupPass=null
            if(pass==null)return
            val uri=data?.data
            if(resultCode!=RESULT_OK||uri==null){pass.fill('\u0000');return}
            val export=backupExport
            Thread{
                val ok=runCatching{
                    if(export){val rows=vault.read().getOrThrow();val legacy=PrivateJournal(this).read().getOrElse{emptyList()}.map{SanaEntry(id="legacy-"+it.at+"-"+it.text.hashCode(),kind=SanaKind.NOTE,title=it.text.take(80),text=it.text,at=it.at)};val bytes=SanaBackup.encrypt((rows+legacy).distinctBy{it.id},pass);requireNotNull(contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}}
                    else{val bytes=requireNotNull(contentResolver.openInputStream(uri)).use{SanaDocuments.bounded(it,SanaVault.MAX_BYTES)};require(vault.merge(SanaBackup.decrypt(bytes,pass)))}
                }.isSuccess
                pass.fill('\u0000');runOnUiThread{if(!isFinishing){message(if(ok)t("اكتملت العملية","Done")else t("تعذر إتمام النسخة؛ راجع الملف أو عبارة المرور","Backup failed; check file or passphrase"));render()}}
            }.start()
        }else if(requestCode==REQ_CAMERA&&resultCode==RESULT_OK){
            @Suppress("DEPRECATION") val bitmap=data?.extras?.get("data") as? Bitmap
            if(bitmap==null){message(t("لم تصل صورة","No photo received"));return}
            val preview=ImageView(this).apply{setImageBitmap(bitmap);adjustViewBounds=true}
            AlertDialog.Builder(this).setTitle(t("قراءة النص عبر Gemini","Read text via Gemini")).setView(preview)
                .setMessage(t("سيتم إرسال هذه الصورة فقط إلى Gemini لمعرفة النص. تجنب تصوير بيانات حساسة.","Only this photo will be sent to Gemini for transcription. Avoid sensitive information."))
                .setPositiveButton(t("إرسال وقراءة","Send and read")){_,_->
                    Thread{val result=runCatching{SanaVision.readText(this,bitmap)}.getOrElse{t("تعذرت القراءة؛ تأكد من اتصال Gemini","OCR failed; check Gemini connection")}
                        runOnUiThread{if(!isFinishing)AlertDialog.Builder(this).setTitle(t("النص المقروء","Extracted text")).setMessage(result).setPositiveButton(android.R.string.ok,null).show()}
                    }.start()
                }.setNegativeButton(android.R.string.cancel,null).show()
        }else if(requestCode==REQ_DOC && resultCode==RESULT_OK){
            val uri=data?.data?:return
            Thread{
                val content=runCatching{SanaDocuments.read(this,uri)}.getOrElse{t("الملف غير مدعوم أو تعذرت قراءته","Unsupported or unreadable document")}
                runOnUiThread{if(!isFinishing){
                    val scroll=ScrollView(this).apply{addView(text(content,14f,ink))}
                    AlertDialog.Builder(this).setTitle(t("معاينة محلية","Local preview")).setView(scroll)
                        .setPositiveButton(t("إغلاق","Close"),null)
                        .setNegativeButton(t("ملخص محلي","Local summary")){_,_->AlertDialog.Builder(this).setTitle(t("أهم الجمل من الملف","Selected key sentences")).setMessage(SanaDocuments.summary(content)).setPositiveButton(android.R.string.ok,null).show()}
                        .setNeutralButton(t("حفظ أول 12000 حرف","Save first 12000 characters")){_,_->if(content.isNotBlank()&&vault.put(SanaEntry(kind=SanaKind.NOTE,title=t("مستند","Document"),text=content.take(12000))))message(t("تم الحفظ","Saved"))}.show()
                }}
            }.start()
        }
    }
    override fun onDestroy(){backupPass?.fill('\u0000');backupPass=null;super.onDestroy()}
    companion object{@Volatile var visible=false;private const val REQ_BACKUP=3101;private const val REQ_DOC=3102;private const val REQ_CAMERA=3103}
}

/** Native animated mascot. No image downloads or frame capture. */
internal class SanaFaceView(context:android.content.Context,private val gold:Boolean,private val teacher:Boolean,private val idle:Boolean):View(context){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        val s=minOf(width,height)*.72f;val x=width/2f;val y=height/2f;val tick=android.os.SystemClock.uptimeMillis()/600.0
        val bob=(kotlin.math.sin(tick)*height*.035).toFloat()
        p.color=if(gold)0xFFFFD340.toInt()else 0xFFEEEFF3.toInt()
        c.drawRoundRect(RectF(x-s*.78f,y-s*.45f+bob,x+s*.78f,y+s*.47f+bob),s*.25f,s*.25f,p)
        p.color=0xFF17191C.toInt()
        val eye=if(kotlin.math.sin(tick*.4)>.97)2f else s*.065f
        c.drawRoundRect(RectF(x-s*.31f,y-s*.14f+bob,x-s*.19f,y-s*.14f+bob+eye*2),eye,eye,p)
        c.drawRoundRect(RectF(x+s*.19f,y-s*.14f+bob,x+s*.31f,y-s*.14f+bob+eye*2),eye,eye,p)
        p.strokeWidth=s*.025f;p.style=Paint.Style.STROKE
        if(teacher){c.drawRoundRect(RectF(x-s*.47f,y-s*.24f+bob,x-s*.08f,y+s*.03f+bob),s*.07f,s*.07f,p);c.drawRoundRect(RectF(x+s*.08f,y-s*.24f+bob,x+s*.47f,y+s*.03f+bob),s*.07f,s*.07f,p);c.drawLine(x-s*.08f,y-s*.12f+bob,x+s*.08f,y-s*.12f+bob,p)}
        c.drawArc(RectF(x-s*.12f,y+s*.05f+bob,x+s*.12f,y+s*.25f+bob),10f,160f,false,p)
        p.style=Paint.Style.FILL
        if(teacher){p.color=0xFFFFD340.toInt();c.drawCircle(x+s*.88f,y+s*.12f+bob,s*.09f,p);p.strokeWidth=s*.035f;c.drawLine(x+s*.88f,y+s*.12f+bob,x+s*1.15f,y-s*.36f+bob,p)}
        if(isShown)postInvalidateDelayed(if(idle)100 else 66)
    }
}
