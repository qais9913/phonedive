package app.phonedive

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class WakeProfile(val phrase: String, val samples: List<Array<FloatArray>>, val threshold: Double)
internal object WakeProfileStore {
    private fun legacy(context: Context) = AtomicFile(File(context.filesDir, "wake-profile-v2.json"))
    private fun file(context: Context, index: Int) = AtomicFile(File(context.filesDir, "sana-wake-$index.json"))
    fun load(context: Context): WakeProfile? = loadAll(context).firstOrNull()
    fun loadAll(context: Context): List<WakeProfile> {
        val old = read(legacy(context))
        return SanaWakeAliases.phrases.indices.mapNotNull { i ->
            read(file(context, i))?.takeIf { SanaWakeAliases.index(it.phrase) == i }
                ?: old?.takeIf { SanaWakeAliases.index(it.phrase) == i }
        }
    }
    private fun read(source: AtomicFile): WakeProfile? = runCatching {
        val obj=JSONObject(String(source.readFully(), Charsets.UTF_8)); val arr=obj.getJSONArray("samples")
        if(arr.length()!=3) return null
        val templates=(0 until arr.length()).map { i -> val sample=arr.getJSONArray(i); require(sample.length() in 8..150); Array(sample.length()){j->val frame=sample.getJSONArray(j); require(frame.length()==WakeAcoustics.DIM); FloatArray(frame.length()){k->frame.getDouble(k).toFloat().also{require(it.isFinite())}}} }
        val threshold=obj.getDouble("threshold"); require(threshold in 0.22..0.48)
        val phrase=obj.getString("phrase")
        if (!SanaWakeAliases.accepted(phrase)) return null
        WakeProfile(phrase,templates,threshold)
    }.getOrNull()
    fun save(context:Context,profile:WakeProfile):Boolean {
        val data=JSONObject().put("phrase",profile.phrase).put("threshold",profile.threshold).put("samples",JSONArray().apply{
            profile.samples.forEach{sample->put(JSONArray().apply{sample.forEach{frame->put(JSONArray().apply{frame.forEach{put(it.toDouble())}})}})}
        }).toString().toByteArray(Charsets.UTF_8)
        val index = SanaWakeAliases.index(profile.phrase)
        if (index < 0) return false
        val f=file(context,index)
        val out=runCatching{f.startWrite()}.getOrNull()?:return false
        return try{out.write(data);f.finishWrite(out);true}catch(_:Exception){f.failWrite(out);false}
    }
    fun clear(context: Context) { legacy(context).delete(); SanaWakeAliases.phrases.indices.forEach { file(context, it).delete() } }
}
