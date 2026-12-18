package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerationEvidence as Evidence
import com.zeroagent.app.SeaArtGenerationEvidence.Grid
import com.zeroagent.app.SeaArtGenerationEvidence.Status
import org.junit.Assert.*
import org.junit.Test

class SeaArtImageKeyTest {
    private val url = "https://img.seaart.ai/jobs/ab123456.png"
    private val old = requireNotNull(Evidence.asset(url))
    private val before = requireNotNull(Evidence.baseline(Grid("results", true, listOf(old))))

    private fun checkGrid(label: String, expected: Status, sawBusy: Boolean = true, expired: Boolean = false) {
        val grid = Grid("results", true, listOf(old, Evidence.assetFromLabel(label)))
        val result = Evidence.evaluate(before, "results", grid, sawBusy, false, false, expired, emptySet())
        assertEquals(label, expected, result.status)
        if (expected != Status.NEW_RESULTS) {
            assertTrue(result.assets.isEmpty())
            assertNull(Evidence.uniqueDownloadCandidate(result, grid))
        }
    }

    @Test fun distinctKeysAndExistingSignatureEquivalence() {
        val otherHost = requireNotNull(Evidence.asset(url.replace("img.", "cdn.")))
        val otherImage = url.replace("ab123456", "ab123457")
        assertNotEquals(old.id, otherHost.id)
        assertNotEquals(old.id, requireNotNull(Evidence.asset(otherImage)).id)
        assertEquals(old, Evidence.asset("$url?signature=a"))
        checkGrid("$url?signature=b", Status.WAIT)
        checkGrid(url, Status.WAIT)
        checkGrid(otherImage, Status.NEW_RESULTS)
        checkGrid(otherImage, Status.WAIT, sawBusy = false)
        checkGrid(otherImage, Status.UNKNOWN, sawBusy = false, expired = true)
        assertNull(Evidence.baseline(Grid("results", false, listOf(old))))
        val missing = Grid("results", true, listOf(Evidence.asset(otherImage)))
        assertEquals(Status.WAIT, Evidence.evaluate(before, "results", missing,
            true, false, false, false, emptySet()).status)
    }

    @Test fun untrustedOrUnknownFormsCannotSupplyEvidence() {
        for (value in listOf(url.replace(".ai/", ".ai.invalid/"), url.replace("ab", "%61b"),
            url.replace(".png", ".unknown"), url.replace("jobs", "%ZZ"))) {
            checkGrid(value, Status.WAIT)
        }
    }

    @Test fun encodedOldDirectoryCannotSupplyFreshEvidence() {
        val alias = url.replace("jobs", "%6Aobs")
        assertNull(Evidence.asset(alias))
        checkGrid(alias, Status.WAIT)
        checkGrid(alias, Status.UNKNOWN, expired = true)
        checkGrid("$alias ${url.replace("ab123456", "ab123457")}", Status.WAIT)
        assertEquals(old, Evidence.asset("$url?signature=%6Aobs"))
        assertNotNull(Evidence.asset(url.replace("jobs", "my%20jobs")))
    }

    @Test fun dotSegmentCannotSupplyFreshEvidence() {
        for (path in listOf("jobs/.", "tmp/../jobs", "jobs/%2e", "tmp/%2E%2e/jobs")) {
            checkGrid(url.replace("jobs", path), Status.WAIT)
        }
    }
}
