package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo
import com.zeroagent.app.XSearchConfirmation.Screen
import com.zeroagent.app.XSearchConfirmation.Window

/** Keep both snapshots alive until identity comparison and dispatch have finished. */
internal class XConfirmationWindow : AutoCloseable {
    private val retained = mutableListOf<AccessibilityNodeInfo>()

    fun read(root: AccessibilityNodeInfo?, event: Window?): Screen<AccessibilityNodeInfo>? {
        if (root == null) return null
        retained.add(root)
        if (!root.refresh() || !root.isVisibleToUser) return null
        val window = Window(root.packageName?.toString(), root.windowId)
        if (window != event || window.owner != "com.twitter.android") return null
        val items = mutableListOf<AccessibilityNodeInfo>()
        var remaining = 180
        fun visit(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (--remaining < 0 || depth > 20) return false
            if (node.isVisibleToUser) {
                if (node.windowId != window.id || node.packageName?.toString() != window.owner ||
                    node.isPassword || node.isShowingHintText && node.isEditable) return false
                items.add(node)
            }
            val count = node.childCount
            for (index in 0 until count) {
                val child = node.getChild(index) ?: return false
                retained.add(child)
                if (!child.refresh()) return false
                if (!visit(child, depth + 1)) return false
            }
            return count == node.childCount
        }
        if (!visit(root, 0)) return null
        val nodes = items.map {
            XSearchEvidence.Node(resourceId = it.viewIdResourceName.orEmpty(), text = it.text?.toString().orEmpty(),
                description = it.contentDescription?.toString().orEmpty(), editable = it.isEditable,
                focused = it.isFocused, clickable = it.isClickable &&
                    it.actionList.any { action -> action.id == AccessibilityNodeInfo.ACTION_CLICK })
        }
        return Screen(window, event, nodes, items, items.map { it.isEnabled })
    }

    override fun close() = retained.forEach { it.recycle() }
}
