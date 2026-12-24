package android.view.accessibility

import android.graphics.Rect

class AccessibilityNodeInfo(
    val text: String,
    val children: List<AccessibilityNodeInfo> = emptyList(),
    val className: String = "Text",
    val collectionInfo: Grid? = null,
    val bounds: Rect = Rect(),
    val click: (() -> Boolean)? = null
) {
    data class Grid(val rowCount: Int, val columnCount: Int)
    val packageName = "com.android.chrome"
    val contentDescription: String? = null
    val isVisibleToUser = true
    val isPassword = false
    val isEditable = false
    val isFocused = false
    val isScrollable = false
    val isClickable = click != null
    var parent: AccessibilityNodeInfo? = null
    init { children.forEach { it.parent = this } }
    val childCount get() = children.size
    fun getChild(i: Int) = children.getOrNull(i)
    fun recycle() {}
    fun getBoundsInScreen(r: Rect) {
        r.left = bounds.left
        r.top = bounds.top
        r.right = bounds.right
        r.bottom = bounds.bottom
    }
    fun performAction(action: Int, args: android.os.Bundle? = null): Boolean {
        check(action == ACTION_CLICK)
        return checkNotNull(click).invoke()
    }
    companion object {
        const val ACTION_CLICK = 1
        const val ACTION_FOCUS = 2
        const val ACTION_SET_TEXT = 3
        const val ACTION_SCROLL_BACKWARD = 4
        const val ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE = "text"
    }
}
