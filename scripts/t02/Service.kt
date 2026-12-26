package android.accessibilityservice
import android.view.accessibility.AccessibilityNodeInfo
import com.zeroagent.app.Count
open class AccessibilityService: android.content.Context() {
    val lock=android.app.KeyguardManager()
    fun <T> getSystemService(type:Class<T>):T?=type.cast(lock)
    var onRoot:()->Unit={}
    var rootInActiveWindow: AccessibilityNodeInfo?=null
        get() { val snapshot=field; onRoot(); return snapshot }
    val resources get()=this
    val displayMetrics get()=this
    val heightPixels=1800
    val widthPixels=1000
    fun dispatchGesture(g:GestureDescription,a:Any?,b:Any?):Boolean { Count.other++; return true }
    fun performGlobalAction(i:Int):Boolean { Count.other++; return true }
    companion object { const val GLOBAL_ACTION_BACK=1 }
}
class GestureDescription {
    class StrokeDescription(p:android.graphics.Path,a:Long,b:Long)
    class Builder {
        fun addStroke(s:StrokeDescription)=this
        fun build()=GestureDescription()
    }
}
