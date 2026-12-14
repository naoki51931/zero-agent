package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test
import com.zeroagent.app.SeaArtCopyGuard as Guard

class SeaArtCopyGuardTest {
    private val fields = listOf("draft", "asset", "source", "folder", "output", "slot")
    private val proof = Guard.fingerprint(fields, byteArrayOf(1))

    @Test fun restartAndDoublePress() {
        var state = Guard.PREPARED
        var creates = 0
        fun press(choice: String?) {
            if (!Guard.allowed(state, "", proof, choice)) return
            Guard.run(proof, { proof }, { state = Guard.STARTED; true },
                { creates++; true }, { state = Guard.next(1, 0, 1, true); true })
        }
        press(null)
        press("stale")
        assertEquals(0, creates)
        press(proof)
        press(proof)
        assertEquals(1, creates)
        assertEquals(Guard.LOCAL, state)
        assertFalse(Guard.allowed(Guard.REQUEST, "legacy", "", null))
        assertFalse(Guard.allowed(Guard.VERIFYING, "", "", null))
        assertFalse(Guard.allowed(Guard.VERIFYING, "", proof, proof))
        assertFalse(Guard.allowed(Guard.INTERRUPTED, "", proof, proof))
    }

    @Test fun changedEvidenceAndExistingFilesBlockCreation() {
        val changed = fields.indices.map { index ->
            Guard.fingerprint(fields.toMutableList().apply { set(index, "changed") }, byteArrayOf(1))
        } + Guard.fingerprint(fields, byteArrayOf(2)) + null
        changed.forEach { candidate ->
            assertEquals(Guard.PREPARED, Guard.run(proof, { candidate },
                { error("reserved") }, { error("created") }, { error("published") }))
        }
        assertTrue(Guard.collision("post_1", "post_", "post_1", true))
        assertTrue(Guard.collision("post_2", "post_", "post_1", false))
        assertFalse(Guard.collision("post_2", "post_", "post_1", true))
    }

    @Test fun interruptionDuringWriteCloseAndRegistration() {
        for (failure in listOf("reserve", "write", "close", "attach", "publish")) {
            var durable = Guard.PREPARED
            val events = mutableListOf<String>()
            fun step(name: String): Boolean {
                events.add(name)
                return failure != name
            }
            val result = Guard.run(proof, { proof }, {
                step("reserve").also { if (it) durable = Guard.STARTED }
            }, { step("write") && step("close") && step("attach") }, { step("publish") })
            assertEquals(Guard.STARTED, result)
            assertEquals(failure, events.last())
            assertFalse(Guard.allowed(durable, "", proof, null))
            assertEquals(failure == "reserve", Guard.allowed(durable, "", proof, proof))
        }
    }

    @Test fun fourImagesRequiredAndRecoveryNeverDrivesBrowser() {
        for (i in 1..3) assertEquals(Guard.LOCAL, Guard.next(i, 0, 1, true))
        assertEquals(Guard.LOCAL, Guard.next(4, 0, 2, true))
        assertEquals("x_post_review_pending", Guard.next(4, 1, 2, true))
        assertEquals("awaiting_generate", Guard.next(4, 0, 2, false))
    }
}
