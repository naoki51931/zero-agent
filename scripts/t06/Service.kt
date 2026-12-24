package android.accessibilityservice

import android.graphics.Path
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

class AccessibilityService(dir: File) : android.content.Context(dir) {
    val resources get() = this
    val displayMetrics get() = this
    val heightPixels = 2000
    val widthPixels = 1000
    var rootInActiveWindow: AccessibilityNodeInfo? = null
    fun dispatchGesture(g: GestureDescription, callback: Any?, handler: Any?): Boolean = error("gesture")
    fun performGlobalAction(action: Int): Boolean = error("global")
    companion object { const val GLOBAL_ACTION_BACK = 1 }
}

class GestureDescription {
    class StrokeDescription(path: Path, start: Long, duration: Long)
    class Builder {
        fun addStroke(stroke: StrokeDescription) = this
        fun build() = GestureDescription()
    }
}
