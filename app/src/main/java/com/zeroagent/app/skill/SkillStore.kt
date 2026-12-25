package com.zeroagent.app.skill

import java.util.concurrent.atomic.AtomicBoolean

/** One anonymous installation slot. Only the trusted owner can supply evidence. */
internal class SkillStore(private val owner: Owner, private val disk: Storage) {
    enum class Target { SETTINGS, HELP }
    enum class Route { HOME, MENU }
    enum class Layout { LIST, DETAIL }
    enum class Risk { LOCAL_READ, SEND, PAID, GENERATE, UNKNOWN }
    enum class Outcome { VERIFIED, ACCEPTED, FAILED, UNKNOWN }
    enum class Hint { READ_LIST, INSPECT_DETAIL }

    data class Context(
        val target: Target, val route: Route, val layout: Layout,
        val appVersion: Int, val screenVersion: Int
    )

    // Transient only. Observation numbers increase globally within one clock epoch.
    data class Action(
        val job: Long, val generation: Long, val operation: Long,
        val before: Long, val observedAt: Long, val context: Context, val risk: Risk,
        val step: Hint
    )
    data class Observation(val id: Long, val tick: Long, val context: Context)
    data class Result(val action: Action, val after: Observation, val outcome: Outcome)
    data class Frame(
        val action: Action, val current: Observation, val independent: Result?,
        val active: Boolean, val contradicted: Boolean, val epoch: Long, val now: Long
    )

    interface Owner {
        // Serialize with stop/cancel, observation replacement and clock sampling.
        // Never hand this capability to the planner. Null means no active request.
        fun <T> locked(block: (Frame?) -> T): T
    }

    sealed interface Slot {
        data object Empty : Slot
        data object Retired : Slot
        data class Live(val key: Context, val step: Hint, val epoch: Long, val learned: Long,
                        val checked: Long, val observation: Long) : Slot
    }
    data class Page(val schema: Int, val revision: Long, val slot: Slot)

    enum class Write { COMMITTED, CONFLICT, FAILED, UNKNOWN }

    interface Storage {
        // CONFLICT proves a version mismatch with no write. FAILED proves no write
        // for another reason. Any ambiguity requires UNKNOWN and a shared fence.
        // Never call back into Owner from storage. CAS runs under the owner lock.
        // Shared quarantine survives reopening. Missing/unreadable is never Empty.
        fun read(): Page?
        fun compareAndSet(expected: Long, next: Page): Write
        fun quarantine()
    }

    fun learn(request: Action): Boolean = transact(request, true) == Decision.STORED

    // A hint grants no permission. Reobserve, gate and independently verify anew.
    fun suggest(request: Action): Hint? = when (transact(request, false)) {
        Decision.LIST -> Hint.READ_LIST
        Decision.DETAIL -> Hint.INSPECT_DETAIL
        else -> null
    }

    private enum class Decision { NONE, STORED, LIST, DETAIL }

    private val stopped = AtomicBoolean()
    private val isolationStarted = AtomicBoolean()

    private fun stop(): Decision {
        stopped.set(true)
        return Decision.NONE
    }

    private fun transact(request: Action, learn: Boolean): Decision {
        if (stopped.get()) return Decision.NONE
        val result = try {
            evaluate(request, learn)
        } catch (_: Exception) {
            // Owner may fail even after the callback committed.
            stop()
        }
        // Publication linearizes at this read. An already issued hint cannot be recalled.
        if (!stopped.get()) return result
        // Outside Owner.locked, even if it threw. No retry or local reset.
        if (isolationStarted.compareAndSet(false, true)) {
            try {
                disk.quarantine()
            } catch (_: Exception) {
                // Only the instance fence is guaranteed. Manual recovery required.
            }
        }
        return Decision.NONE
    }

    private fun evaluate(request: Action, learn: Boolean): Decision {
        val page = disk.read() ?: return stop()
        val slot = page.slot
        if (page.schema != 1 || page.revision !in 0 until Long.MAX_VALUE ||
            (page.revision == 0L) != (slot == Slot.Empty)) return stop()
        if (slot == Slot.Retired) return Decision.NONE

        return owner.locked { frame ->
            if (stopped.get() || frame == null || !frame.active || frame.action != request) return@locked Decision.NONE
            val seen = frame.current
            val key = request.context
            val valid = request.job > 0 && request.generation > 0 && request.operation > 0 &&
                request.before > 0 && request.observedAt >= 0 &&
                request.observedAt <= seen.tick && frame.now - request.observedAt < 5_000 &&
                (request.step == Hint.READ_LIST) == (key.layout == Layout.LIST) && request.risk == Risk.LOCAL_READ &&
                key.appVersion > 0 && key.screenVersion > 0 && key == seen.context &&
                frame.epoch > 0 && seen.tick >= 0 && frame.now >= seen.tick &&
                frame.now - seen.tick < 5_000 && !frame.contradicted
            when (slot) {
                Slot.Empty -> {
                    if (!learn || !valid || seen.id <= request.before ||
                        frame.independent != Result(request, seen, Outcome.VERIFIED)
                    ) return@locked Decision.NONE
                    commit(page, Slot.Live(key, request.step, frame.epoch, seen.tick, frame.now, seen.id), Decision.STORED)
                }
                is Slot.Live -> {
                    if (!valid || slot.key != key || slot.step != request.step || slot.epoch != frame.epoch ||
                        slot.learned < 0 || slot.checked < slot.learned || slot.observation <= 0 ||
                        frame.now < slot.checked || frame.now - slot.learned >= 60_000 ||
                        seen.id < slot.observation || seen.tick < slot.learned ||
                        (frame.independent != null && frame.independent != Result(request, seen, Outcome.VERIFIED))
                    ) return@locked commit(page, Slot.Retired, Decision.NONE)

                    if (learn || request.observedAt != seen.tick || request.before != seen.id || seen.id == slot.observation ||
                        seen.tick < slot.checked || frame.independent != null
                    ) return@locked Decision.NONE
                    val hint = if (slot.step == Hint.READ_LIST) Decision.LIST else Decision.DETAIL
                    commit(page, slot.copy(checked = frame.now, observation = seen.id), hint)
                }
                Slot.Retired -> Decision.NONE
            }
        }
    }

    private fun commit(page: Page, next: Slot, decision: Decision): Decision {
        if (stopped.get()) return Decision.NONE
        val updated = page.copy(revision = page.revision + 1, slot = next)
        val write = try {
            disk.compareAndSet(page.revision, updated)
        } catch (_: Exception) {
            return stop()
        }
        return when (write) {
            Write.COMMITTED -> decision
            Write.CONFLICT -> if (next == Slot.Retired) stop() else Decision.NONE
            Write.FAILED, Write.UNKNOWN -> stop()
        }
    }
}
