package com.zeroagent.app

internal object XResultScan {
    fun owns(expected: Int, actual: Int, owner: String?) =
        expected >= 0 && actual == expected && owner == "com.twitter.android"

    fun <T : Any> complete(root: T, inspect: (T) -> Boolean, count: (T) -> Int,
                           child: (T, Int) -> T?, release: (T) -> Unit): Boolean {
        var visited = 0
        fun visit(node: T, depth: Int): Boolean {
            if (++visited > 512 || depth > 20 || !inspect(node)) return false
            val size = count(node)
            if (size !in 0..(512 - visited)) return false
            for (i in 0 until size) {
                val next = child(node, i) ?: return false
                try { if (!visit(next, depth + 1)) return false } finally { release(next) }
            }
            return count(node) == size
        }
        return visit(root, 0)
    }
}
