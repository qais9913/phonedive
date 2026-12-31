package app.phonedive

import android.content.Context

/** Apps explicitly marked private are not visible to the cloud or controlled by Sana.
 * Known banking labels are treated conservatively by default; no credential automation. */
internal object SanaPrivacy {
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("sana_private_apps",Context.MODE_PRIVATE)
    fun chosen(ctx:Context):Set<String> =prefs(ctx).getStringSet("packages",emptySet())?.toSet().orEmpty()
    fun set(ctx:Context,pkgs:Set<String>){prefs(ctx).edit().putStringSet("packages",pkgs).apply()}
    private val bank=Regex("""(?i)\b(bank|banking|wallet)\b|بنك|مصرف|محفظة""")
    fun protectedScreen(svc:AgentService):Boolean{
        if(SanaHubActivity.visible||privateApp(svc,svc.frontApp()))return true
        return runCatching{svc.windows.any{w->w.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION&&privateApp(svc,w.root?.packageName?.toString())}}.getOrDefault(false)
    }
    fun privateApp(ctx:Context,pkg:String?):Boolean{
        if(pkg.isNullOrBlank())return false
        if(pkg in chosen(ctx))return true
        val name=runCatching{ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg,0)).toString()}.getOrDefault("")
        return bank.containsMatchIn(name)
    }
}
