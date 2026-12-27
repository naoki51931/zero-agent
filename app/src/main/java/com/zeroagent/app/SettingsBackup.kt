package com.zeroagent.app

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.zeroagent.app.BackupV1.iterations
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Password-protected external backup. The Android document picker controls file location. */
object SettingsBackup {
    fun export(context: Context, uri: Uri, password: String, settings: LocalSettings, screen: Map<String, String> = settings.snapshot()) {
        check(!settings.restoreUnknown)
        val bytes = prepare(password, screen)
        check(!settings.restoreUnknown)
        writeSettingsEnvelope(bytes) { context.contentResolver.openOutputStream(uri, "wt") }
    }

    internal fun prepare(password: String, screen: Map<String, String>): ByteArray {
        require(password.length >= 12) { "バックアップ用パスワードは12文字以上にしてください" }
        val values = BackupV1.payload(screen)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = derive(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return BackupV1.encode(salt, iv, cipher.doFinal(values))
    }

    suspend fun restore(
        context: Context, uri: Uri, password: String, settings: LocalSettings,
        expected: Long = settings.revision(), current: () -> Boolean = { true }
    ): Map<String, String> {
        require(password.isNotEmpty())
        val patch = withContext(Dispatchers.IO) {
            val before = settings.snapshot()
            val input = checkNotNull(context.contentResolver.openInputStream(uri))
            decode(input, password, before)
        }
        // Back on the caller dispatcher. No suspension between UI check, commit and publication.
        check(current())
        settings.restore(expected, patch)
        return patch
    }

    internal fun decode(input: java.io.InputStream, password: String, before: Map<String, String>): Map<String, String> {
        val envelope = BackupV1.envelope(BackupV1.read(input))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, envelope.salt), GCMParameterSpec(128, envelope.iv))
        return BackupV1.settings(cipher.doFinal(envelope.data), before)
    }

    private fun derive(password: String, salt: ByteArray): SecretKeySpec {
        require(password.length <= BackupV1.limit && Charsets.UTF_8.newEncoder().canEncode(password))
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally { spec.clearPassword() }
    }
}
