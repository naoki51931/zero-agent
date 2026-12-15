package com.zeroagent.app

import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Box
import com.zeroagent.app.XImageAssociationGuard.Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XImageAssociationGuardTest {
    private val viewport = Box(0, 60, 1000, 1740)
    private val hash = requireNotNull(XImageAssociationGuard.mediaHash("https://pbs.twimg.com/media/Example_123.png?name=small"))
    private val anchor = Anchor("123456789", hash, Box(20, 100, 960, 700), Box(60, 250, 920, 650))
    private val frame = Frame(4, 0, viewport, listOf(anchor), 1000, 1800, 7L)
    private fun associate(after: Frame?, before: Frame? = frame) = XImageAssociationGuard.associate(before, after, 1000, 1800)

    @Test fun sameObservedCardAndRegionMatches() {
        assertEquals(listOf(anchor), associate(frame.copy(anchors = listOf(anchor.copy()))))
    }
    @Test fun rejectsChangedWindowOrientationViewportOrScroll() {
        assertEquals(emptyList<Anchor>(), associate(frame.copy(windowId = 88)))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(rotation = 1)))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(viewport = viewport.copy(top = 63))))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(anchors = listOf(anchor.copy(media = anchor.media.copy(top = 255))))))
    }
    @Test fun missingOrDifferentIdentityNeverLinks() {
        assertEquals(emptyList<Anchor>(), associate(null))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(anchors = listOf(anchor.copy(postId = "99999999")))))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(anchors = emptyList())))
    }
    @Test fun duplicateMediaAndOverlappingRegionsStayUnlinked() {
        val repeated = frame.copy(anchors = listOf(anchor, anchor.copy(postId = "234567891")))
        assertEquals(emptyList<Anchor>(), associate(repeated, repeated))
        val differentHash = requireNotNull(XImageAssociationGuard.mediaHash("https://pbs.twimg.com/media/Another_123"))
        val overlap = frame.copy(anchors = listOf(anchor, anchor.copy(mediaHash = differentHash)))
        assertEquals(emptyList<Anchor>(), associate(overlap, overlap))
    }
    @Test fun clippedOrOutOfFrameImagesDoNotLink() {
        val clipped = frame.copy(anchors = listOf(anchor.copy(media = anchor.media.copy(left = 5))))
        assertEquals(emptyList<Anchor>(), associate(clipped, clipped))
        assertEquals(emptyList<Anchor>(), XImageAssociationGuard.associate(frame, frame, 800, 1000))
    }
    @Test fun acceptsStableMediaIdentityNotTrackingQueriesOrOtherHosts() {
        assertEquals(hash, XImageAssociationGuard.mediaHash("https://pbs.twimg.com/media/Example_123?name=large"))
        assertNull(XImageAssociationGuard.mediaHash("https://pbs.twimg.com.evil.example/media/Example_123"))
        assertNull(XImageAssociationGuard.mediaHash("https://pbs.twimg.com/other/Example_123"))
    }

    @Test fun largerBitmapCannotReuseSmallerDisplayObservation() {
        assertEquals(listOf(anchor), associate(frame))
        assertEquals(emptyList<Anchor>(), XImageAssociationGuard.associate(frame, frame, 1200, 1800))
    }

    @Test fun everyStableRotationMatchesAndEveryTransitionDropsEvenAtSameSize() {
        for (start in 0..3) {
            val before = frame.copy(rotation = start)
            for (end in 0..3) {
                assertEquals(if (start == end) listOf(anchor) else emptyList(),
                    associate(frame.copy(rotation = end), before))
            }
        }
    }

    @Test fun staleOrUnknownDisplayEvidenceCannotLink() {
        val returned = frame.copy(generation = 9L)
        assertEquals(emptyList<Anchor>(), associate(returned))
        assertEquals(listOf(anchor), associate(returned.copy(), returned))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(displayWidth = 1100)))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(displayHeight = 1850)))
        assertEquals(emptyList<Anchor>(), associate(frame.copy(viewport = viewport.copy(bottom = 1700))))
        for (bad in listOf(frame.copy(windowId = -1), frame.copy(rotation = -1),
            frame.copy(rotation = 4), frame.copy(displayWidth = 0), frame.copy(displayHeight = -1),
            frame.copy(generation = -1L))) {
            assertEquals(emptyList<Anchor>(), associate(bad, bad))
        }
    }
}
