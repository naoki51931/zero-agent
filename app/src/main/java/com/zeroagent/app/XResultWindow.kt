package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo

/** A partial traversal must never hide a conflicting marker or an authentication prompt. */
internal object XResultWindow {
    fun owns(node: AccessibilityNodeInfo, window: Int) =
        window >= 0 && node.windowId == window && node.packageName?.toString() == "com.twitter.android"

    fun <T> read(root: AccessibilityNodeInfo, window: Int, current: () -> Boolean,
                 use: (List<AccessibilityNodeInfo>, List<XSearchEvidence.Node>) -> T): T? {
        val items = mutableListOf<AccessibilityNodeInfo>()
        val nodes = mutableListOf<XSearchEvidence.Node>()
        fun inspect(node: AccessibilityNodeInfo): Boolean {
            if (!owns(node, window)) return false
            if (node.isVisibleToUser) {
                if (node.isPassword) return false
                items.add(AccessibilityNodeInfo.obtain(node))
                nodes.add(XSearchEvidence.Node(
                    resourceId = node.viewIdResourceName.orEmpty(), hint = node.hintText?.toString().orEmpty(),
                    text = node.text?.toString().orEmpty(), description = node.contentDescription?.toString().orEmpty(),
                    editable = node.isEditable, focused = node.isFocused, clickable = node.isClickable
                ))
            }
            return true
        }
        return try {
            val complete = try {
                root.isVisibleToUser && XResultScan.complete(
                    root, ::inspect, { it.childCount }, { parent, i -> parent.getChild(i) }, { it.recycle() }
                ) && current()
            } catch (_: IllegalStateException) { false }
            if (complete) use(items, nodes) else null
        } finally { items.forEach { it.recycle() } }
    }
}
