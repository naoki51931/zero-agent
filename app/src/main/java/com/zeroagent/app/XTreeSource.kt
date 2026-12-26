package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node
import java.util.Collections
import java.util.IdentityHashMap

/** C and F are the owner's Capture and Field objects. Never mint or reconstruct either. */
internal class XTreeSource<C : Any, F : Any>(
    private val owner: Owner<C, F>,
    private val acquire: () -> Root<C, F>?
) {
    data class Stamp<C, F>(
        val capture: C, val field: F, val window: Long, val version: Long, val epoch: Long,
        val pkg: String, val foreground: Boolean, val unlocked: Boolean, val content: Boolean
    ) {
        fun matches(other: Stamp<C, F>) = capture === other.capture && sameScreen(other)

        fun sameScreen(other: Stamp<C, F>) =
            field === other.field &&
                window > 0 && version > 0 && epoch > 0 &&
                window == other.window && version == other.version && epoch == other.epoch &&
                pkg == "com.twitter.android" && pkg == other.pkg &&
                foreground && other.foreground && unlocked && other.unlocked && content && other.content
    }

    interface Handle {
        val password: Boolean?
        val sensitive: Boolean?
        val visible: Boolean
        val editable: Boolean
        val focused: Boolean
        val clickable: Boolean
        val resourceId: String
        val text: String
        val description: String
        val hint: String
        val count: Int
        fun child(index: Int): Handle?
        fun release()
    }

    interface Root<C, F> : Handle {
        // Independently bound to this acquisition, never passed the requested capture.
        fun attest(): Stamp<C, F>?
    }

    class Frame<C, F>(val stamp: Stamp<C, F>, val tick: Long, val nodes: List<Node>)

    /** One pair per grant. current returns null without consent or on stop.
     * Revoke before any transition (including ABA). Callbacks must be bounded.
     */
    class Owner<C : Any, F : Any>(
        private val issued: Stamp<C, F>, private val last: C,
        private val start: Long, private val expires: Long,
        private val clock: () -> Long, private val current: () -> Stamp<C, F>?
    ) {
        private val first = issued.capture
        private var next: C? = first
        private var busy = false
        private var time = start


        @Synchronized fun revoke() { next = null }

        @Synchronized internal fun claim(c: C): Boolean {
            if (busy || c !== next || first === last || start < 0 || expires <= start) return false
            busy = true
            return true
        }

        @Synchronized internal fun checkLive(c: C, proof: Stamp<C, F>? = null): Stamp<C, F> {
            check(busy && c === next && !Thread.currentThread().isInterrupted)
            val state = checkNotNull(current())
            val now = clock()
            check(now >= time && now < expires && c === next && !Thread.currentThread().isInterrupted)
            time = now
            check(state.capture === c && state.matches(proof ?: state))
            check(issued.sameScreen(state))
            return state
        }

        @Synchronized internal fun publish(proof: Stamp<C, F>, nodes: List<Node>): Frame<C, F> {
            checkLive(proof.capture, proof)
            val frame = Frame(proof, time, nodes)
            next = if (proof.capture === first) last else null
            busy = false
            return frame
        }
    }

    fun read(expected: C, enabled: Boolean = false): Frame<C, F>? {
        if (!enabled || !owner.claim(expected)) return null
        var delivered = false
        return try {
            val state = owner.checkLive(expected)
            val scan = Scan { owner.checkLive(expected, state) }
            val proof = scan.collect(state)
            owner.checkLive(expected, proof)
            owner.publish(proof, scan.snapshot()).also { delivered = true }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: Exception) {
            null
        } finally {
            if (!delivered) owner.revoke()
        }
    }

    private inner class Scan(val guard: () -> Unit) {
        private val seen = IdentityHashMap<Handle, Boolean>()
        private val handles = ArrayList<Handle>(1024)
        private val values = ArrayList<Node>()
        private var bytes = 1024 * 1024

        fun snapshot(): List<Node> = Collections.unmodifiableList(values)

        private fun register(node: Handle) {
            check(seen.put(node, true) == null)
            handles.add(node)
        }

        fun collect(state: Stamp<C, F>): Stamp<C, F> {
            var failed = false
            var interrupted = false
            try {
                val root = checkNotNull(acquire())
                register(root)
                guard()
                val proof = checkNotNull(root.attest())
                check(proof.matches(state))
                val depths = IntArray(1024)
                var i = 0
                // Queue exhaustion proves coverage. Charge structural and hidden nodes too.
                while (i < handles.size) {
                    guard()
                    val node = handles[i]
                    check(node.password == false && node.sensitive == false)
                    guard()
                    val count = node.count
                    check(count in 0..(1024 - handles.size))
                    check(count == 0 || depths[i] < 64)
                    repeat(count) {
                        guard()
                        register(checkNotNull(node.child(it)))
                        depths[handles.lastIndex] = depths[i] + 1
                    }
                    i++
                }
                // No strings anywhere until the entire tree passes the sensitivity check.
                for (node in handles) {
                    guard()
                    if (!node.visible) continue
                    check(node.password == false && node.sensitive == false)
                    val value = Node(
                        resourceId = debit { node.resourceId }, text = debit { node.text },
                        description = debit { node.description }, hint = debit { node.hint },
                        editable = node.editable, focused = node.focused, clickable = node.clickable
                    )
                    check(!XSearchEvidence.isBlocked(listOf(value)))
                    values.add(value)
                }
                guard()
                check(proof.matches(checkNotNull(root.attest())))
                return proof
            } catch (e: InterruptedException) {
                interrupted = true
                throw e
            } finally {
                for (i in handles.indices.reversed()) {
                    try {
                        handles[i].release()
                    } catch (e: Exception) {
                        failed = true
                        if (e is InterruptedException) interrupted = true
                    }
                }
                if (interrupted) Thread.currentThread().interrupt()
                check(!failed)
            }
        }

        private inline fun debit(read: () -> String): String {
            guard()
            val s = read()
            check(s.length <= bytes)
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                check(cp !in 0xd800..0xdfff)
                bytes -= when {
                    cp <= 127 -> 1
                    cp <= 2047 -> 2
                    cp <= 65535 -> 3
                    else -> 4
                }
                check(bytes >= 0)
                i += Character.charCount(cp)
            }
            return s
        }
    }
}
