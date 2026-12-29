package com.zeroagent.app

/** One source of truth for restarting the SeaArt watcher after a quiet page or service reconnect. */
internal object SeaArtObservationPolicy {
    val navigationStates = setOf(
        "awaiting_create", "awaiting_create_navigation", "awaiting_model_menu",
        "awaiting_model_choice", "awaiting_model_choice_review", "awaiting_model_recovery",
        "awaiting_model_verification", "awaiting_editor_return", "awaiting_lora_menu",
        "awaiting_lora_choice", SeaArtLora.VERIFY, "awaiting_editor", "awaiting_prompt_confirmation",
        "awaiting_generate", "awaiting_download", "awaiting_download_detail",
        "awaiting_image_download_menu"
    )
    val resultStates = setOf("awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu")
    fun watches(state: String) = state in navigationStates || state == "download_requested"
    fun expired(since: Long, now: Long) = since <= 0L || now - since > 15 * 60_000L
    fun timeoutState(state: String) = if (state in resultStates) "generation_result_unknown" else ""
    // An editable prompt field takes precedence over a compact, non-editable bar.
    fun shouldOpenComposer(editableCount: Int) = editableCount == 0
    // ACTION_CLICK can report success without setting focus. On the next observation,
    // attempt ACTION_FOCUS and SET_TEXT rather than endlessly clicking the same field.
    fun shouldTapPromptForFocus(focused: Boolean, lastTap: Long, now: Long) =
        !focused && (lastTap <= 0L || now - lastTap > 5000L)
}
