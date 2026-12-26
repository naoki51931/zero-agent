package com.zeroagent.app

import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Box
import com.zeroagent.app.XScrollProgress.Page
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XScrollProgressTest {
    private val a = Page(setOf("10001"), emptySet())
    private val b = Page(setOf("10002"), emptySet())
    private val loading = Page(emptySet(), emptySet())

    private fun image(hash: Char, left: Int = 1) = Page(a.posts, setOf(
        Anchor("10001", hash.toString().repeat(64), Box(0, 0, 100, 100), Box(left, 1, 90, 90))
    ))

    private fun replay(origin: Page, vararg readings: Page?): Pair<Page?, Long> = runBlocking {
        val progress = XScrollProgress()
        progress.remember(origin)
        var elapsed = 0L
        val frames = readings.iterator()
        val result = progress.awaitNext(origin, { true }, { elapsed += it }, { frames.next() })
        result to elapsed
    }

    @Test fun waitsThroughOldAndPartialPagesForTwoStableObservations() {
        assertEquals(b to 2800L, replay(a, a, loading, b, b))
        assertEquals(b to 3600L, replay(a, a, a, a, a, b, b))
    }

    @Test fun oneNewObservationAtDeadlineOrInPassingIsInsufficient() {
        assertEquals(null to 3600L, replay(a, a, a, a, a, a, b))
        assertEquals(null to 3600L, replay(a, b, a, a, a, a, a))
    }

    @Test fun missingBaselineCannotEstablishANewPage() {
        assertEquals(null to 0L, replay(loading))
    }

    @Test fun changedPositionOrMissingMediaDoesNotProveProgress() {
        val shifted = image('a', 10)
        assertEquals(null to 3600L, replay(image('a'), shifted, shifted, a, a, shifted, shifted))
        assertEquals(null to 3600L, replay(a, *Array(6) { image('a') }))
    }

    @Test fun stableNewMediumOnAnIdentifiedPostCanAdvance() {
        val next = image('b')
        assertEquals(next to 2400L, replay(image('a'), image('b', 2), next, next))
    }

    @Test fun returningToAPreviousPageDoesNotRepeatIt() = runBlocking {
        val progress = XScrollProgress()
        progress.remember(a)
        progress.remember(b)
        assertNull(progress.awaitNext(b, { true }, {}, { a }))
    }

    @Test fun unsafeReadStopsEvenAfterNewCandidate() {
        assertEquals(null to 1600L, replay(a, null))
        assertEquals(null to 2000L, replay(a, b, null))
    }

    @Test fun stopDuringWaitOrReadDiscardsCandidate() = runBlocking {
        val progress = XScrollProgress()
        progress.remember(a)
        var active = true
        assertNull(progress.awaitNext(a, { active }, { active = false }, { error("read after stop") }))
        active = true
        var reads = 0
        assertNull(progress.awaitNext(a, { active }, {}, {
            if (++reads == 2) active = false
            b
        }))
        assertEquals(2, reads)
    }
}
