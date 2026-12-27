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
        val result = progress.awaitNext(origin, { true }, { elapsed += it }, { frames.next() }, { elapsed })
        result to elapsed
    }

    @Test fun waitsThroughOldAndPartialPagesForTwoStableObservations() {
        assertEquals(b to 2800L, replay(a, a, loading, b, b))
        assertEquals(b to 3550L, replay(a, a, a, a, a, b, b))
    }

    @Test fun oneNewObservationAtDeadlineOrInPassingIsInsufficient() {
        assertEquals(null to 3550L, replay(a, a, a, a, a, a, b, a))
        assertEquals(null to 3350L, replay(a, b, a, a, a, a, a))
    }

    @Test fun missingBaselineCannotEstablishANewPage() {
        assertEquals(null to 0L, replay(loading))
    }

    @Test fun changedPositionOrMissingMediaDoesNotProveProgress() {
        val shifted = image('a', 10)
        assertEquals(null to 3350L, replay(image('a'), shifted, shifted, a, a, shifted, shifted))
        assertEquals(null to 3350L, replay(a, *Array(6) { image('a') }))
    }

    @Test fun stableNewMediumOnAnIdentifiedPostCanAdvance() {
        val next = image('b')
        assertEquals(next to 2400L, replay(image('a'), image('b', 2), next, next))
    }

    @Test fun returningToAPreviousPageDoesNotRepeatIt() = runBlocking {
        val progress = XScrollProgress()
        progress.remember(a)
        progress.remember(b)
        var elapsed = 0L
        assertNull(progress.awaitNext(b, { true }, { elapsed += it }, { a }, { elapsed }))
    }

    @Test fun unsafeReadStopsEvenAfterNewCandidate() {
        assertEquals(null to 1600L, replay(a, null))
        assertEquals(null to 2000L, replay(a, b, null))
    }

    @Test fun stopDuringWaitOrReadDiscardsCandidate() = runBlocking {
        val progress = XScrollProgress()
        progress.remember(a)
        var elapsed = 0L
        var active = true
        assertNull(progress.awaitNext(a, { active }, { active = false }, { error("read after stop") }, { elapsed }))
        active = true
        var reads = 0
        assertNull(progress.awaitNext(a, { active }, { elapsed += it }, {
            if (++reads == 2) active = false
            b
        }, { elapsed }))
        assertEquals(2, reads)
    }

    @Test fun reserveOneConfirmationOnlyForALateCandidate() = runBlocking {
        for (arrival in listOf(3200L, 3300L, 3349L, 3350L, 3351L, 3599L, 3600L, 3601L)) {
            var time = 0L
            val reads = mutableListOf<Long>()
            val progress = XScrollProgress().apply { remember(a) }
            val result = progress.awaitNext(a, { true }, { time += it }, {
                reads.add(time)
                if (time >= arrival) b else a
            }, { time })
            assertEquals(if (arrival <= 3350L) b else null, result)
            assertEquals(if (arrival in 3201L..3350L) 7 else 6, reads.size)
            assertEquals(if (arrival <= 3350L) 3550L else 3350L, time)
        }
    }

    @Test fun clockAnomaliesOrLateReadCannotAuthorizeAnotherCapture() = runBlocking {
        for (fault in listOf("early", "reverse", "huge", "read", "nearOverflow")) {
            var time = if (fault == "nearOverflow") Long.MAX_VALUE - 200 else 0L
            var reads = 0
            val progress = XScrollProgress().apply { remember(a) }
            assertNull(progress.awaitNext(a, { true }, { wait ->
                time = when (fault) {
                    "early" -> time
                    "reverse" -> if (reads == 1) time - 1 else time + wait
                    "huge" -> Long.MAX_VALUE
                    else -> time + wait
                }
            }, {
                if (++reads == 2 && fault == "read") time = 3601L
                b
            }, { time }))
            assertEquals(when (fault) { "read" -> 2; "reverse" -> 1; else -> 0 }, reads)
        }
    }

    @Test fun cancellationOrLossOnSeventhReadDiscardsLateCandidate() = runBlocking {
        for (stop in listOf(true, false)) {
            val progress = XScrollProgress().apply { remember(a) }
            var time = 0L
            var reads = 0
            assertNull(progress.awaitNext(a, { !stop || time < 3500L }, { time += it }, {
                when (++reads) { 6 -> b; 7 -> null; else -> a }
            }, { time }))
            assertEquals(if (stop) 6 else 7, reads)
        }
    }

    @Test fun mediaOnlyProgressMustSurviveCapture() {
        val next = image('b')
        assertEquals(true, next.matchesCapture(next, mediaOnly = true))
        assertEquals(false, next.matchesCapture(image('a'), mediaOnly = true))
        assertEquals(false, next.matchesCapture(next.copy(rotation = 1), mediaOnly = false))
    }

    @Test fun finalReadCostCountsAgainstTheDeadline() = runBlocking {
        for (cost in listOf(49L, 50L, 51L)) {
            val progress = XScrollProgress().apply { remember(a) }
            var time = 0L
            val result = progress.awaitNext(a, { true }, { time += it }, {
                if (time == 3550L) time += cost
                if (time >= 3300L) b else a
            }, { time })
            assertEquals(if (cost <= 50L) b else null, result)
            assertEquals(3550L + cost, time)
        }
    }

    @Test fun conflictingBodyOrRotationStopsBeforeConfirmation() {
        val first = b.copy(cards = mapOf("10002" to ("url" to "body")))
        val different = b.copy(cards = mapOf("10002" to ("url" to "other")))
        assertEquals(null to 2000L, replay(a, first, different))
        assertEquals(null to 1600L, replay(a, b.copy(rotation = 1)))
        assertEquals(null to 1600L, replay(first, different))
    }
}
