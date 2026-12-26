package com.zeroagent.app

/** Metadata is checked before requesting any labels. The result field is never an input source. */
internal object XResultTree {
    data class Meta(
        val parent: Int, val owner: String, val window: Int, val id: String, val type: String,
        val children: Int, val visible: Boolean, val editable: Boolean, val focused: Boolean,
        val password: Boolean, val clickable: Boolean, val scrollable: Boolean
    )

    data class Surface(val window: Int, val fieldId: String?)
    data class Snapshot(
        val surface: Surface, val destination: XSearchEvidence.Destination,
        val labels: Map<Int, XSearchEvidence.Node>
    )

    fun read(
        tree: List<Meta>, query: String, includeContent: Boolean,
        current: (Int) -> Meta, label: (Int) -> Pair<String, String>
    ): Snapshot? {
        val root = tree.firstOrNull() ?: return null
        if (!root.visible || root.window < 0 || root.parent != -1) return null
        var field: Int? = null
        val headers = mutableListOf<Int>()
        for ((i, node) in tree.withIndex()) {
            if (node.owner != "com.twitter.android" || node.window != root.window || node.password) return null
            val marker = XSearchEvidence.Node(resourceId = node.id)
            if (XSearchEvidence.isBlocked(listOf(marker)) || XSearchEvidence.isSubmissionControl(marker)) return null
            val known = XSearchEvidence.isSearchFieldId(node.id)
            if (node.editable || known || node.type == "android.widget.EditText") {
                if (field != null || !known || !node.editable || !node.visible || node.focused ||
                    node.type != "android.widget.EditText" || node.parent != 0 ||
                    node.children != 0 || node.scrollable) return null
                field = i
            }
            if (XSearchEvidence.isResultMarker(marker)) {
                if (!node.visible) return null
                headers.add(i)
            }
        }
        // Only support a direct, leaf search field beside one trusted result heading.
        if (field != null) {
            val header = headers.singleOrNull() ?: return null
            if (tree[header].parent != 0 || tree[header].children != 0 ||
                kotlin.math.abs(header - field) != 1 ||
                root.id !in setOf("", "android:id/content", "com.twitter.android:id/root")) return null
        }
        val surface = Surface(root.window, field?.let { tree[it].id })
        fun readLabel(i: Int): XSearchEvidence.Node? {
            val node = tree[i]
            if (i == field || !node.visible || current(i) != node) return null
            val (text, description) = label(i)
            if (current(i) != node) return null
            return XSearchEvidence.Node(node.id, text = text, description = description,
                focused = node.focused, clickable = node.clickable)
        }
        val labels = linkedMapOf<Int, XSearchEvidence.Node>()
        for (i in headers) labels[i] = readLabel(i) ?: return null
        val destination = XSearchEvidence.destination(labels.values.toList(), query)
        if (includeContent && destination == XSearchEvidence.Destination.RESULTS) {
            if (tree.indices.any { current(it) != tree[it] }) return null
            for (i in tree.indices) {
                if (i != field && tree[i].visible && i !in labels) labels[i] = readLabel(i) ?: return null
            }
        }
        if (tree.indices.any { current(it) != tree[it] }) return null
        return Snapshot(surface, destination, labels)
    }
}
