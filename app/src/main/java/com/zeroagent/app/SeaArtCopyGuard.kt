package com.zeroagent.app

/** PREPARED authorizes no writes. STARTED is durable before even asking SAF to create. */
internal object SeaArtCopyGuard {
    const val VERIFYING = "copy_verification_incomplete"
    const val INTERRUPTED = "copy_interrupted_unknown"
    const val INCOMPLETE = "コピー開始前に元画像の検証が中断しました。照合記録がないため復旧を保留します"
    const val PREPARED = "copy_prepared"
    const val STARTED = "copy_outcome_unknown"
    const val LOCAL = "copy_saved_local"
    const val REQUEST = "download_requested"
    const val UNKNOWN = "作成・書き込み・終了処理・登録の結果が不明です。再コピーせず手動で確認してください"
    const val BEFORE = "コピー開始前に停止しました。元画像・保存先・既存結果を再確認してから復旧できます"
    const val CONFLICT = "元画像・保存先・依頼の一致または既存保存がないことを確認できないため保留しました"

    fun fingerprint(fields: List<String>, bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        for (part in fields) digest.update("${part.length}:$part".toByteArray())
        return java.util.Base64.getEncoder().encodeToString(digest.digest(bytes))
    }

    fun collision(name: String, prefix: String, output: String, recorded: Boolean) =
        name.equals(output, true) || (name.startsWith(prefix, true) && !recorded)

    fun allowed(state: String, reservation: String, proof: String, choice: String?): Boolean =
        reservation.isEmpty() && when (state) {
            REQUEST -> choice == null && proof.isEmpty()
            PREPARED -> proof.isNotBlank() && choice == proof
            else -> false
        }

    fun next(images: Int, completed: Int, total: Int, recovery: Boolean) = when {
        images == 4 && completed + 1 == total -> "x_post_review_pending"
        recovery -> LOCAL
        images == 4 -> "awaiting_generate"
        else -> "awaiting_download"
    }

    // Called under the importer mutex. No rollback across the create boundary.
    fun run(proof: String, inspect: () -> String?, reserve: () -> Boolean,
            copyAndVerify: () -> Boolean, publish: () -> Boolean): String {
        if (proof.isBlank() || inspect() != proof) return PREPARED
        if (!reserve() || !copyAndVerify() || !publish()) return STARTED
        return "saved"
    }
}
