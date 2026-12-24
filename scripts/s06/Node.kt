package android.view.accessibility

class AccessibilityNodeInfo(
    val text: String,
    val children: List<AccessibilityNodeInfo> = emptyList(),
    val className: String = "Text",
    val collectionInfo: Collection? = null,
    val click: (() -> Boolean)? = null
) {
    data class Collection(val rowCount: Int, val columnCount: Int = 1)
    companion object {
        const val ACTION_CLICK = 1
        const val ACTION_SET_TEXT = 2
        const val ACTION_FOCUS = 3
        const val ACTION_SCROLL_BACKWARD = 4
        const val ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE = "text"
    }
    val packageName = "com.android.chrome"
    val contentDescription: String? = null
    val parent: AccessibilityNodeInfo? = null
    val isVisibleToUser = true
    val isClickable = click != null
    val isPassword = false
    val isEditable = false
    val isFocused = false
    val isScrollable = false
    val childCount = children.size
    fun getChild(i: Int) = children.getOrNull(i)
    fun getBoundsInScreen(rect: android.graphics.Rect) = Unit
    fun performAction(action: Int, args: android.os.Bundle? = null): Boolean {
        check(action == ACTION_CLICK)
        return checkNotNull(click)()
    }
    fun recycle() = Unit
}
