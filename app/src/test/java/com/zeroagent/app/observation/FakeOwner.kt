package com.zeroagent.app.observation

/** Simulator settings only. A returned sample always has its own immutable provenance. */
internal sealed interface Input
internal data class Generate(
    val quality: Quality = Quality.COMPLETE, val bytes: Long = 64
) : Input
internal enum class Fault : Input { OLD, FUTURE, OTHER_ID, OTHER_SOURCE, POST, MEDIA, AREA }
internal class Replay(val result: Evidence?) : Input

private class Feed(val kind: Source) {
    val issuer = Issuer(kind)
    var calls = 0

    fun read(input: Input?, ticket: Ticket, region: Region, now: Long): Evidence? {
        calls++
        return when (input) {
            null -> null
            is Replay -> input.result
            is Fault -> Evidence(
                ticket,
                when (input) {
                    Fault.OLD -> now - 1
                    Fault.FUTURE -> now + 1
                    else -> now
                },
                if (input == Fault.OTHER_ID) ObservationId() else ticket.id,
                if (input == Fault.OTHER_SOURCE) Source.entries.first { it != kind } else kind,
                when (input) {
                    Fault.POST -> region.copy(post = Target())
                    Fault.MEDIA -> region.copy(media = Target())
                    Fault.AREA -> region.copy(area = region.area.copy(left = region.area.left + 1))
                    else -> region
                },
                Quality.COMPLETE, 64
            )
            is Generate -> Evidence(ticket, now, ticket.id, kind, region, input.quality, input.bytes)
        }
    }
}

internal class Tree(nodes: List<Node?>) {
    private val snapshot = if (nodes.size in 1..1024) nodes.toList() else emptyList()
    val size get() = snapshot.size
    operator fun get(index: Int) = snapshot[index]
}

internal data class Scene(
    val screen: Screen, val region: Region, val nodes: Tree,
    val tree: Input? = Generate(), val image: Input? = null, val ocr: Input? = null
)

/**
 * Single trusted writer and clock. A consumer receives only the provider facade.
 * Every event (including restoration) cancels both pending and published observations.
 * Never invoke external callbacks while holding this monitor.
 */
internal class FakeOwner(
    private val expected: Screen, private val wanted: Target,
    private val expectedRegion: Region, initial: Scene
) {
    private val feeds = Source.entries.associateWith { Feed(it) }
    fun calls(source: Source) = feeds.getValue(source).calls
    private var frame = initial
    private var now = 0L
    private var stopped = false
    private var pending: Pending? = null
    private var live: Observation? = null
    var reads = 0
        private set

    internal class Read(
        val node: Node, val tree: Evidence, val image: Evidence?, val ocr: Evidence?
    )

    private class Pending(
        val id: ObservationId, val start: Long, val request: Request, val first: Read,
        var completion: Read? = null
    )

    val provider = object : ObservationProvider {
        override fun begin(request: Request) = start(request)
        override fun current(id: ObservationId) = lookup(id)
    }

    private fun invalidate() {
        pending = null
        live = null
    }

    @Synchronized fun event(next: Scene) {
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

    private fun inspect(id: ObservationId, request: Request, phase: Phase): Read? {
        val scope = frame.region
        if (scope != expectedRegion || !scope.area.inside(expected.width, expected.height)) return null
        // Issue and consume each ticket synchronously, once, on its designated channel.
        fun sample(input: Input?, source: Source): Evidence? {
            val feed = feeds.getValue(source)
            val ticket = Ticket(id, feed.issuer, phase, expectedRegion, now)
            val result = feed.read(input, ticket, scope, now) ?: return null
            return result.takeIf {
                it.ticket === ticket && it.id === id && it.source == source &&
                    it.scope == ticket.scope && it.capturedAt in ticket.issuedAt..now &&
                    it.quality == Quality.COMPLETE && it.bytes in 1L..MAX_BYTES
            }
        }
        val tree = sample(frame.tree, Source.TREE) ?: return null
        val image = if (request.image) sample(frame.image, Source.IMAGE) ?: return null else null
        val ocr = if (request.ocr) sample(frame.ocr, Source.OCR) ?: return null else null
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
        return Read(found ?: return null, tree, image, ocr)
    }

    @Synchronized private fun start(request: Request): ObservationId? {
        if (pending != null) return null
        live = null
        if (!eligible()) return null
        reads++
        val id = ObservationId()
        val first = inspect(id, request, Phase.START) ?: return null
        pending = Pending(id, now, request, first)
        return id
    }

    // Test-only access to the exact start reply for adversarial replay.
    @Synchronized fun startReply() = pending?.first

    /** Independent trusted probe. Scene describes the simulated environment, never a reply. */
    @Synchronized fun completeRead(id: ObservationId, scene: Scene): Read? {
        val active = pending ?: return null
        if (id !== active.id || active.completion != null) return null
        pending = null
        if (scene === frame) return null
        frame = scene
        if (!eligible() || now >= active.start + TTL) return null
        reads++
        val last = inspect(id, active.request, Phase.COMPLETE) ?: return null
        active.completion = last
        pending = active
        return last
    }

    @Synchronized fun finish(id: ObservationId, reply: Read?): Observation? {
        val active = pending ?: return null
        if (id !== active.id) return null
        pending = null
        if (reply == null || reply !== active.completion || !eligible() ||
            now >= active.start + TTL) return null
        val first = active.first
        if (reply.node != first.node || reply.tree.bytes != first.tree.bytes ||
            reply.image?.bytes != first.image?.bytes || reply.ocr?.bytes != first.ocr?.bytes) return null
        return Observation(active.request, id, expected, active.start, reply.tree.capturedAt,
            active.start + TTL, reply.node, reply.tree, reply.image, reply.ocr).also { live = it }
    }

    @Synchronized private fun lookup(id: ObservationId) =
        live?.takeIf { it.id === id && eligible() && now < it.expires }

    private companion object {
        const val TTL = 1000L
        const val MAX_BYTES = 1_048_576L
    }
}
