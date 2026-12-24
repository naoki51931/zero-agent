package com.zeroagent.app

internal object SeaArtLogin {
    val downloads = setOf("awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu")
    val steps = downloads + setOf(
        "awaiting_create", "awaiting_create_navigation", "awaiting_model_menu", "awaiting_model_choice",
        "awaiting_model_choice_review", "awaiting_model_recovery", "awaiting_model_verification",
        "awaiting_editor_return", "awaiting_lora_menu", "awaiting_lora_choice", "awaiting_editor",
        "awaiting_prompt_confirmation", "awaiting_generate"
    )
    val observed = steps + SeaArtAuthGate.WAITING_STATE

    private val loginPath = Regex("(?i)(?:^|/)(?:login|sign-in|signin|register|auth)(?:/|$)")

    fun site(address: String): Boolean {
        val url = address.trim()
        val uri = runCatching { java.net.URI(if ("://" in url) url else "https://$url") }.getOrNull()
            ?: return false
        return uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
            !loginPath.containsMatchIn(uri.path.orEmpty()) &&
            uri.host?.lowercase() in setOf("seaart.ai", "www.seaart.ai")
    }

    // The submission guard is written in the same commit as generation_submission_unknown.
    // Only the importer advances the round, after four saves.
    fun ticket(step: String, get: (String) -> String): String? {
        val run = get("seaartRun")
        val id = get("seaartPendingId")
        val since = get("seaartPendingSince").toLongOrNull()?.takeIf { it > 0 } ?: return null
        val round = get("seaartRepeatCompleted").toIntOrNull() ?: return null
        val total = get("seaartRepeatTotal").toIntOrNull() ?: return null
        val images = get("seaartImagesInRound").toIntOrNull() ?: return null
        if (step !in steps || run.isBlank() || id.isBlank() || total !in 1..20 || round !in 0 until total ||
            images !in 0..3) return null
        val requested = get("seaartRequestedAssetIds").split(',').filter(String::isNotBlank)
        val submitted = get("seaartSubmitted")
        if (step in downloads) {
            if (submitted != "$run:$round" || get("seaartGenerationScope").isBlank() ||
                requested.toSet().size != images || requested.size != images) return null
            val selected = get("seaartSelectedAssetId")
            if (step != "awaiting_download" && (selected.isBlank() || selected in requested)) return null
        } else if (images != 0 || submitted != "$run:${round - 1}" ||
            (round > 0 && (step != "awaiting_generate" || requested.toSet().size != 4))) return null
        val asset = if (step in downloads) get("seaartSelectedAssetId") else ""
        return "$run:$since:$total:$round:$images:$step:$asset:$id"
    }
}
