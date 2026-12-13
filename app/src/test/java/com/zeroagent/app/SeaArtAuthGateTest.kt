package com.zeroagent.app

import com.zeroagent.app.SeaArtAuthGate.Decision
import com.zeroagent.app.SeaArtAuthGate.VisibleNode
import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtAuthGateTest {
    private val waiting = SeaArtAuthGate.WAITING_STATE

    @Test fun passwordFormPausesAndPreservesStep() {
        assertEquals(Decision.Pause("awaiting_editor"), SeaArtAuthGate.evaluate(
            "awaiting_editor", "", sequenceOf(VisibleNode("", isPassword = true))))
    }

    @Test fun socialLoginMarkerPauses() {
        assertEquals(Decision.Pause("awaiting_create"), SeaArtAuthGate.evaluate(
            "awaiting_create", "", sequenceOf(VisibleNode("Googleでログイン"))))
    }

    @Test fun loginAndProfileTogetherNeverResume() {
        assertEquals(Decision.Wait, SeaArtAuthGate.evaluate(
            waiting, "awaiting_editor", sequenceOf(VisibleNode("My profile"), VisibleNode("Continue with Google"))))
    }

    @Test fun unknownPageDoesNotResume() {
        assertEquals(Decision.Wait, SeaArtAuthGate.evaluate(
            waiting, "awaiting_editor", sequenceOf(VisibleNode("SeaArt"))))
    }

    @Test fun signedInMarkerRestoresSavedStep() {
        assertEquals(Decision.Resume("awaiting_editor"), SeaArtAuthGate.evaluate(
            waiting, "awaiting_editor", sequenceOf(VisibleNode("ログアウト"))))
    }

    @Test fun signedInMarkerUsesSafeDefaultWhenNoStepWasSaved() {
        assertEquals(Decision.Resume("awaiting_create"), SeaArtAuthGate.evaluate(
            waiting, "", sequenceOf(VisibleNode("Sign out"))))
    }

    @Test fun ordinaryEditorKeepsCurrentStep() {
        assertEquals(Decision.Continue, SeaArtAuthGate.evaluate(
            "awaiting_editor", "", sequenceOf(VisibleNode("SeaArt"))))
    }
}
