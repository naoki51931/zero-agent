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

    internal fun saveSeaArtLog(text: String, since: String) {
        prefs.edit().putString("seaartActionLog", text)
            .putString("seaartActionLogSince", since).apply()
    }

    fun put(name: String, value: String) {
        prefs.edit().putString(name, value).apply()
    }
}

/** Resolve encrypted preferences inside the diagnostic failure boundary. */
internal fun seaArtLog(open: () -> LocalSettings): SeaArtActionLog {
    val settings by lazy(open)
    return SeaArtActionLog(
        read = { settings.get("seaartActionLog") to settings.get("seaartActionLogSince") },
        write = { text, since -> settings.saveSeaArtLog(text, since) }
    )
}
