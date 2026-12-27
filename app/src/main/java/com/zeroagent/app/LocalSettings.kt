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

    /** One in-memory preference update, with the same asynchronous persistence as put. */
    fun putBatch(vararg values: Pair<String, String>) {
        val edit = prefs.edit()
        values.forEach { (name, value) -> edit.putString(name, value) }
        edit.apply()
    }

    fun put(name: String, value: String) {
        prefs.edit().putString(name, value).apply()
    }
}
