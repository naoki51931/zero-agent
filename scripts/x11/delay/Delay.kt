package com.zeroagent.app
import android.content.Context
import kotlinx.coroutines.*
import org.json.JSONArray

class LocalSettings(val ctx:Context) {
    fun get(k:String,d:String):String { check(!ctx.failRead); return ctx.data }
    fun putAllDurably(vararg values:Pair<String,String>):Boolean {
        val entry = values.single()
        put(entry.first,entry.second)
        return !ctx.noAck
    }
    fun put(k:String,v:String) {
        ctx.writes++
        check(!ctx.failRecord)
        if (!ctx.noAck) ctx.data=v
    }
}
object XSearchEvidence { enum class Destination { RESULTS } }
object Build { object VERSION { const val SDK_INT = 35 } }
object Environment { const val DIRECTORY_DOWNLOADS = "" }
object MediaStore {
    object Downloads {
        const val DISPLAY_NAME=1; const val MIME_TYPE=2; const val RELATIVE_PATH=3
        const val IS_PENDING=4; const val EXTERNAL_CONTENT_URI=5
    }
}
class ContentValues { fun put(k:Int,v:Any) {} }
object AccessibilityService {
    interface TakeScreenshotCallback {
        fun onSuccess(result:ScreenshotResult)
        fun onFailure(errorCode:Int)
    }
    class ScreenshotResult(pixel:Int) {
        val hardwareBuffer = Bitmap(pixel)
        val colorSpace = 0
    }
}
class Bitmap(val pixel:Int) {
    val width=100
    val height=100
    object Config { const val ARGB_8888=1 }
    object CompressFormat { const val PNG=1 }
    companion object { fun wrapHardwareBuffer(b:Bitmap,c:Int): Bitmap? = b }
    fun copy(c:Int,mutable:Boolean)=this
    fun close() {}
    fun recycle() {}
    fun compress(f:Int,q:Int,s:Resolver):Boolean {
        s.pixel=pixel
        return s.mode!="compress"
    }
}
class Resolver(val mode:String): AutoCloseable {
    var streams=0
    var inserts=0
    var pixel=0
    var deletes=0
    var onUpdate:()->Unit={}
    fun insert(a:Int,b:ContentValues):String? {
        inserts++
        return if(mode=="insert") null else if (mode in listOf("different","parallel")) "content://mock/$inserts" else "content://mock/1"
    }
    fun openOutputStream(uri:String):Resolver? = this.also { streams++ }
    fun update(uri:String,v:ContentValues,a:Any?,b:Any?):Int {
        onUpdate()
        if(mode=="unknown") error("unknown")
        return if(mode=="zero") 0 else 1
    }
    fun delete(uri:String,a:Any?,b:Any?) { deletes++ }
    override fun close() {}
}
fun main() = runBlocking {
    for (mode in ("ok slow empty different multi likes alias duplicate other post author body media rotation window viewport missing package "+
        "stop cancel late after newJob notice windowNotice silent pixels carry during leave earlyStop old stopSaving failure insert compress unknown zero recordFail noAck readFail reuse prior parallel").split(" ")) {
        val s=ChromeAssistService(mode)
        if(mode=="other") s.current=frame(card(image(label=url+"b")))
        if(mode=="empty") s.current=frame(card())
        if(mode=="multi") s.current=frame(card(image(), image(40,url+"b")))
        if(mode=="prior") {
            check(XLocalImageAssociations.record(s,"content://mock/1",s.initial.anchors)==1)
            s.writes=0
            s.current=frame(card(image(),id="67890"))
        }
        if(mode=="noAck") s.noAck=true
        if(mode=="readFail") s.failRead=true
        if(mode=="recordFail") s.failRecord=true
        if(mode=="reuse" || mode=="different") {
            s.runPage()
            s.current=frame(card(image(),id="67890"))
        }
        if (mode in listOf("late","cancel","parallel")) {
            val job = launch(start=CoroutineStart.UNDISPATCHED) { s.runPage() }
            if (mode=="parallel") {
                s.runPage()
                s.late!!.onSuccess(AccessibilityService.ScreenshotResult(2))
            }
            if (mode=="late") {
                job.cancel()
                s.late!!.onSuccess(AccessibilityService.ScreenshotResult(2))
            }
            job.join()
        } else s.runPage()
        val entries=JSONArray(s.data)
        for(i in 0 until entries.length()) check(entries.getJSONObject(i).keySet()==
            setOf("key","screenshotUri","postId","mediaHash","left","top","right","bottom"))
        if(mode=="post" && entries.length()>0) check(entries.getJSONObject(0).getString("postId")=="12345")
        if(mode=="different") {
            check(entries.getJSONObject(0).getString("postId")=="12345")
            check(entries.getJSONObject(1).getString("postId")=="67890")
            check(entries.getJSONObject(0).getString("screenshotUri") != entries.getJSONObject(1).getString("screenshotUri"))
        }
        with(s.contentResolver) {
            println("$mode capture=${s.captures} insert=$inserts stream=$streams pixel=$pixel delete=$deletes put=${s.writes} rows=${entries.length()} next=${s.downstream}")
        }
    }
}
