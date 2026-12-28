package android.view.accessibility
import android.graphics.Rect

class AccessibilityNodeInfo(
    var viewIdResourceName:String="", var body:String="", var label:String="",
    var className:String="View", var x:Int=-1, vararg val children:AccessibilityNodeInfo?
) {
    var packageName:String?="com.twitter.android"
    var windowId=1
    var isVisibleToUser=true
    var isClickable=false
    var isEditable=false
    var isPassword=false
    var released=0
    var reads=0
    var fail=false
    val text get()=body.also { reads++ }
    val contentDescription get()=label.also { reads++; check(!fail) }
    val childCount get()=children.size
    fun getChild(i:Int)=children[i]
    fun recycle(){ released++ }
    fun getBoundsInScreen(r:Rect){ if(x>=0){ r.left=x; r.right=x+10 } }
}
