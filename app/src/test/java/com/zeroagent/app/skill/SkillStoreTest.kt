package com.zeroagent.app.skill

import com.zeroagent.app.skill.SkillStore.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class SkillStoreTest {
    private val key = Context(SkillStore.Target.HELP, Route.HOME, Layout.LIST, 1, 1)
    private val action = Action(1, 1, 1, 1, 99, key, Risk.LOCAL_READ, Hint.READ_LIST)
    private val after = Observation(2, 100, key)
    private val verified = Result(action, after, Outcome.VERIFIED)
    private val learned = Frame(action, after, verified, true, false, 1, 100)
    private val lookup = learned.copy(action = action.copy(job = 2, before = 3, observedAt = 101),
        current = after.copy(id = 3, tick = 101), independent = null, now = 101)

    private class Source(var frame: Frame) : Owner {
        var before = {}
        var after = {}
        @Synchronized override fun <T> locked(block: (Frame?) -> T): T {
            before()
            return block(frame).also { after() }
        }
        @Synchronized fun cancel() { frame = frame.copy(active = false) }
    }

    private class Fake(var page: Page = Page(1, 0, Slot.Empty), var isolated: Boolean = false) : Storage {
        var onRead = {}
        var unreadable = false
        var uncertain = false
        var conflict = false
        fun reopen() = Fake(page.copy(), isolated)
        override fun read(): Page? {
            val snapshot = synchronized(this) {
                check(!unreadable)
                if (isolated) null else page.copy()
            }
            onRead()
            return snapshot
        }
        @Synchronized override fun compareAndSet(expected: Long, next: Page): Write {
            writes++
            if (isolated) return Write.FAILED
            if (conflict || expected != page.revision) return Write.CONFLICT
            if (failure == Write.FAILED) return Write.FAILED
            page = next
            if (uncertain) {
                isolated = true
                error("unknown")
            }
            return failure ?: Write.COMMITTED
        }
        var failure: Write? = null
        var writes = 0
        var quarantines = 0
        var onIsolation = {}
        override fun quarantine() {
            quarantines++
            onIsolation()
            synchronized(this) { isolated = true }
        }
    }

    private val source = Source(learned)
    private val disk = Fake()
    private val store = SkillStore(source, disk)
    private fun save(fake: Fake = disk) = SkillStore(Source(learned), fake).learn(action)
    private fun hint(frame: Frame = lookup, fake: Fake = disk) =
        SkillStore(Source(frame), fake).suggest(frame.action)

    @Test fun onlyOwnerBoundIndependentSuccess() {
        val others = listOf(action.copy(job = 2), action.copy(generation = 2),
            action.copy(operation = 2), action.copy(before = 2), action.copy(context = key.copy(appVersion = 2)))
        for (other in others) {
            assertFalse(store.learn(other))
            source.frame = learned.copy(independent = verified.copy(action = other))
            assertFalse(store.learn(action))
            source.frame = learned
        }
        for (result in listOf(null, verified.copy(after = after.copy(id = 4)),
            verified.copy(after = after.copy(tick = 99)), verified.copy(outcome = Outcome.UNKNOWN),
            verified.copy(outcome = Outcome.FAILED), verified.copy(outcome = Outcome.ACCEPTED))) {
            source.frame = learned.copy(independent = result)
            assertFalse(store.learn(action))
        }
        for (frame in listOf(learned.copy(active = false), learned.copy(now = 5100),
            learned.copy(now = 99), learned.copy(contradicted = true))) {
            source.frame = frame
            assertFalse(store.learn(action))
        }
        assertEquals(Slot.Empty, disk.page.slot)
    }

    @Test fun riskIsClosedEvenWithMatchingProof() {
        for (risk in Risk.entries - Risk.LOCAL_READ) {
            val unsafe = action.copy(risk = risk)
            source.frame = learned.copy(action = unsafe, independent = verified.copy(action = unsafe))
            assertFalse(store.learn(unsafe))
            val fake = Fake()
            assertTrue(save(fake))
            assertNull(hint(lookup.copy(action = lookup.action.copy(risk = risk)), fake))
        }
    }

    @Test fun reopenRequiresNewObservationAndNeverOverwrites() {
        assertTrue(save())
        val reopened = disk.reopen()
        assertFalse(save(reopened))
        assertNull(hint(lookup.copy(action = lookup.action.copy(before = 2, observedAt = 100), current = after), reopened))
        assertEquals(Hint.READ_LIST, hint(fake = reopened))
        assertNull(hint(fake = reopened.reopen()))
        assertEquals(2L, reopened.page.revision)
        repeat(600) { assertFalse(save(reopened)) }
        assertEquals(Slot.Retired, reopened.page.slot)
    }

    @Test fun fullSlotRejectsFreshSuccessWithoutReplacingIt() {
        assertTrue(save())
        val next = lookup.copy(independent = Result(lookup.action, after.copy(id = 4, tick = 101), Outcome.VERIFIED),
            current = after.copy(id = 4, tick = 101))
        repeat(600) { assertFalse(SkillStore(Source(next), disk).learn(next.action)) }
        assertEquals(1L, disk.page.revision)
        assertEquals(Hint.READ_LIST, hint())
    }

    @Test fun incompatibilityLeavesPermanentTombstone() {
        val changed = listOf(key.copy(target = SkillStore.Target.SETTINGS), key.copy(route = Route.MENU),
            key.copy(layout = Layout.DETAIL), key.copy(appVersion = 2), key.copy(screenVersion = 2))
        for (bad in changed.map { lookup.copy(current = lookup.current.copy(context = it),
            action = lookup.action.copy(context = it)) } + listOf(lookup.copy(contradicted = true),
            lookup.copy(epoch = 2), lookup.copy(action = lookup.action.copy(observedAt = 99), now = 99, current = lookup.current.copy(tick = 99)),
            lookup.copy(action = lookup.action.copy(observedAt = 60100), now = 60100, current = lookup.current.copy(tick = 60100)),
            lookup.copy(now = 5101), lookup.copy(independent = verified.copy(outcome = Outcome.FAILED)))) {
            val fake = Fake()
            assertTrue(save(fake))
            assertNull(hint(bad, fake))
            assertEquals(Slot.Retired, fake.page.slot)
            val reopened = fake.reopen()
            assertFalse(save(reopened))
            assertNull(hint(fake = reopened))
        }
    }

    @Test fun staleStartAndNonAdvancingResultCannotTeach() {
        for (bad in listOf(action.copy(before = 2), action.copy(observedAt = 101),
            action.copy(step = Hint.INSPECT_DETAIL), action.copy(operation = 0))) {
            source.frame = learned.copy(action = bad, independent = verified.copy(action = bad))
            assertFalse(store.learn(bad))
        }
        val late = after.copy(tick = 5099)
        source.frame = learned.copy(current = late, now = late.tick, independent = verified.copy(after = late))
        assertFalse(store.learn(action))
    }

    @Test fun lastValidTickDoesNotRefreshLifetime() {
        assertTrue(save())
        fun at(tick: Long, id: Long) = lookup.copy(now = tick,
            action = lookup.action.copy(before = id, observedAt = tick),
            current = after.copy(tick = tick, id = id))
        assertEquals(Hint.READ_LIST, hint(at(60099, 3)))
        assertNull(hint(at(60100, 4)))
        assertNull(hint(at(102, 5), disk.reopen()))
    }

    @Test fun corruptionAndReadFailureNeverInitialize() {
        for (fake in listOf(Fake(Page(2, 0, Slot.Empty)), Fake(Page(1, 1, Slot.Empty)),
            Fake().apply { unreadable = true })) {
            assertFalse(save(fake))
            assertTrue(fake.isolated)
            assertFalse(save(fake.reopen()))
        }
    }

    @Test fun ambiguousWriteAndLostRevocationQuarantineAcrossReopen() {
        disk.uncertain = true
        assertFalse(save())
        assertNull(hint(fake = disk.reopen()))
        val fake = Fake()
        assertTrue(save(fake))
        fake.conflict = true
        assertNull(hint(lookup.copy(contradicted = true), fake))
        assertNull(hint(fake = fake.reopen()))
    }

    private fun <T> async(block: () -> T) = FutureTask<T> { block() }.also { Thread(it).start() }

    @Test fun cancelDuringReadWinsBeforeCommit() {
        for (learning in listOf(true, false)) {
            val fake = Fake()
            val owner = Source(if (learning) learned else lookup)
            if (!learning) assertTrue(save(fake))
            val entered = CountDownLatch(1)
            val resume = CountDownLatch(1)
            fake.onRead = { entered.countDown(); check(resume.await(5, TimeUnit.SECONDS)) }
            val worker = async {
                val subject = SkillStore(owner, fake)
                if (learning) subject.learn(action) else subject.suggest(lookup.action) != null
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            owner.cancel()
            resume.countDown()
            assertFalse(worker.get(5, TimeUnit.SECONDS))
            assertEquals(if (learning) 0L else 1L, fake.page.revision)
        }
    }

    @Test fun simultaneousRequestsHaveOneWinner() {
        for (learning in listOf(true, false)) {
            val fake = Fake()
            if (!learning) assertTrue(save(fake))
            val barrier = CyclicBarrier(2)
            fake.onRead = { barrier.await(5, TimeUnit.SECONDS); Unit }
            val workers = List(2) { async { if (learning) save(fake) else hint(fake = fake) != null } }
            assertEquals(1, workers.count { it.get(5, TimeUnit.SECONDS) })
        }
    }
    private val fresh = lookup.copy(action = lookup.action.copy(before = 4, observedAt = 102),
        current = after.copy(id = 4, tick = 102), now = 102)

    private fun assertStopped(writes: Int) {
        source.frame = fresh
        disk.failure = null
        disk.unreadable = false
        disk.onRead = { fail("stopped instance read storage") }
        assertNull(store.suggest(fresh.action))
        source.frame = learned
        assertFalse(store.learn(action))
        assertEquals(writes, disk.writes)
        assertEquals(1, disk.quarantines)
    }

    @Test fun committedButUnknownLearningCannotBecomeAHint() {
        disk.failure = Write.UNKNOWN
        assertFalse(store.learn(action))
        assertEquals(1L, disk.page.revision)
        assertStopped(1)
        assertNull(hint(fresh, disk.reopen()))
    }

    @Test fun failedCandidateWriteCannotReuseOldSuccess() {
        assertTrue(store.learn(action))
        source.frame = lookup
        disk.failure = Write.FAILED
        assertNull(store.suggest(lookup.action))
        assertEquals(1L, disk.page.revision)
        assertStopped(2)
        assertNull(hint(fresh, disk.reopen()))
    }

    @Test fun isolationFailureStillStopsThisInstance() {
        assertTrue(store.learn(action))
        source.frame = lookup
        disk.unreadable = true
        disk.onIsolation = { error("fence unavailable") }
        assertNull(store.suggest(lookup.action))
        assertStopped(1)
        assertFalse(disk.isolated)
        // Negative control: a copy without a shared fence cannot detect the fault.
        assertEquals(Hint.READ_LIST, hint(fresh, disk.reopen()))
    }

    @Test fun ownerFailureBeforeOrAfterCommit() {
        for (afterCommit in listOf(false, true)) {
            val fake = Fake()
            val owner = Source(lookup)
            val subject = SkillStore(owner, fake)
            assertTrue(save(fake))
            if (afterCommit) owner.after = { error("after") } else owner.before = { error("before") }
            assertNull(subject.suggest(lookup.action))
            assertEquals(if (afterCommit) 2L else 1L, fake.page.revision)
            owner.before = {}
            owner.after = {}
            owner.frame = fresh
            assertNull(subject.suggest(fresh.action))
            assertEquals(1, fake.quarantines)
            assertNull(hint(fresh, fake.reopen()))
        }
    }

    @Test fun onlyOrdinaryConflictAllowsContinuedUse() {
        disk.conflict = true
        assertFalse(store.learn(action))
        disk.conflict = false
        assertTrue(store.learn(action))
        source.frame = lookup
        disk.conflict = true
        assertNull(store.suggest(lookup.action))
        assertEquals(3, disk.writes)
        assertEquals(0, disk.quarantines)
        disk.conflict = false
        source.frame = fresh
        assertEquals(Hint.READ_LIST, store.suggest(fresh.action))
        assertEquals(2L, disk.page.revision)
    }

    @Test fun retirementNeverRetriesEvenWithBrokenIsolation() {
        for (write in listOf(Write.CONFLICT, Write.FAILED, Write.UNKNOWN)) {
            val fake = Fake()
            assertTrue(save(fake))
            val owner = Source(lookup.copy(contradicted = true))
            val subject = SkillStore(owner, fake)
            fake.conflict = write == Write.CONFLICT
            fake.failure = write
            fake.onIsolation = { error("broken") }
            assertNull(subject.suggest(lookup.action))
            owner.frame = fresh
            fake.conflict = false
            fake.failure = null
            assertNull(subject.suggest(fresh.action))
            assertEquals(2, fake.writes)
            assertEquals(1, fake.quarantines)
        }
    }

    @Test fun concurrentFaultSuppressesCommittedButUnpublishedHint() {
        assertTrue(store.learn(action))
        source.frame = lookup
        val committed = CountDownLatch(1)
        val release = CountDownLatch(1)
        source.after = {
            committed.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val pending = async { store.suggest(lookup.action) }
        assertTrue(committed.await(5, TimeUnit.SECONDS))
        disk.unreadable = true
        disk.onIsolation = { error("broken") }
        try {
            assertNull(async { store.suggest(lookup.action) }.get(5, TimeUnit.SECONDS))
        } finally {
            release.countDown()
        }
        assertNull(pending.get(5, TimeUnit.SECONDS))
        assertEquals(2L, disk.page.revision)
        assertStopped(2)
    }

    @Test fun blockedQuarantineHoldsNeitherOwnerNorAdmission() {
        assertTrue(store.learn(action))
        source.frame = lookup
        disk.failure = Write.FAILED
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        disk.onIsolation = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val pending = async { store.suggest(lookup.action) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        try {
            async { source.cancel() }.get(5, TimeUnit.SECONDS)
            assertNull(async { store.suggest(lookup.action) }.get(5, TimeUnit.SECONDS))
        } finally {
            release.countDown()
        }
        assertNull(pending.get(5, TimeUnit.SECONDS))
        assertStopped(2)
    }
}
