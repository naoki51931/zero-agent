package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupV1Test {
    private class Source(val size: Int, val closeError: Boolean = false) : InputStream() {
        var count = 0
        var closed = false
        override fun read(): Int = error("bulk only")
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (count == size) return -1
            return minOf(len, size - count).also { count += it }
        }
        override fun close() {
            closed = true
            if (closeError) throw IOException()
        }
    }

    @Test fun exactLimitAndEndless() {
        assertEquals(BackupV1.limit, BackupV1.read(Source(BackupV1.limit)).size)
        val input = Source(Int.MAX_VALUE)
        assertThrows(IllegalArgumentException::class.java) { BackupV1.read(input) }
        assertEquals(BackupV1.limit + 1, input.count)
        assertTrue(input.closed)
    }

    @Test fun streamFailures() {
        assertThrows(IOException::class.java) { BackupV1.read(Source(1, true)) }
        val failed = object : InputStream() {
            override fun read() = throw IOException()
        }
        assertThrows(IOException::class.java) { BackupV1.read(failed) }
    }

    private val current = mapOf("lastPlanTitle" to "a", "planFollowupDraft" to "b",
        "model" to "openai/example", "provider" to "OpenAI", "apiKey" to "fiction")

    @Test fun strictPayload() {
        for (body in listOf("{}", """{"objective":null}""", """{"objective":false}""",
            """{"objective":"a","object\u0069ve":"b"}""", """{"objective":"a"}{}""",
            """{"apiKey":1}""", """{"mode":"invalid"}""", """{"reasoning":[]}""",
            """{"lastPlan":"x"}""", """{"provider":"Claude"}""", """{"guard":"x"}""")) {
            assertThrows(Exception::class.java) { BackupV1.settings(body.toByteArray(), current) }
        }
        assertThrows(Exception::class.java) {
            BackupV1.settings("""{"objective":"""".toByteArray() + byteArrayOf(-1, 34, 125), current)
        }
    }

    @Test fun legacyAndCoherentGroups() {
        val patch = BackupV1.settings("""{"objective":"目標"}""".toByteArray(), current)
        assertEquals(setOf("objective"), patch.keys)
        assertEquals(1, BackupV1.settings("""{"lastPlan":"x"}""".toByteArray(), emptyMap()).size)
        val all = """{"lastPlan":"p","lastPlanTitle":"t","planFollowupDraft":"","model":"anthropic/claude-fiction","provider":"Claude","apiKey":"","reasoning":"low","mode":"HUMAN","objective":"o"}"""
        assertEquals(BackupV1.names, BackupV1.settings(all.toByteArray(), current).keys)
    }

    @Test fun staleAndUnknownNeverRetry() {
        for (throws in listOf(false, true)) {
            val gate = RestoreGate()
            var writes = 0
            gate.changed()
            assertThrows(IllegalStateException::class.java) { gate.commit(0) { writes++; true } }
            assertThrows(RestoreUnknown::class.java) {
                gate.commit(1) { writes++; if (throws) throw IOException() else false }
            }
            assertTrue(gate.unknown)
            assertThrows(IllegalStateException::class.java) { gate.commit(gate.revision) { writes++; true } }
            assertEquals(1, writes)
        }
    }

    @Test fun authenticatedLegacyEnvelope() {
        val password = "synthetic-only"
        val salt = ByteArray(16)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 210000, 256))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.encoded, "AES"))
        val data = cipher.doFinal("""{"objective":"a"}""".toByteArray())
        fun encode(b: ByteArray) = Base64.getEncoder().encodeToString(b)
        fun envelope() = """{"format":"zero-agent-settings-v1","kdf":"PBKDF2WithHmacSHA256","iterations":210000,"salt":"${encode(salt)}","iv":"${encode(cipher.iv)}","data":"${encode(data)}"}"""
        val raw = envelope()
        fun decode(s: String, pw: String = password) =
            SettingsBackup.decode(s.byteInputStream(), pw, current)
        assertEquals(1, decode(raw).size)
        assertThrows(Exception::class.java) { decode(raw, "wrong") }
        data[0] = (data[0].toInt() xor 1).toByte()
        for (bad in listOf(envelope(), raw + "x", raw.replace("PBKDF2", "bad"),
            raw.replace("210000", "\"210000\""), raw.replace("210000", "210000.0"),
            raw.replaceFirst("{", "{\"iterations\":210000,"))) {
            assertThrows(Exception::class.java) { decode(bad) }
        }
    }
}
