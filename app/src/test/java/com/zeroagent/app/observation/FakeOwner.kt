package com.zeroagent.app.observation

/** Fixed synthetic metadata only. Null source means not requested. */
internal data class Sample(
    val quality: Quality = Quality.COMPLETE, val bytes: Long = 64,
    val stale: ObservationId? = null, val region: Region? = null
)

internal class Tree(nodes: List<Node?>) {
    private val snapshot = if (nodes.size in 1..1024) nodes.toList() else emptyList()
    val size get() = snapshot.size
    operator fun get(index: Int) = snapshot[index]
}

internal data class Frame(
    val screen: Screen, val region: Region, val nodes: Tree,
    val tree: Sample? = Sample(), val image: Sample? = null, val ocr: Sample? = null
)

/**
 * Single trusted writer and clock. A consumer receives only the provider facade.
 * Every event (including restoration) cancels both pending and published observations.
 * Never invoke external callbacks while holding this monitor.
 */
internal class FakeOwner(
    private val expected: Screen, private val wanted: Target,
    private val expectedRegion: Region, initial: Frame
) {
    private var frame = initial
    private var now = 0L
    private var stopped = false
    private var pending: Pending? = null
    private var live: Observation? = null
    var reads = 0
        private set

    private class Pending(
        val id: ObservationId, val start: Long, val node: Node,
        val tree: Evidence, val image: Evidence?, val ocr: Evidence?
    )

    val provider = object : ObservationProvider {
        override fun begin() = start()
        override fun current(id: ObservationId) = lookup(id)
    }

    private fun invalidate() {
        pending = null
        live = null
    }

    @Synchronized fun event(next: Frame) {
        invalidate()
        frame = next
    }

    @Synchronized fun stop() {
        stopped = true
        invalidate()
    }

    @Synchronized fun tick(time: Long) {
        if (time < now || time > Long.MAX_VALUE - TTL) stop()
        else {
            now = time
            if (pending?.let { now >= it.start + TTL } == true ||
                live?.let { now >= it.expires } == true) invalidate()
        }
    }

    private fun eligible() = !stopped && frame.screen.safe() && frame.screen == expected

    private fun inspect(id: ObservationId): Pending? {
        val scope = frame.region
        if (scope != expectedRegion || !scope.area.inside(expected.width, expected.height)) return null
        fun sample(input: Sample?, source: Source): Evidence? {
            if (input == null || input.quality != Quality.COMPLETE ||
                input.bytes !in 1L..MAX_BYTES || (input.stale ?: id) !== id ||
                (input.region ?: scope) != scope) return null
            return Evidence(id, source, scope, input.quality, input.bytes)
        }
        val tree = sample(frame.tree, Source.TREE) ?: return null
        val image = frame.image?.let { sample(it, Source.IMAGE) ?: return null }
        val ocr = frame.ocr?.let { sample(it, Source.OCR) ?: return null }
        if (tree.bytes + (image?.bytes ?: 0L) + (ocr?.bytes ?: 0L) > MAX_BYTES) return null

        val nodes = frame.nodes
        if (nodes.size !in 1..1024) return null
        var found: Node? = null
        for (index in 0 until nodes.size) {
            val node = nodes[index] ?: return null
            val target = node.target ?: return null
            if (target !== wanted) continue
            if (found != null || !node.visible || !node.enabled || !node.actionable ||
                node.region != scope || (node.role == Role.FIELD && !node.focused)) return null
            found = node
        }
        return Pending(id, now, found ?: return null, tree, image, ocr)
    }

    @Synchronized private fun start(): ObservationId? {
        if (pending != null) return null
        live = null
        if (!eligible()) return null
        reads++
        pending = inspect(ObservationId())
        return pending?.id
    }

    /** A late callback carries only its original ticket, endRead models a fresh trusted probe without event delivery. */
    @Synchronized fun finish(id: ObservationId, endRead: Frame? = null): Observation? {
        val first = pending ?: return null
        if (first.id !== id) return null
        pending = null
        if (endRead != null) frame = endRead
        if (!eligible() || now >= first.start + TTL) return null
        reads++
        val last = inspect(id) ?: return null
        if (last.node != first.node || last.tree != first.tree ||
            last.image != first.image || last.ocr != first.ocr) return null
        return Observation(id, expected, first.start, now, first.start + TTL,
            last.node, last.tree, last.image, last.ocr).also { live = it }
    }

    @Synchronized private fun lookup(id: ObservationId) =
        live?.takeIf { it.id === id && eligible() && now < it.expires }

    private companion object {
        const val TTL = 1000L
        const val MAX_BYTES = 1_048_576L
    }
}
