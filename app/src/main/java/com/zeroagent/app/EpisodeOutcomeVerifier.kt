package com.zeroagent.app

/**
 * Conservative, deterministic evidence classification for a navigation.
 * Screen changes are not goal completion. The AI verifier may confirm a goal
 * only after a same-host, observable page change.
 */
object EpisodeOutcomeVerifier {
    data class Evidence(
        val previousHost: String,
        val currentHost: String,
        val previousUrl: String,
        val currentUrl: String,
        val previousInventory: String,
        val currentInventory: String,
        val currentText: String,
        val goalConfirmed: Boolean
    )
    data class Result(val outcome: String, val reason: String, val stopOnMissingInventory: Boolean = false)

    fun classify(e: Evidence): Result {
        if (e.previousHost.isBlank() || e.previousHost != e.currentHost) {
            return Result("failed", "別ホストへの移動またはホスト不明")
        }
        val changed = e.previousUrl != e.currentUrl || e.previousInventory != e.currentInventory
        if (!changed) return Result("failed", "画面とURLに変化がありません")
        if (e.goalConfirmed && e.currentText.isNotBlank()) {
            // A failed inventory read is blank. An observed empty list is "[]".
            if (e.previousUrl == e.currentUrl &&
                (e.previousInventory.isBlank() || e.currentInventory.isBlank())) {
                return Result("unknown", "画面要素の取得不備で変化を確認できません", stopOnMissingInventory = true)
            }
            return Result("success", "再観測した画面で工程達成を確認")
        }
        return Result("unknown", "画面は変化したが工程達成は未確認")
    }
}
