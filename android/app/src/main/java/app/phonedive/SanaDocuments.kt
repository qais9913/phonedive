package app.phonedive

import android.content.Context
import android.net.Uri
import android.os.Build
import android.graphics.pdf.PdfRenderer
import android.provider.OpenableColumns
import android.text.Html
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Document access is scoped to one owner-picked URI. No automatic upload, macros, formulas or network. */
internal object SanaDocuments {
    private const val MAX_INPUT=12*1024*1024
    private const val MAX_TEXT=70_000
    fun bounded(input:InputStream,limit:Int):ByteArray{
        val result=ByteArrayOutputStream()
        val buf=ByteArray(8192)
        while(true){val n=input.read(buf);if(n<0)break;if(n==0)continue;require(result.size()+n<=limit);result.write(buf,0,n)}
        return result.toByteArray()
    }
    fun read(ctx:Context,uri:Uri):String{
        val name=ctx.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0)else null
        }.orEmpty()
        val ext=name.substringAfterLast('.',"").lowercase()
        val mime=ctx.contentResolver.getType(uri).orEmpty()
        if(ext=="pdf"||mime=="application/pdf"){
            require(Build.VERSION.SDK_INT>=35)
            val fd=requireNotNull(ctx.contentResolver.openFileDescriptor(uri,"r"))
            return PdfRenderer(fd).use{r->
                val out=StringBuilder()
                val limit=minOf(r.pageCount,100)
                for(i in 0 until limit){
                    r.openPage(i).use{page->
                        out.append("\n--- ").append(i+1).append(" ---\n")
                        for(chunk in page.textContents) {
                            out.append(chunk.text.take((MAX_TEXT-out.length).coerceAtLeast(0))).append('\n')
                            if(out.length>=MAX_TEXT)break
                        }
                    }
                    if(out.length>=MAX_TEXT)break
                }
                if(r.pageCount>100||out.length>=MAX_TEXT)out.append("\n[Preview limited]")
                out.toString().take(MAX_TEXT).also{require(it.any{ch->ch.isLetter()})}
            }
        }
        val bytes=requireNotNull(ctx.contentResolver.openInputStream(uri)).use{bounded(it,MAX_INPUT)}
        return when(ext){
            "txt","md","csv","tsv","json","xml","log","srt"->bytes.toString(Charsets.UTF_8).take(MAX_TEXT)
            "html","htm"->Html.fromHtml(bytes.toString(Charsets.UTF_8),Html.FROM_HTML_MODE_LEGACY).toString().take(MAX_TEXT)
            "docx","pptx","xlsx"->office(bytes,ext)
            else->if(mime.startsWith("text/"))bytes.toString(Charsets.UTF_8).take(MAX_TEXT)else error("Unsupported file")
        }.also{require(it.isNotBlank()&&'\u0000' !in it)}
    }
    /** Bounded decompression even for unselected ZIP members; rejects huge/unsafe inputs. */
    private fun office(bytes:ByteArray,ext:String):String{
        val entries=linkedMapOf<String,ByteArray>();var budget=16*1024*1024;var count=0
        ZipInputStream(ByteArrayInputStream(bytes)).use{zip->
            while(true){
                val e=zip.nextEntry?:break;require(++count<=1500)
                val data=bounded(zip,budget);budget-=data.size
                val relevant=when(ext){
                    "docx"->e.name=="word/document.xml"
                    "pptx"->e.name.matches(Regex("ppt/slides/slide[0-9]+[.]xml"))
                    else->e.name=="xl/sharedStrings.xml"||e.name.matches(Regex("xl/worksheets/sheet[0-9]+[.]xml"))
                }
                if(relevant)entries[e.name]=data
                zip.closeEntry()
            }
        }
        return if(ext=="xlsx"){
            val shared=entries["xl/sharedStrings.xml"]?.let{tokens(it,"t")}.orEmpty()
            entries.filterKeys{it.startsWith("xl/worksheets/")}.entries.sortedBy{it.key}.joinToString("\n"){(path,xml)->
                val p=parser(xml);val out=StringBuilder(path.substringAfterLast('/').substringBefore('.')+"\n");var cellType="";var inCell=false
                while(p.eventType!=XmlPullParser.END_DOCUMENT&&out.length<MAX_TEXT){
                    when(p.eventType){
                        XmlPullParser.START_TAG->when(p.name){
                            "c"->{inCell=true;cellType=p.getAttributeValue(null,"t").orEmpty()}
                            "v","t"->if(inCell){val value=p.nextText();out.append(if(cellType=="s")shared.getOrNull(value.toIntOrNull()?:-1).orEmpty()else value).append('\t')}
                        }
                        XmlPullParser.END_TAG->when(p.name){"c"->inCell=false;"row"->out.append('\n')}
                        XmlPullParser.DOCDECL->error("DTD not supported")
                    }
                    p.next()
                }
                out.toString()
            }.take(MAX_TEXT)
        }else entries.entries.sortedBy{it.key}.joinToString("\n"){(_,xml)->tokens(xml,"t").joinToString(" ")}.take(MAX_TEXT)
    }
    private fun parser(bytes:ByteArray)=Xml.newPullParser().apply{
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        setInput(ByteArrayInputStream(bytes),null)
    }
    private fun tokens(bytes:ByteArray,tag:String):List<String>{
        val p=parser(bytes);val out=ArrayList<String>();var size=0
        while(p.eventType!=XmlPullParser.END_DOCUMENT&&size<MAX_TEXT){
            if(p.eventType==XmlPullParser.DOCDECL)error("DTD not supported")
            if(p.eventType==XmlPullParser.START_TAG&&p.name==tag){val x=p.nextText();out+=x;size+=x.length}
            p.next()
        }
        return out
    }
    /** A simple local extractive summary, not a generative or exhaustive analysis. */
    fun summary(text:String):String{
        val s=text.split(Regex("(?<=[.!?؟])\\s+|\\n+")).map{it.trim()}.filter{it.length>=25}.take(240)
        return if(s.size<=5)s.joinToString("\n\n").ifBlank{text.take(1200)}
        else {
            val words=s.map{Words.norm(it).split(' ').filter{w->w.length>3}}
            val frequencies=words.flatten().groupingBy{it}.eachCount()
            val chosen=words.indices.sortedByDescending{i->words[i].distinct().sumOf{frequencies[it]?:0}.toDouble()/(words[i].size.coerceAtLeast(1))}.take(5).sorted()
            chosen.joinToString("\n\n"){s[it]}.take(2500)
        }
    }
}
