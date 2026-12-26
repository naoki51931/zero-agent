package android.view.accessibility
import com.zeroagent.app.Count
class AccessibilityNodeInfo(
    val value:String="", val forbidden:Boolean=false, val isPassword:Boolean=false,
    val isEditable:Boolean=false, val isVisibleToUser:Boolean=true,
    val viewIdResourceName:String?=null, val className:String="TextView",
    val isFocused:Boolean=false, val hintText:String?=null,
    val packageName:String="com.android.chrome", val windowId:Int=1,
    val fresh:Boolean=true, val isEnabled:Boolean=true,
    val kids:List<AccessibilityNodeInfo?> = emptyList()
) {
    var onText:()->Unit={}
    val text:String? get() { onText(); return if(forbidden) { Count.read++; null } else value }
    val contentDescription:String? get() { if(forbidden) Count.read++; return null }
    val childCount get()=kids.size
    fun getChild(i:Int)=kids[i]
    val parent:AccessibilityNodeInfo?=null
    val isClickable=true
    val isScrollable=false
    val collectionInfo:Grid?=if(value=="生成結果") Grid(0,1) else null
    class Grid(val rowCount:Int,val columnCount:Int)
    fun refresh()=fresh
    fun recycle() {}
    fun getBoundsInScreen(r:android.graphics.Rect) { r.top=1500 }
    fun performAction(i:Int,b:android.os.Bundle?=null):Boolean {
        when(i) {
            ACTION_CLICK -> { Count.click++; if(value=="生成する") Count.generate++ }
            ACTION_SET_TEXT -> Count.input++
            else -> Count.other++
        }
        return true
    }
    companion object {
        const val ACTION_CLICK=1
        const val ACTION_SET_TEXT=2
        const val ACTION_FOCUS=3
        const val ACTION_SCROLL_BACKWARD=4
        const val ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE="text"
    }
}
