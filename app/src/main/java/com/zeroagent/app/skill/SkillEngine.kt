package com.zeroagent.app.skill

/** One trusted, in-memory owner per job. Only the owner supplies time, observations
 * and classified outcomes. Neither ticket is an authorization or an action. */
internal class SkillEngine(
    private val job: String,
    private val route: Route,
    private val goal: String,
    private val deadline: Long,
    private val allowFallback: Boolean = false,
    private var attempts: Int = 0,
    private var units: Int = 0
) {
    enum class Route { X, SEA }
    enum class Step { OPEN, FILL, SUBMIT, RESULTS, TEXT, IMAGE, PREPARE, GENERATE_FOUR, OUTPUTS, SAVE }
    enum class Outcome { VERIFIED, ACCEPTED, RULE_MISS, UNCLEAR, UNKNOWN_RESULT, FATAL }
    enum class State { READY, PENDING, REPLAN, AUTH, HOLD, UNKNOWN, STOPPED, REFERENCES, FOUR_SAVED }
    enum class Access { CLEAR, CHALLENGE, OWNER_CONFIRMED, UNCERTAIN }
    enum class Price { ONE_UNIT, UNKNOWN }

    // Identity matters even for two jobs with identical metadata.
    class Request(
        val job: String, val generation: Long, val operation: Long, val observation: Long,
        val route: Route, val goal: String, val deadline: Long, val step: Step, val after: Long
    )
    class Candidate(val source: Request, val generic: Boolean, val target: String)
    class Card(val id: String, val body: String, val media: String?, val unique: Boolean)
    class Batch(val generationTicket: Candidate, val ids: List<String>)
    class Frame(
        val request: Request, val at: Long, val foreground: Route?, val access: Access,
        val target: String? = null, // unique, visible, enabled semantic target from trusted rules
        val focused: Boolean = false, val query: String? = null, val card: Card? = null,
        val baseline: Set<String>? = null, // null for incomplete or unstable inventories
        val batch: Batch? = null,
        val screenText: String = "", val memory: String = ""
    )
    class Hint(val request: Request, val target: String, val goal: String)

    init {
        require(job.isNotBlank() && goal.isNotBlank() && deadline > 0)
        require(attempts in 0..3 && units >= 0)
    }

    private var generation = 1L
    private var operation = 1L
    private var observation = 0L
    private var issuedAt = 0L
    private var time = 0L
    private var remaining = 50
    private var step = if (route == Route.X) Step.OPEN else Step.PREPARE
    private var request: Request? = null
    private var pending: Candidate? = null
    private var resume = State.READY
    private var baseline = emptySet<String>()
    private var accepted: Candidate? = null
    private var images = emptyList<String>()
    private val saves = mutableListOf<Candidate>()
    private val saved get() = saves.size
    private var unresolved: Candidate? = null
    private var stopped = false
    private var post: Card? = null

    @Volatile var state = State.READY
        private set

    // State controls planning only. Evidence survives loss of the callback slot.
    enum class Result { PENDING, UNKNOWN, AWAITING_OUTPUT, OUTPUT_CONFIRMED, NONE }
    data class Evidence(
        val stopped: Boolean,
        val result: Result,
        val unresolved: Candidate?,
        val acceptance: Candidate?,
        val postId: String?,
        val images: List<String>,
        val saves: List<Candidate>
    ) {
        // Unconfirmed IDs include unattempted saves. Only unresolved identifies
        // the specific proposal whose dispatch/result cannot be established.
        val unconfirmedSaves get() = images.drop(saves.size)
        val awaitingOutput get() = acceptance != null && postId == null && images.isEmpty()
    }

    @Synchronized fun evidence(): Evidence {
        val result = when {
            unresolved != null -> if (pending != null) Result.PENDING else Result.UNKNOWN
            accepted == null -> Result.NONE
            post != null || images.isNotEmpty() -> Result.OUTPUT_CONFIRMED
            stopped || state == State.HOLD || state == State.UNKNOWN -> Result.UNKNOWN
            else -> Result.AWAITING_OUTPUT
        }
        return Evidence(stopped, result, unresolved, accepted, post?.id, images.toList(), saves.toList())
    }

    private fun enter(next: State) {
        if (next == State.STOPPED || next == State.UNKNOWN) stopped = true
        request = null
        pending = null
        state = next
    }

    private fun live(now: Long): Boolean {
        if (now < time || now >= deadline) {
            stop()
            return false
        }
        time = now
        return true
    }

    @Synchronized fun stop() {
        if (state != State.UNKNOWN) enter(State.STOPPED)
    }

    // Invalidate even an outstanding proposal on a trusted foreground/access event.
    // Losing sight of a possibly dispatched effect cannot become a fresh attempt.
    @Synchronized fun interrupted(now: Long, foreground: Route?, access: Access) {
        if (!live(now) || state !in setOf(State.PENDING, State.READY, State.AUTH, State.REPLAN)) return
        when {
            unresolved != null ->
                enter(State.UNKNOWN)
            foreground != route || access != Access.CHALLENGE -> enter(State.HOLD)
            else -> {
                if (state != State.AUTH) resume = if (state == State.REPLAN) State.REPLAN else State.READY
                enter(State.AUTH)
            }
        }
    }

    @Synchronized fun nextGeneration() {
        if (accepted != null || step in setOf(Step.RESULTS, Step.TEXT, Step.IMAGE)) stop()
        else if (state == State.READY || state == State.AUTH) {
            generation++
            request = null
        } else if (state == State.PENDING || state == State.REPLAN) {
            stop()
        }
    }

    @Synchronized fun observe(now: Long): Request? {
        if (!live(now) || state !in setOf(State.READY, State.AUTH, State.REPLAN)) return null
        if (remaining-- <= 0) {
            stop()
            return null
        }
        return Request(job, generation, operation, ++observation, route, goal, deadline, step, now)
            .also { request = it }
    }

    private fun hold(): Candidate? {
        enter(State.HOLD)
        return null
    }

    @Synchronized fun plan(
        frame: Frame, now: Long, price: Price = Price.UNKNOWN, hint: Hint? = null
    ): Candidate? {
        val source = request ?: return null
        if (frame.request !== source || !live(now)) return null
        request = null
        if (frame.at <= source.after || frame.at > now || frame.foreground != route) return hold()
        if (frame.access == Access.CHALLENGE) {
            if (state != State.AUTH) resume = state
            enter(State.AUTH)
            return null
        }
        if (state == State.AUTH) {
            if (frame.access == Access.OWNER_CONFIRMED) enter(resume)
            return null // require another independent observation for planning
        }
        if (frame.access != Access.CLEAR) return hold()

        val target = when (step) {
            Step.OPEN -> "search"
            Step.FILL -> if (frame.focused) "query" else return hold()
            Step.SUBMIT -> if (frame.focused && frame.query == goal) "submit" else return hold()
            Step.RESULTS -> {
                if (frame.query != goal) return hold()
                val card = frame.card ?: return hold()
                if (!card.unique || !card.id.matches(Regex("[1-9][0-9]*")) || card.body.isBlank()) return hold()
                post = card
                advance(Step.TEXT)
                return null
            }
            Step.TEXT, Step.IMAGE -> {
                val card = post ?: return hold()
                val current = frame.card ?: return hold()
                if (frame.query != goal || !current.unique || current.id != card.id ||
                    current.body != card.body || current.media != card.media) return hold()
                if (step == Step.TEXT) card.id else card.media?.takeIf { it.isNotBlank() } ?: return hold()
            }
            Step.PREPARE -> "creation-form"
            Step.GENERATE_FOUR -> {
                if (frame.query != goal) return hold()
                baseline = frame.baseline?.toSet() ?: return hold()
                if (baseline.any { it.isBlank() }) return hold()
                "generate-four"
            }
            Step.OUTPUTS -> {
                val batch = frame.batch ?: return hold()
                val ids = batch.ids.toList()
                if (batch.generationTicket !== accepted || ids.size != 4 || ids.distinct().size != 4 ||
                    ids.any { it.isBlank() || it in baseline }) return hold()
                images = ids
                advance(Step.SAVE)
                return null
            }
            Step.SAVE -> images[saved]
        }
        if (frame.target != target) return hold()
        val generic = state == State.REPLAN
        if (generic) {
            if (!allowFallback || attempts <= 0 || units <= 0 || price != Price.ONE_UNIT ||
                hint?.request !== source || hint.goal != goal || hint.target != target) return hold()
            attempts--
            units--
        }
        return Candidate(source, generic, target).also {
            issuedAt = now
            if (generic || step in setOf(Step.SUBMIT, Step.GENERATE_FOUR, Step.SAVE)) {
                unresolved = it
            }
            pending = it
            state = State.PENDING
        }
    }

    private fun advance(next: Step) {
        operation++
        step = next
        enter(State.READY)
    }

    // The owner supplies a separate, ticket-bound finding. A click alone is never VERIFIED.
    @Synchronized fun report(ticket: Candidate, outcome: Outcome, now: Long, savedId: String? = null) {
        if (ticket !== pending || !live(now)) return
        if (now <= issuedAt) {
            enter(State.HOLD)
            return
        }
        // Only a matching save verification may carry a saved image ID.
        if (savedId != null && (step != Step.SAVE || outcome != Outcome.VERIFIED)) {
            stop()
            return
        }
        when (outcome) {
            Outcome.UNKNOWN_RESULT -> enter(State.UNKNOWN)
            Outcome.FATAL -> stop()
            Outcome.UNCLEAR -> enter(State.HOLD)
            Outcome.RULE_MISS -> {
                // Definitive local failure before dispatch only. Never retry a submission or save.
                if (ticket.generic || step !in setOf(Step.OPEN, Step.FILL, Step.TEXT, Step.IMAGE, Step.PREPARE)) stop()
                else if (allowFallback && attempts > 0 && units > 0) enter(State.REPLAN)
                else enter(State.HOLD)
            }
            Outcome.ACCEPTED -> {
                if (step != Step.SUBMIT && step != Step.GENERATE_FOUR) {
                    enter(State.HOLD)
                    return
                }
                accepted = ticket
                unresolved = null
                advance(if (step == Step.SUBMIT) Step.RESULTS else Step.OUTPUTS)
            }
            Outcome.VERIFIED -> {
                if (step == Step.SAVE && savedId != images[saved]) {
                    enter(State.HOLD)
                    return
                }
                if (ticket.generic) unresolved = null
                when (step) {
                    Step.PREPARE -> advance(Step.GENERATE_FOUR)
                    Step.OPEN -> advance(Step.FILL)
                    Step.FILL -> advance(Step.SUBMIT)
                    Step.TEXT -> if (post?.media == null) enter(State.REFERENCES) else advance(Step.IMAGE)
                    Step.IMAGE -> enter(State.REFERENCES)
                    Step.SAVE -> {
                        saves.add(ticket)
                        unresolved = null
                        if (saved == 4) enter(State.FOUR_SAVED) else advance(Step.SAVE)
                    }
                    else -> enter(State.HOLD)
                }
            }
        }
    }
}
