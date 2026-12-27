package android.accessibilityservice

import android.view.accessibility.AccessibilityNodeInfo

class AccessibilityService {
    companion object { const val GLOBAL_ACTION_BACK = 1 }
    val resources = this
    val displayMetrics = this
    val heightPixels = 1000
    val widthPixels = 1000
    var rootInActiveWindow: AccessibilityNodeInfo? = null
    fun performGlobalAction(action: Int): Boolean = error("Unexpected navigation")
    fun dispatchGesture(g: GestureDescription, callback: Any?, handler: Any?): Boolean = error("Unexpected gesture")
}

class GestureDescription {
    class Builder {
        fun addStroke(s: StrokeDescription) = this
        fun build() = GestureDescription()
    }
    class StrokeDescription(path: android.graphics.Path, start: Long, duration: Long)
}
