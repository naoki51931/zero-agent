package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtLoginTest {
    private val data = mutableMapOf(
        "seaartPendingId" to "draft", "seaartPendingSince" to "1000", "seaartRun" to "session",
        "seaartSubmitted" to "session:-1", "seaartRepeatTotal" to "2",
        "seaartRepeatCompleted" to "0", "seaartImagesInRound" to "0"
    )
    private fun ticket(step: String) = SeaArtLogin.ticket(step) { data[it].orEmpty() }

    @Test fun waitingIsObservedButCannotBeRestoredAsAStep() {
        assertTrue(SeaArtAuthGate.WAITING_STATE in SeaArtLogin.observed)
        for (step in listOf("", SeaArtAuthGate.WAITING_STATE, "generation_submission_unknown",
                "generation_result_unknown", "download_result_unknown", "download_intent_unknown", "download_requested")) {
            assertNull(ticket(step))
        }
    }

    @Test fun requireChromeAddressWithExactHost() {
        assertTrue(SeaArtLogin.site("https://www.seaart.ai/ja/create/image"))
        assertTrue(SeaArtLogin.site("seaart.ai"))
        for (address in listOf("", "http://seaart.ai", "seaart.ai/login", "seaart.ai.invalid",
                "https://seaart.ai@invalid.test", "https://invalid.test/seaart.ai")) {
            assertFalse(address, SeaArtLogin.site(address))
        }
    }

    @Test fun loginWinsOverProfile() {
        for (login in listOf("ログイン", "Sign in", "Log in")) {
            val nodes = sequenceOf("My profile", login).map { SeaArtAuthGate.VisibleNode(it) }
            assertEquals(SeaArtAuthGate.Decision.Wait,
                SeaArtAuthGate.evaluate(SeaArtAuthGate.WAITING_STATE, "awaiting_editor", nodes))
        }
    }

    @Test fun sameDraftRestartOrChangedStepInvalidatesTicket() {
        val original = requireNotNull(ticket("awaiting_editor"))
        assertNotEquals(original, ticket("awaiting_create"))
        data["seaartPendingSince"] = "1001"
        assertNotEquals(original, ticket("awaiting_editor"))
        data["seaartPendingSince"] = "1000"
        data["seaartPendingId"] = "other"
        assertNotEquals(original, ticket("awaiting_editor"))
        data["seaartRun"] = "new"
        assertNull(ticket("awaiting_editor"))
    }

    @Test fun noGenerationWithoutPositivePreDispatchRecord() {
        assertNotNull(ticket("awaiting_generate"))
        data.remove("seaartSubmitted")
        assertNull(ticket("awaiting_generate"))
        data["seaartSubmitted"] = "session:0"
        assertNull(ticket("awaiting_generate"))
        assertNull(ticket("awaiting_create"))
        data["seaartRepeatCompleted"] = "1"
        assertNull(ticket("awaiting_generate"))
        data["seaartRequestedAssetIds"] = "a,b,c,d"
        assertNotNull(ticket("awaiting_generate"))
    }

    @Test fun requireDownloadEvidenceAndNeverRepeatRequestedAsset() {
        assertNull(ticket("awaiting_download"))
        data["seaartSubmitted"] = "session:0"
        data["seaartGenerationScope"] = "grid"
        assertNotNull(ticket("awaiting_download"))
        data["seaartSelectedAssetId"] = "a"
        assertNotNull(ticket("awaiting_download_detail"))
        data["seaartRequestedAssetIds"] = "a"
        assertNull(ticket("awaiting_download"))
        data["seaartImagesInRound"] = "1"
        assertNull(ticket("awaiting_download_detail"))
        data["seaartSelectedAssetId"] = "b"
        assertNotNull(ticket("awaiting_download_detail"))
    }
}
