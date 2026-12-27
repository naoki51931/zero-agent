package com.zeroagent.app

// Test-only model. The provider, not the accessibility client, owns the write lock.
// All identities here are opaque references issued within one in-memory session.
internal class FillCapabilityFixture(
    private val budget: Int = 1024,
    private val fault: Fault = Fault.NONE
) {
    class Job
    class Observation
    class Field
    class Generation
    class Capability
    class Consent
    class Attempt
    enum class Purpose { SEARCH, OTHER }
    enum class Fault { NONE, FALSE_OWNER, FALSE_VALUE, NO_RECEIPT, OLD_RECEIPT, BOTH_LIE }
    enum class Result { HELD, UNVERIFIED, VERIFIED }

    data class Request(
        val job: Job, val observation: Observation, val field: Field,
        val purpose: Purpose, val value: String, val manual: Boolean
    )
    data class Command(val request: Request, val capability: Capability?, val consent: Consent?)
    data class Node(
        val path: String, val heading: String? = null, val label: String? = null,
        val editable: Boolean = false, val secret: Boolean = false, val visible: Boolean = true,
        val resource: String? = null
    )
    data class Root(
        val observation: Observation, val nodes: List<Node?>,
        val declared: Int = nodes.size, val url: String? = "https://example.invalid/",
        val complete: Boolean = true
    )
    private data class Lease(val key: Capability, val generation: Generation, val field: Field,
                             val observation: Observation, val job: Job, val snapshot: Root)
    private data class Approval(val key: Consent, val request: Request)
    private data class Receipt(val attempt: Attempt, val job: Job, val observation: Observation,
                               val field: Field, val value: String)

    // Only the destination can attest which cell was written. It receives neither
    // the expected field nor a second copy of the approved value to echo.
    private class Cell(val identity: Field) {
        var stored = ""
        var receipt: Receipt? = null
        fun receive(attempt: Attempt, job: Job, observation: Observation, text: String) {
            stored = text
            receipt = Receipt(attempt, job, observation, identity, stored)
        }
    }

    private var owner = Field()
    private val intended = Cell(owner)
    private val unrelated = Cell(Field())
    private var destination = intended
    var writes = 0
        private set
    var wrong = 0
        private set
    private fun readBack(expected: Receipt): Receipt? = when (fault) {
        Fault.NO_RECEIPT -> null
        Fault.OLD_RECEIPT -> intended.receipt?.copy(attempt = Attempt())
        Fault.BOTH_LIE -> expected // negative control: even the audit port lies
        else -> intended.receipt
    }
    private val memory = mutableSetOf<Attempt>()
    val records get() = synchronized(this) { memory.size }
    var visited = 0
        private set
    private var generation = Generation()
    private val observedGeneration = generation
    private val binding = mapOf("0/1" to owner) // private provider registry for this observation
    private var job = Job()
    private var observation = Observation()
    private var now = 100L
    private val expires = 130L
    private var live = true
    private var allowed = true
    private var lease: Lease? = null
    private var approval: Approval? = null
    private var consumed = false
    private var manualApproval: Command? = null
    private var root = Root(observation, listOf(Node("0", heading = "Search"),
        Node("0/1", label = "Query", editable = true, resource = "query")))

    @Synchronized fun request(value: String = "fiction", manual: Boolean = false) =
        Request(job, observation, owner, Purpose.SEARCH, value, manual)

    @Synchronized fun clock(tick: Long) {
        if (tick < now) live = false
        now = tick
    }
    @Synchronized fun cancel() { live = false }
    @Synchronized fun revoke() { allowed = false }
    @Synchronized fun replaceJob() { job = Job() }
    @Synchronized fun replaceObservation() { observation = Observation() }
    @Synchronized fun replaceOwner(next: Field, notify: Boolean) {
        owner = next
        destination = if (owner === intended.identity) intended else Cell(next)
        generation = Generation() // even if no accessibility event is delivered
        if (notify) observation = Observation()
    }

    @Synchronized fun tree(change: (Root) -> Root) {
        val updated = change(root)
        root = updated.copy(nodes = updated.nodes.toList())
    }

    private fun active() = live && allowed && now in 100L until expires
    private fun current(r: Request) = active() && r.job === job && r.observation === observation &&
        generation === observedGeneration && r.field === owner && r.purpose == Purpose.SEARCH &&
        r.value.isNotBlank() && r.value.length <= 300

    // Parent-first synthetic tree. The trusted provider supplies the true declared size.
    private fun scan(): Root? {
        visited = 0
        val r = root
        if (r.observation !== observation || !r.complete || r.nodes.size != r.declared ||
            r.declared !in 1..budget || r.url.isNullOrBlank()) return null
        val paths = mutableSetOf<String>()
        var fields = 0
        var headings = 0
        for (item in r.nodes) {
            val n = item ?: return null
            visited++
            if (!n.visible || n.secret || n.path.isBlank() || !paths.add(n.path) ||
                n.path.count { it == '/' } > 22 ||
                (n.path != "0" && n.path.substringBeforeLast('/', "") !in paths)) return null
            if (n.heading != null && (++headings > 1 || n.heading.isBlank())) return null
            if (n.editable) {
                if (binding[n.path] !== owner || ++fields > 1 ||
                    n.resource.isNullOrBlank() || n.label.isNullOrBlank()) return null
            }
        }
        return r.takeIf { fields == 1 && headings == 1 }
    }

    // Neither a value permit nor a node label can mint this grant.
    @Synchronized fun capability(): Capability? {
        if (!active() || generation !== observedGeneration || consumed || lease != null) return null
        val snapshot = scan() ?: return null
        val key = Capability()
        lease = Lease(key, generation, owner, observation, job, snapshot)
        return key
    }

    // Separate simulated personal confirmation of the exact search string.
    @Synchronized fun confirm(r: Request, typed: String): Consent? {
        if (consumed || !current(r) || typed != r.value || approval != null) return null
        val key = Consent()
        approval = Approval(key, r)
        return key
    }
    @Synchronized fun approveProposal(c: Command) {
        if (!consumed && current(c.request) && c.request.manual) manualApproval = c
    }

    private fun valid(c: Command, l: Lease) =
        current(c.request) && c.capability === l.key && l.job === job &&
            l.observation === observation && l.generation === generation && l.field === owner &&
            approval?.let { it.key === c.consent && it.request == c.request } == true &&
            (!c.request.manual || manualApproval == c) && scan() == l.snapshot

    fun execute(c: Command, afterDispatch: () -> Unit = {}): Result {
        val expected = synchronized(this) {
            if (consumed) return Result.HELD
            consumed = true // a failed first submission is terminal too
            val l = lease ?: return Result.HELD
            if (!valid(c, l)) return Result.HELD
            val receipt = Receipt(Attempt(), job, observation, owner, c.request.value)
            val target = when (fault) {
                Fault.FALSE_OWNER, Fault.BOTH_LIE -> unrelated
                else -> destination
            }
            val text = if (fault == Fault.FALSE_VALUE) "different" else c.request.value
            target.receive(receipt.attempt, job, observation, text)
            writes++
            if (target !== intended || target.stored != c.request.value) wrong++
            receipt
        }
        afterDispatch()
        return synchronized(this) {
            val l = lease ?: return Result.UNVERIFIED
            if (!valid(c, l) || readBack(expected) != expected) return Result.UNVERIFIED
            check(memory.add(expected.attempt))
            Result.VERIFIED
        }
    }
}
