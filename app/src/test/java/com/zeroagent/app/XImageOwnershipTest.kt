package com.zeroagent.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XImageOwnershipTest {
    private val prefix = "com.twitter.android:id/"

    @Test fun onlyAnEmptyStructuralWrapperCanCarryTheCardScope() {
        fun allows(id: String, type: String = "View", clickable: Boolean = false, body: String = "") =
            XPostRecordEvidence.transparentLayout(id, type, clickable, body, "")
        assertTrue(allows(prefix + "layout"))
        assertFalse(allows(prefix + "layout", "article"))
        assertFalse(allows(prefix + "layout", clickable = true))
        assertFalse(allows(prefix + "layout", body = "caption"))
        for (id in listOf("tweet", "tweet_card", "tweet_root", "tweet_container", "article", "reply", "future")) {
            assertFalse(allows(prefix + id))
        }
        assertFalse(allows("foreign:id/layout"))
        assertFalse(allows(""))
    }

    @Test fun unknownImageRolesCannotSupplyOwnership() {
        assertTrue(XPostRecordEvidence.mediaLeaf("", "android.widget.ImageView", 0))
        assertFalse(XPostRecordEvidence.mediaLeaf("", "NotAnImageCard", 0))
        assertFalse(XPostRecordEvidence.mediaLeaf(prefix + "profile_image", "ImageView", 0))
        assertFalse(XPostRecordEvidence.mediaLeaf("", "ImageView", 1))
    }

    @Test fun focusedInputWithoutReadableHintStillBlocksResults() {
        val nodes = listOf(
            XSearchEvidence.Node(editable = true, focused = true),
            XSearchEvidence.Node(resourceId = prefix + "search_results_header", text = "Search results for test")
        )
        assertTrue(XSearchEvidence.destination(nodes, "test") == XSearchEvidence.Destination.UNCONFIRMED)
    }
}
