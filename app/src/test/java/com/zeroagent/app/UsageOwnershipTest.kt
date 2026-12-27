package com.zeroagent.app

import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class UsageOwnershipTest {
    private val reported = UsageReport(UsageStatus.REPORTED, "0 USD")
    private val failed = UsageReport(UsageStatus.TRANSPORT)

    @Test fun onlyRegisteredObjectCanFinish() {
        val a = UsageJournal()
        val b = UsageJournal()
        val one = a.start(UsagePurpose.ACTION)
        val two = b.start(UsagePurpose.ACTION)
        val before = b.state.value
        b.finish(one, reported, "wrong")
        b.finish(UsageJournal.Ticket(two.number), failed)
        assertEquals(before, b.state.value)
        a.finish(one,failed)
        b.finish(two,reported,"wrong")
        assertEquals(1L,a.state.value.unknown)
        assertEquals(0L,b.state.value.pending)
        assertEquals(reported,b.state.value.rows.single().report)
    }

    @Test fun oldReplyCannotReplaceNewerRowOrClaimNewCapacity() {
        for (reset in listOf(true,false)) {
            val j = UsageJournal(1)
            val old = j.start(UsagePurpose.ACTION)
            if (reset) j.settingsChanged()
            val current = j.start(UsagePurpose.PLAN)
            j.finish(current,reported,"same")
            val row = j.state.value.rows.first()
            j.finish(old,reported,"same")
            assertEquals(row,j.state.value.rows.first())
            assertEquals(1L,j.state.value.unknown)
            assertEquals(0L,j.state.value.pending)
        }
        val j = UsageJournal(1)
        val retired = j.start(UsagePurpose.PLAN)
        j.settingsChanged()
        j.finish(retired,reported,"old")
        j.finish(j.start(UsagePurpose.PLAN),reported,"current")
        assertEquals(reported,j.state.value.rows.single().report)
    }

    @Test fun racingCompletionsAreIdempotent() {
        val j = UsageJournal()
        val ticket = j.start(UsagePurpose.GOAL)
        val gate = CountDownLatch(1)
        val threads = List(12) { thread { gate.await(); j.finish(ticket,failed) } }
        gate.countDown()
        threads.forEach { it.join() }
        assertEquals(1L,j.state.value.unknown)
        assertEquals(0L,j.state.value.pending)
    }

    @Test fun exhaustedNumbersNeverWrapOrConsumeActiveTicket() {
        val j = UsageJournal()
        UsageJournal::class.java.getDeclaredField("serial").apply { isAccessible = true }.setLong(j,Long.MAX_VALUE-1)
        val last = j.start(UsagePurpose.PLAN)
        j.finish(j.start(UsagePurpose.PLAN),reported,"overflow")
        assertTrue(j.state.value.exhausted)
        assertEquals(1L,j.state.value.pending)
        assertEquals(Long.MAX_VALUE,j.state.value.rows.single().number)
        j.finish(last,failed)
        assertEquals(1L,j.state.value.unknown)
    }
}
