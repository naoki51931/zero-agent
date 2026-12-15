package com.zeroagent.app

import android.util.Base64
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val password = UUID.randomUUID().toString()
    private val original = mapOf("objective" to "before", "model" to "keep", "planFollowupDraft" to "saved")

    // Independent v1 writer so the compatibility check does not track future export changes.
    private fun legacy(draft: Any = "after"): JSONObject {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val spec = PBEKeySpec(password.toCharArray(), salt, 210_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
        spec.clearPassword()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.encoded, "AES"), GCMParameterSpec(128, iv))
        val fields = JSONObject().put("objective", "updated").put("planFollowupDraft", draft)
        fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return JSONObject().put("format", "zero-agent-settings-v1")
            .put("kdf", "PBKDF2WithHmacSHA256").put("iterations", 210_000)
            .put("salt", encode(salt)).put("iv", encode(iv))
            .put("data", encode(cipher.doFinal(fields.toString().toByteArray())))
    }

    private fun rejected(input: String, attempt: String = password) {
        val settings = original.toMutableMap()
        var writes = 0
        val result = runCatching {
            SettingsBackup.restoreValues(input.toByteArray(), attempt) { name, value ->
                writes++
                settings[name] = value
            }
        }
        assertTrue(writes == 0 && settings == original)
        assertTrue(result.isFailure)
    }

    @Test fun wrongPasswordAndDamageDoNotWrite() {
        val file = legacy()
        rejected(file.toString(), password + "x")
        rejected("{")
        val data = Base64.decode(file.getString("data"), Base64.DEFAULT)
        data[0] = (data[0].toInt() xor 1).toByte()
        rejected(file.put("data", Base64.encodeToString(data, Base64.NO_WRAP)).toString())
    }

    @Test fun unsupportedMetadataDoesNotWrite() {
        val file = legacy().toString()
        rejected(JSONObject(file).put("format", "unknown").toString())
        rejected(JSONObject(file).put("iterations", 1).toString())
        rejected(JSONObject(file).put("kdf", "unknown").toString())
    }

    @Test fun invalidLastFieldDoesNotWriteEarlierField() {
        rejected(legacy(JSONObject.NULL).toString())
        rejected(legacy(42).toString())
    }

    @Test fun validV1PreservesOmittedFields() = verifyV1(legacy())

    @Test fun omittedKdfRemainsCompatible() = verifyV1(legacy().apply { remove("kdf") })

    private fun verifyV1(file: JSONObject) {
        val settings = original.toMutableMap()

        SettingsBackup.restoreValues(file.toString().toByteArray(), password) { name, value ->
            settings[name] = value
        }
        assertTrue(settings == original + mapOf("objective" to "updated", "planFollowupDraft" to "after"))
    }
}
