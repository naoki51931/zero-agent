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

    // Kotlin visibility boundary, not authentication of the supplied tree. Neither the
    // reservation nor the construction capability ever crosses a provider callback.
    private class Permit

    sealed class Frame<C, F> protected constructor(permit: Any) {
        init { check(permit is Permit) }
        abstract val stamp: Stamp<C, F>
        abstract val tick: Long
        abstract val nodes: List<Node>
    }

    private class Completed<C, F>(
        permit: Permit, override val stamp: Stamp<C, F>, override val tick: Long,
        override val nodes: List<Node>
    ) : Frame<C, F>(permit)

    /** One owner per pair. Revoke before any transition, including ABA. current and clock
     * are sampled without the lock. Neither callback receives a reservation or result.
     */
    class Owner<C : Any, F : Any>(
        private val issued: Stamp<C, F>, private val last: C,
        private val start: Long, private val expires: Long,
        private val clock: () -> Long, private val current: () -> Stamp<C, F>?
    ) {
        private val first = issued.capture
        private val lock = Any()
        private var next: C? = first
        private var reservation: Any? = null
        private var time = start
        private var firstTick = start

        fun revoke() = synchronized(lock) { next = null }

        internal fun reserve(key: Any, c: C): Boolean = synchronized(lock) {
            if (key !is Permit) return false
            if (reservation != null || c !== next || first === last || start < 0 || expires <= start) return false
            reservation = key
            true
        }

        internal fun active(key: Any) {
            check(!Thread.currentThread().isInterrupted)
            synchronized(lock) { check(key === reservation && next != null) }
        }

        internal fun sample(key: Any, c: C, proof: Stamp<C, F>? = null): Stamp<C, F> {
            active(key)
            val state = checkNotNull(current())
            check(state.capture === c && state.matches(proof ?: state) && issued.sameScreen(state))
            active(key)
            val now = clock()
            check(!Thread.currentThread().isInterrupted)
            synchronized(lock) {
                check(key === reservation && c === next)
                check(now >= time && now < expires)
                time = now
            }
            return state
        }

        internal fun commit(key: Any, c: C): Long {
            check(!Thread.currentThread().isInterrupted)
            return synchronized(lock) {
                check(key === reservation && c === next)
                if (c === first) {
                    firstTick = time
                    next = last
                } else {
                    check(time > firstTick)
                    next = null
                }
                reservation = null
                time
            }
        }
    }

    fun read(expected: C, enabled: Boolean = false): Frame<C, F>? {
        if (!enabled) return null
        val key = Permit()
        if (!owner.reserve(key, expected)) return null
        var delivered = false
        return try {
            val state = owner.sample(key, expected)
            val scan = Scan(key) { owner.sample(key, expected, state) }
            val proof = scan.collect(state)
            owner.sample(key, expected, proof)
            val nodes = scan.snapshot()
            owner.sample(key, expected, proof)
            // Linearization point. After commit there are no callbacks, even on delivery.
            val tick = owner.commit(key, expected)
            delivered = true
            Completed(key, proof, tick, nodes)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: Exception) {
            null
        } finally {
            if (!delivered) owner.revoke()
        }
    }

    private inner class Scan(val key: Any, val guard: () -> Unit) {
        private val seen = IdentityHashMap<Handle, Boolean>()
        private val handles = ArrayList<Handle>(1024)
        private val values = ArrayList<Node>()
        private val counts = IntArray(1024)
        private val visibility = BooleanArray(1024)

        // Recheck after callbacks, including the guard immediately preceding each string.
        // Atomic safe getters and revocation on same-size substitutions remain provider duties.
        private fun verify(i: Int) {
            val node = handles[i]
            check(node.count == counts[i] && node.visible == visibility[i])
            check(node.password == false && node.sensitive == false)
            owner.active(key)
        }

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
                    visibility[i] = node.visible
                    guard()
                    val count = node.count
                    check(count in 0..(1024 - handles.size))
                    check(count == 0 || depths[i] < 64)
                    counts[i] = count
                    repeat(count) {
                        guard()
                        verify(i)
                        register(checkNotNull(node.child(it)))
                        depths[handles.lastIndex] = depths[i] + 1
                    }
                    verify(i)
                    i++
                }
                // No strings anywhere until the entire tree passes the sensitivity check.
                for (index in handles.indices) {
                    guard()
                    verify(index)
                    if (!visibility[index]) continue
                    val node = handles[index]
                    val value = Node(
                        resourceId = debit(index) { node.resourceId }, text = debit(index) { node.text },
                        description = debit(index) { node.description }, hint = debit(index) { node.hint },
                        editable = node.editable, focused = node.focused, clickable = node.clickable
                    )
                    check(!XSearchEvidence.isBlocked(listOf(value)))
                    values.add(value)
                }
                guard()
                check(proof.matches(checkNotNull(root.attest())))
                guard()
                for (index in handles.indices) verify(index)
                return proof
            } catch (e: InterruptedException) {
                interrupted = true
                throw e
            } finally {
                if (Thread.interrupted()) interrupted = true
                for (i in handles.indices.reversed()) {
                    try {
                        handles[i].release()
                    } catch (e: Exception) {
                        failed = true
                        if (e is InterruptedException) interrupted = true
                    } finally {
                        // Preserve an interrupt even if a later release clears it.
                        if (Thread.interrupted()) interrupted = true
                    }
                }
                if (interrupted) Thread.currentThread().interrupt()
                check(!failed)
            }
        }

        private inline fun debit(index: Int, read: () -> String): String {
            guard()
            verify(index)
            val s = read()
            verify(index)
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
