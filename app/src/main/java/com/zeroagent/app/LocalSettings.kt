package com.zeroagent.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Device-local settings. The OpenRouter key is encrypted with Android Keystore. */
class LocalSettings(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "zero_agent_settings",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun get(name: String, fallback: String = ""): String = prefs.getString(name, fallback) ?: fallback

    /** Persist the guard before issuing a non-idempotent external UI action. */
    fun putAllDurably(vararg values: Pair<String, String>): Boolean {
        val edit = prefs.edit()
        values.forEach { (name, value) -> edit.putString(name, value) }
        return edit.commit()
    }

    fun put(name: String, value: String) {
        prefs.edit().putString(name, value).apply()
    }
}

internal object SeaArtRun {
    fun stop(settings: LocalSettings, state: String) {
        val step = if (state == SeaArtAuthGate.WAITING_STATE) settings.get("seaartResumeState") else state
        val terminal = when {
            step.endsWith("_unknown") -> step
            step == "download_requested" -> "download_result_unknown"
            step in SeaArtAuthGate.downloads || (state == SeaArtAuthGate.WAITING_STATE && step !in SeaArtAuthGate.active) -> "generation_result_unknown"
            else -> ""
        }
        settings.putAllDurably(
            "seaartPendingState" to terminal, "seaartResumeState" to "", "seaartResumeSince" to "",
            "seaartLastError" to if (terminal.isEmpty()) "" else "結果を確認できません。自動再送は行いません"
        )
    }

    fun expire(settings: LocalSettings, state: String): Boolean {
        val since = settings.get("seaartPendingSince").toLongOrNull() ?: 0L
        if (since > 0 && System.currentTimeMillis() - since in 0L..900_000L) return false
        stop(settings, state)
        return true
    }
}
