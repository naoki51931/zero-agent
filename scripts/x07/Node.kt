package android.view.accessibility

class AccessibilityNodeInfo(
    val viewIdResourceName: String = "",
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val children: List<AccessibilityNodeInfo> = emptyList()
) {
    val packageName = "com.twitter.android"
    val windowId = 1
    val isClickable = false
    val isVisibleToUser = true
    val isPassword = false
    val isEditable = false
    val childCount get() = children.size
    fun getChild(index: Int) = children.getOrNull(index)
    fun recycle() {}
    fun getBoundsInScreen(rect: android.graphics.Rect) { rect.right = 100 }
}
