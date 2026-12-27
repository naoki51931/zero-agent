package com.zeroagent.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class BackupRoundTripTest {
    private val blank = BackupV1.names.associateWith { "" }

    @Test fun oldExplicitBlanksAreValues() {
        for (screen in listOf(
            blank, mapOf("objective" to "目標"), blank + mapOf("provider" to "Claude", "model" to ""),
            blank + mapOf("provider" to "その他", "model" to "future/example", "lastPlan" to "😀\n/\u0001")
        )) {
            val patch = BackupV1.settings(BackupV1.payload(screen), mapOf("apiKey" to "fiction"))
            assertTrue(patch == screen)
        }
    }

    @Test fun realEncryptionAtFinalSizeLimit() {
        val password = "synthetic-only"
        val overhead = BackupV1.encode(ByteArray(16), ByteArray(12), ByteArray(18)).size - 24
        val maxText = (BackupV1.limit - overhead) / 4 * 3 - 16 - BackupV1.payload(blank).size
        val screen = blank + ("lastPlan" to "x".repeat(maxText))
        val encoded = SettingsBackup.prepare(password, screen)
        assertTrue(encoded.size in (BackupV1.limit - 3)..BackupV1.limit)
        val restored = SettingsBackup.decode(encoded.inputStream(), password, emptyMap())
        assertTrue(restored == screen)
        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackup.prepare(password, blank + ("lastPlan" to "x".repeat(maxText + 1)))
        }
    }

    @Test fun refuseBeforeOpening() {
        var opens = 0
        for (screen in listOf(
            emptyMap(), blank + ("guard" to "x"), blank + ("model" to "openai/example"),
            blank + ("lastPlan" to "\ud800"), blank + ("lastPlan" to "\udc00"),
            blank + ("lastPlan" to "x".repeat(BackupV1.limit + 1)),
            blank + ("lastPlan" to "\u0001".repeat(140000))
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                val bytes = SettingsBackup.prepare("synthetic-only", screen)
                writeSettingsEnvelope(bytes) { opens++; ByteArrayOutputStream() }
            }
        }
        assertEquals(0, opens)
    }

    @Test fun exactBase64Boundary() {
        fun encode(n: Int) = BackupV1.encode(ByteArray(16), ByteArray(12), ByteArray(n) { -1 })
        val overhead = encode(18).size - 24
        val max = (BackupV1.limit - overhead) / 4 * 3
        val encoded = encode(max)
        assertTrue(encoded.size in (BackupV1.limit - 3)..BackupV1.limit)
        assertEquals(max, BackupV1.envelope(encoded).data.size)
        assertThrows(IllegalArgumentException::class.java) { encode(max + 1) }
        var opens = 0
        assertThrows(IllegalArgumentException::class.java) {
            writeSettingsEnvelope(ByteArray(BackupV1.limit + 1)) { opens++; ByteArrayOutputStream() }
        }
        assertEquals(0, opens)
    }

    @Test fun unknownAllowsStopAndReservationsOnlyOutsideBackupKeys() {
        val gate = RestoreGate()
        assertTrue(gate.permitsWrite(blank.keys))
        assertThrows(RestoreUnknown::class.java) { gate.commit(0) { false } }
        for (key in blank.keys) {
            assertFalse(gate.permitsWrite(listOf(key)))
            assertFalse(gate.permitsWrite(listOf("seaartPendingState", key)))
        }
        assertTrue(gate.permitsWrite(listOf("seaartPendingState", "seaartImportReservation")))
    }

    @Test fun blockedBeforeDispatchOrBeforeReturning() {
        for (scenario in listOf("before", "during", "normal")) {
            var blocked = scenario == "before"
            var calls = 0
            val client = OkHttpClient.Builder().withRestoreGuard { blocked }
                .addInterceptor { chain ->
                    calls++
                    blocked = scenario == "during"
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body("{}".toResponseBody()).build()
                }.build()
            val call = client.newCall(Request.Builder().url("https://offline.invalid/").build())
            if (scenario == "normal") call.execute().close()
            else assertThrows(IOException::class.java) { call.execute().close() }
            assertEquals(if (scenario == "before") 0 else 1, calls)
        }
    }
}
