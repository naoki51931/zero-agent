package com.zeroagent.app.execution

internal enum class Risk { LOCAL, PAID, EXTERNAL, UNKNOWN }
internal enum class Expected { SCREEN_CHANGE, TEXT_MATCH, VIEWPORT_CHANGE }
internal enum class Kind(val expected: Expected) {
    CLICK(Expected.SCREEN_CHANGE), FILL(Expected.TEXT_MATCH), SCROLL(Expected.VIEWPORT_CHANGE)
}
internal enum class Sample { ALPHA, BETA }
internal enum class Surface { FRONT, BACKGROUND, AUTH, NOTIFICATION, UNKNOWN }

// Reference identity only. Equal-looking nodes must never share a handle.
internal class Handle
internal data class Observation(
    val source: Handle, val id: Long, val at: Long, val expires: Long,
    val window: Handle, val screen: Handle, val node: Handle
)
internal data class Action(
    val job: Long, val generation: Long, val operation: Long,
    val observation: Observation, val kind: Kind, val expected: Expected,
    val risk: Risk, val value: Sample? = null
)

internal data class FakeTarget(
    val window: Handle, val screen: Handle, val node: Handle,
    val capability: Kind, val risk: Risk, val surface: Surface,
    val matches: Int, val visible: Boolean, val enabled: Boolean, val focused: Boolean
) {
    fun matches(action: Action): Boolean = with(action.observation) {
        this@FakeTarget.window === window && this@FakeTarget.screen === screen &&
            this@FakeTarget.node === node && surface == Surface.FRONT && matches == 1 &&
            visible && enabled && capability == action.kind && risk == action.risk &&
            risk != Risk.UNKNOWN && action.expected == capability.expected &&
            (if (capability == Kind.FILL) focused && action.value != null else action.value == null)
    }
}

internal class Permit
internal class Reservation
internal enum class State { READY, RESERVED, PENDING, NOT_SENT, ACCEPTED, UNKNOWN }
internal enum class Interrupt { STOP, CANCEL, CHANGE, TIMEOUT, CLOCK, PORT_FAILURE }
internal data class Receipt(
    val action: Action, val state: State, val interruption: Interrupt?,
    val stopped: Boolean = false, val cancelled: Boolean = false
)
internal enum class Reply { NOT_SENT, ACCEPTED, UNKNOWN }
internal interface ActionExecutor {
    fun reserve(action: Action, permit: Permit): Reservation?
    fun dispatch(key: Reservation): Receipt
}

// The synthetic queue can refuse admission before any handoff. A bare
// NOT_SENT claim, a missing acknowledgement or a throw cannot prove that.
internal enum class Admission { REJECT_BEFORE_ENQUEUE, ENQUEUE, UNOBSERVED }

internal class PortReceipt(
    val source: FakePort, val request: Action, val issuedAt: Long,
    val reply: Reply, val admission: Admission
)

internal class FakePort(
    private val failAfterEntry: Boolean = false,
    private val reply: Reply = Reply.UNKNOWN,
    private val slotAvailable: Boolean? = null,
    private val faultyTimestamp: Long? = null
) {
    var enqueued: Action? = null
        private set
    var calls = 0
        private set
    var issued: PortReceipt? = null
        private set

    fun submit(action: Action, now: Long): PortReceipt {
        calls++
        if (failAfterEntry) error("synthetic failure")
        val admission = when {
            slotAvailable == null -> Admission.UNOBSERVED
            !slotAvailable || enqueued != null -> Admission.REJECT_BEFORE_ENQUEUE
            else -> {
                enqueued = action
                Admission.ENQUEUE
            }
        }
        return PortReceipt(this, action, faultyTimestamp ?: now, reply, admission).also { issued = it }
    }
}

// One trusted, single-operation session. Only expose executor to the proposer.
// The owner supplies the original observation, target, monotonic time and events.
// No external callbacks or blocking I/O inside the monitor.
internal class ExecutionOwner(
    private val intent: Action,
    initial: FakeTarget,
    private var now: Long,
    private val port: FakePort
) {
    private val lock = Any()
    private var target = initial
    private var permit: Permit? = null
    private var reservation: Reservation? = null
    private var result = Receipt(intent, State.READY, null)

    private var pending: PortReceipt? = null
    private var dispatchedAt = 0L

    init {
        val observation = intent.observation
        when {
            now < 0 || observation.at < 0 || now < observation.at -> interrupt(Interrupt.CLOCK)
            now >= observation.expires -> interrupt(Interrupt.TIMEOUT)
        }
    }

    private fun valid() = with(intent.observation) {
        intent.job > 0 && intent.generation > 0 && intent.operation > 0 && id > 0 &&
            at >= 0 && now >= at && now < expires && target.matches(intent)
    }

    fun authorize(explicitRisk: Risk? = null): Permit? = synchronized(lock) {
        if (result.state != State.READY || permit != null || !valid() ||
            (intent.risk != Risk.LOCAL && explicitRisk != intent.risk)
        ) return null
        Permit().also { permit = it }
    }

    val executor: ActionExecutor = object : ActionExecutor {
        override fun reserve(action: Action, permit: Permit) = reserveOnce(action, permit)
        override fun dispatch(key: Reservation) = dispatchOnce(key)
    }

    private fun reserveOnce(action: Action, ticket: Permit): Reservation? =
        synchronized(lock) {
            if (ticket !== permit || action != intent || result.state != State.READY || !valid()) {
                return@synchronized null
            }
            permit = null
            result = result.copy(state = State.RESERVED)
            Reservation().also { reservation = it }
        }

    private fun dispatchOnce(key: Reservation): Receipt = synchronized(lock) {
        if (key === reservation && result.state == State.RESERVED) {
            if (!valid()) return interrupt(Interrupt.CHANGE)
            result = result.copy(state = State.PENDING)
            try {
                dispatchedAt = now
                pending = port.submit(intent, now)
            } catch (_: Exception) {
                return interrupt(Interrupt.PORT_FAILURE)
            }
        }
        result
    }

    // Only the exact object returned by submit can settle this attempt.
    // Ignore unrelated deliveries. Consume a malformed matching receipt as UNKNOWN.
    fun respond(ticket: PortReceipt): Receipt = synchronized(lock) {
        if (result.state != State.PENDING || ticket !== pending) return result
        pending = null
        val state = with(ticket) {
            when {
                source !== port || request !== intent || issuedAt != dispatchedAt ||
                    issuedAt > now || now >= intent.observation.expires -> State.UNKNOWN
                reply == Reply.ACCEPTED && admission == Admission.ENQUEUE -> State.ACCEPTED
                reply == Reply.NOT_SENT && admission == Admission.REJECT_BEFORE_ENQUEUE -> State.NOT_SENT
                else -> State.UNKNOWN
            }
        }
        result = result.copy(state = state)
        result
    }

    fun advance(time: Long): Receipt = synchronized(lock) {
        if (time < 0 || time < now) return interrupt(Interrupt.CLOCK)
        now = time
        if (now >= intent.observation.expires) interrupt(Interrupt.TIMEOUT) else result
    }

    // Every event retires the observation, even if the original tree returns.
    fun changed(current: FakeTarget): Receipt = synchronized(lock) {
        target = current
        interrupt(Interrupt.CHANGE)
    }

    fun stop(): Receipt = synchronized(lock) { interrupt(Interrupt.STOP) }
    fun cancel(): Receipt = synchronized(lock) { interrupt(Interrupt.CANCEL) }

    private fun interrupt(reason: Interrupt): Receipt {
        if (reason == Interrupt.STOP || reason == Interrupt.CANCEL) {
            result = result.copy(
                stopped = result.stopped || reason == Interrupt.STOP,
                cancelled = result.cancelled || reason == Interrupt.CANCEL
            )
        }
        val state = when (result.state) {
            State.READY, State.RESERVED -> State.NOT_SENT
            State.PENDING -> State.UNKNOWN
            else -> return result
        }
        permit = null
        pending = null
        result = result.copy(state = state, interruption = reason)
        return result
    }
}
