package com.zeroagent.app

/** Shared by event and timer observations. A generic busy label cannot bind a job. */
internal object SeaArtObservation {
    const val LIMIT_MS = 900_000L
    const val MAX_READS = 1200
    const val STATE = "awaiting_download"

    fun endReason(active: Boolean, started: Long, now: Long, reads: Int,
                  editor: Boolean = true, authentication: Boolean = false): String? = when {
        !active -> "停止"
        authentication -> "認証が必要"
        !editor -> "創作画面を確認できません"
        started < 0 || now < started || now - started >= LIMIT_MS ->
            "観測期限切れまたは時計不明（同一ジョブを識別できず延長不可）"
        reads !in 0 until MAX_READS -> "観測回数上限または記録不明"
        else -> null
    }
}
