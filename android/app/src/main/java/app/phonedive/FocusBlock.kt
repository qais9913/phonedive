package app.phonedive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Owner-controlled local focus list. Never blocks system apps, the launcher, settings or this assistant. */
internal class FocusBlock(private val context: Context) {
    data class App(val pkg: String, val label: String)
    private val prefs = context.getSharedPreferences("sana_focus", Context.MODE_PRIVATE)
    fun selected(): Set<String> = prefs.getStringSet("blocked", emptySet())?.toSet().orEmpty()
    fun apps(): List<App> {
        val homes = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }.toSet()
        return context.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
    ).mapNotNull { result ->
        val info = result.activityInfo.applicationInfo
        if (info.packageName == context.packageName || info.packageName in homes ||
            info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) null
        else App(info.packageName, result.loadLabel(context.packageManager).toString())
    }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }
    fun set(packages: Set<String>) {
        prefs.edit().putStringSet("blocked", packages.intersect(apps().map { it.pkg }.toSet())).apply()
    }
    fun isBlocked(pkg: String): Boolean {
        val now=System.currentTimeMillis()
        val until=prefs.getLong("until:$pkg",0L)
        val daily=prefs.getString("daily:$pkg",null)
        val minute=java.time.LocalTime.now().let{it.hour*60+it.minute}
        val timed=until>now||daily?.let{FocusSchedule.active(it,minute)}==true
        return (pkg in selected()||timed)&&apps().any{it.pkg==pkg}
    }
    fun temporary(pkg:String,until:Long){if(apps().any{it.pkg==pkg})prefs.edit().putLong("until:$pkg",until).apply()}
    fun daily(pkg:String,range:String){if(apps().any{it.pkg==pkg})prefs.edit().putString("daily:$pkg",range).apply()}
    fun remove(pkg: String) { prefs.edit().putStringSet("blocked", selected() - pkg).remove("until:$pkg").remove("daily:$pkg").apply() }
    fun findExact(name: String): App? = apps().filter { Words.norm(it.label) == Words.norm(name) || it.pkg == name }.singleOrNull()
}

internal object FocusSchedule {
    fun minutes(raw:String):Int? {val m=Regex("""(\d{2}):(\d{2})""").matchEntire(raw)?:return null
        val h=m.groupValues[1].toInt();val n=m.groupValues[2].toInt();return if(h in 0..23&&n in 0..59)h*60+n else null}
    fun active(raw:String,minute:Int):Boolean {
        val parts=raw.split('-');if(parts.size!=2)return false
        val start=minutes(parts[0])?:return false;val end=minutes(parts[1])?:return false
        return if(start<end)minute in start until end else if(start>end)minute>=start||minute<end else false
    }
}
internal data class FocusRequest(val block: Boolean, val app: String,val durationMinutes:Int=0,val dailyRange:String?=null) {
    companion object {
        fun parse(raw: String): FocusRequest? {
            val text = raw.trim().replace(Regex("^(?:يا\\s+س[َ]?نا|hey\\s+sana)[،,:]?\\s+", RegexOption.IGNORE_CASE), "")
            val normalized=LocalTools.arabicDigitsToLatin(text)
            val minutes=Regex("""^(?:وقف تطبيق|حظر تطبيق|block app)\s+(.+?)\s+(?:لمدة|for)\s+(\d{1,4})\s*(?:دقيقة|دقائق|minute|minutes)$""",RegexOption.IGNORE_CASE).matchEntire(normalized)
            if(minutes!=null){val n=minutes.groupValues[2].toIntOrNull()?:return null
                if(n !in 1..1440)return null
                return FocusRequest(true,minutes.groupValues[1].trim(),n)}
            val daily=Regex("""^(?:وقف تطبيق|حظر تطبيق|block app)\s+(.+?)\s+(?:يوميًا|يوميا|daily)\s+(?:من|from)\s+(\d{2}:\d{2})\s+(?:الى|إلى|to)\s+(\d{2}:\d{2})$""",RegexOption.IGNORE_CASE).matchEntire(normalized)
            if(daily!=null){val a=daily.groupValues[2];val b=daily.groupValues[3];if(FocusSchedule.minutes(a)==null||FocusSchedule.minutes(b)==null||a==b)return null;return FocusRequest(true,daily.groupValues[1].trim(),0,"$a-$b")}
            val patterns = listOf(
                false to Regex("^(?:الغ الحظر عن تطبيق|ألغ الحظر عن تطبيق|افتح الحظر عن تطبيق|unblock app)\\s+(.+)$", RegexOption.IGNORE_CASE),
                true to Regex("^(?:حظر تطبيق|احظر تطبيق|وقف تطبيق|وقف لتطبيق|block app)\\s+(.+)$", RegexOption.IGNORE_CASE)
            )
            for ((block, pattern) in patterns) {
                val app = pattern.matchEntire(text)?.groupValues?.get(1)?.trim()?.trimEnd('؟','!','.') ?: continue
                if (app.length in 2..100) return FocusRequest(block, app)
            }
            return null
        }
    }
}

internal object FocusActions {
    fun execute(svc: AgentService, request: String): String? {
        val parsed = FocusRequest.parse(request) ?: return null
        val context = Strings.of(svc, Words.hasArabic(request))
        if (!svc.isDeviceInteractiveAndUnlocked()) return context.getString(R.string.focus_unavailable)
        val store = FocusBlock(svc)
        val app = store.findExact(parsed.app) ?: return context.getString(R.string.focus_exact)
        when {
            !parsed.block->store.remove(app.pkg)
            parsed.durationMinutes>0->store.temporary(app.pkg,System.currentTimeMillis()+parsed.durationMinutes*60_000L)
            parsed.dailyRange!=null->store.daily(app.pkg,parsed.dailyRange)
            else->store.set(store.selected()+app.pkg)
        }
        val result = context.getString(if (parsed.block) R.string.focus_blocked else R.string.focus_unblocked, app.label)
        svc.overlay.showAnswer(result, null, onFollowUp = {})
        return result
    }
}

/** A visible, dismissible reminder. No device lock, admin privileges, credential prompt or hidden overlay. */
class FocusBlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        render()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); render() }
    private fun render() {
        val pkg = intent.getStringExtra("blocked_pkg") ?: run { finish(); return }
        val store = FocusBlock(this)
        if (!store.isBlocked(pkg)) { finish(); return }
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(Color.BLACK)
            val p = (24 * resources.displayMetrics.density).toInt(); setPadding(p,p,p,p)
        }
        root.addView(TextView(this).apply { text = getString(R.string.focus_screen, label); textSize = 25f; gravity=Gravity.CENTER; setTextColor(Color.WHITE) })
        root.addView(TextView(this).apply { text = getString(R.string.focus_screen_hint); textSize = 16f; gravity=Gravity.CENTER; setTextColor(0xFFCCCCCC.toInt()); setPadding(0,24,0,24) })
        root.addView(Button(this).apply { text = getString(R.string.focus_home); setOnClickListener { finish() } })
        root.addView(Button(this).apply { text = getString(R.string.focus_remove); setOnClickListener { store.remove(pkg); finish() } })
        setContentView(root)
    }
}
