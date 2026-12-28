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
    private val frame = Frame(4, 0, viewport, listOf(anchor))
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

    @Test fun uncertainOwnerCannotLinkOrHideCollisionsOrFrameChanges() {
        val uncertain = anchor.copy(ownerVerified = false)
        val other = anchor.copy(mediaHash = "b".repeat(64), media = Box(60, 110, 920, 200))
        val mixed = frame.copy(anchors = listOf(uncertain, other))
        assertEquals(listOf(other), associate(mixed, mixed))
        assertEquals(emptyList<Anchor>(), associate(mixed, frame.copy(anchors = listOf(other))))
        for (peer in listOf(other.copy(mediaHash = anchor.mediaHash), other.copy(media = anchor.media))) {
            val collision = mixed.copy(anchors = listOf(uncertain, peer))
            assertEquals(emptyList<Anchor>(), associate(collision, collision))
        }
    }

    @Test fun ownershipEvidenceMustMatchAndIsDiscardedAfterComparison() {
        val first = frame.copy(anchors = listOf(anchor.copy(ownerDigest = "first")))
        val second = frame.copy(anchors = listOf(anchor.copy(ownerDigest = "second")))
        assertEquals(emptyList<Anchor>(), associate(first, second))
        assertEquals(listOf(anchor), associate(first, first))
    }
}
