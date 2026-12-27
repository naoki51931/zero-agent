package com.zeroagent.app.g5

// Test-only. Strings stand for exact synthetic byte sequences, not names or URLs.
internal data class Run(val draft: String, val generation: Long)
internal data class FileImage(val document: String, val name: String, val bytes: String)
internal data class Copy(val run: Run, val item: String, val destination: String, val bytes: String)
internal enum class Phase { WAITING, COPYING, HELD, AUTOMATIC_REVIEW, MANUAL_REVIEW }

// A simulated local store. Reading a destination is independent of the copy callback.
internal class Disk {
    val files = mutableMapOf<String, Copy>()
    val used = mutableSetOf<String>()
    var permission = true

    fun verify(expected: List<Copy>): Boolean = permission && expected.size == 4 &&
        expected.map { it.item }.distinct().size == 4 &&
        expected.map { it.destination }.distinct().size == 4 &&
        expected.all { it.destination.isNotBlank() && files[it.destination] == it }
}
