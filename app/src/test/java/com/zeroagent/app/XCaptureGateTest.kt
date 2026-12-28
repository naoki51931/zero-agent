package com.zeroagent.app

import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Box
import com.zeroagent.app.XImageAssociationGuard.Frame
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class XCaptureGateTest {
    private val gate = XCaptureGate()
    private val job = Job()
    private val uri = "content://mock/1"
    private val box = Box(0, 0, 100, 100)
    private val anchor = Anchor("12345", "a".repeat(64), box, box, ownerDigest = "first")
    private val frame = Frame(1, 0, box, listOf(anchor))
    private fun begin() = gate.begin(job, frame) { true }
    private fun saved() = begin().also {
        assertTrue(it.receive { frame })
        assertTrue(it.reserve(uri))
        assertEquals(uri, it.published(uri, 1, 100, 100) { frame })
    }

    @Test fun onlyOriginalJobAndOutputMayCommitOnce() {
        val batch = saved()
        assertNull(batch.record(Job(), uri, { frame }) { _, _ -> error("wrong job") })
        assertEquals(1, batch.record(job, uri, { frame }) { actual, regions ->
            assertEquals(uri, actual)
            assertEquals(listOf(anchor.copy(ownerDigest = null)), regions)
            1
        })
        assertNull(batch.record(job, uri, { frame }) { _, _ -> error("replay") })
        val another = begin()
        assertTrue(another.receive { frame })
        assertFalse(another.reserve(uri))
    }

    @Test fun newerRequestInvalidatesOlderCallbackAndPublishedResult() {
        val pending = begin()
        val prior = saved()
        val latest = begin()
        assertFalse(pending.receive { frame })
        assertNull(prior.record(job, uri, { frame }) { _, _ -> error("stale") })
        assertTrue(latest.receive { frame })
        assertFalse(latest.receive { frame })
    }

    @Test fun cancellationOrNoticePreventsCommit() {
        val batch = saved()
        job.cancel()
        assertNull(batch.record(job, uri, { frame }) { _, _ -> error("cancelled") })
        val next = gate.begin(Job(), frame) { true }
        gate.changed()
        assertFalse(next.receive { frame })
    }

    @Test fun swappedOutputOrUnknownPublicationNeverCommits() {
        val batch = begin()
        assertTrue(batch.receive { frame })
        assertTrue(batch.reserve(uri))
        assertNull(batch.published("content://mock/2", 1, 100, 100) { frame })
        assertNull(batch.published(uri, 1, 100, 100) { frame })
        val next = begin()
        assertTrue(next.receive { frame })
        assertTrue(next.reserve("content://mock/3"))
        assertNull(next.published("content://mock/3", 0, 100, 100) { frame })
    }

    @Test fun differentOwnerAtRecordIsHeld() {
        val batch = saved()
        val other = frame.copy(anchors = listOf(anchor.copy(ownerDigest = "changed")))
        assertNull(batch.record(job, uri, { other }) { _, _ -> error("changed") })
        assertNull(batch.record(job, uri, { frame }) { _, _ -> error("replay") })
    }

    @Test fun unknownRecordResultIsNotRetried() {
        val batch = saved()
        assertNull(batch.record(job, uri, { frame }) { _, _ -> 0 })
        assertNull(batch.record(job, uri, { frame }) { _, _ -> error("retry") })
    }
}
