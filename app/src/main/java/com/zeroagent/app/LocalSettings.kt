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
    fun stop(settings: LocalSettings, state: String): Boolean {
        if (settings.get("seaartPendingState") != state) return false
        SeaArtHandoff.reset()
        val step = if (state == SeaArtAuthGate.WAITING_STATE) settings.get("seaartResumeState") else state
        val terminal = when {
            step.endsWith("_unknown") -> step
            state == SeaArtAuthGate.WAITING_STATE && settings.get("seaartImportReservation").isNotBlank() ->
                "download_result_unknown"
            state == SeaArtAuthGate.WAITING_STATE && settings.get("seaartImagesInRound", "0") != "0" ->
                "generation_result_unknown"
            step == "download_requested" -> "download_result_unknown"
            step in SeaArtAuthGate.downloads || (state == SeaArtAuthGate.WAITING_STATE && step !in SeaArtAuthGate.active) -> "generation_result_unknown"
            else -> ""
        }
        return settings.putAllDurably(
            "seaartAuthEpoch" to "", "seaartPendingState" to terminal, "seaartResumeState" to "", "seaartResumeSince" to "",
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

/** Main-thread only. A one-shot address observation never authorizes any action. */
internal object SeaArtHandoff {
    data class Wait(val id: String, val since: String, val step: String, val epoch: String, val connection: Any)

    private var connection = Any()
    private var pending: Wait? = null
    private var report: Pair<Wait, Boolean>? = null

    fun reset() {
        connection = Any()
        pending = null
        report = null
    }

    fun snapshot(settings: LocalSettings): Wait? {
        if (settings.get("seaartPendingState") != SeaArtAuthGate.WAITING_STATE) return null
        return Wait(settings.get("seaartPendingId"), settings.get("seaartPendingSince"),
            settings.get("seaartResumeState"), settings.get("seaartAuthEpoch"), connection)
    }

    fun request(settings: LocalSettings, wait: Wait): Boolean {
        if (snapshot(settings) != wait || wait.id.isBlank() || wait.epoch.isBlank() ||
            wait.since != settings.get("seaartResumeSince") || wait.step !in SeaArtAuthGate.active ||
            SeaArtRun.expire(settings, SeaArtAuthGate.WAITING_STATE)) return false
        report = null
        pending = wait
        return true
    }

    fun take(settings: LocalSettings): Wait? {
        val wait = pending ?: return null
        pending = null
        return wait.takeIf { it == snapshot(settings) }
    }

    fun finish(settings: LocalSettings, wait: Wait, candidate: Boolean) {
        if (wait == snapshot(settings) && !SeaArtRun.expire(settings, SeaArtAuthGate.WAITING_STATE))
            report = wait to candidate
    }

    fun result(wait: Wait): Boolean? {
        val observed = report
        val missed = pending == wait
        report = null
        pending = null
        return if (missed) false else observed?.takeIf { it.first == wait }?.second
    }
}
