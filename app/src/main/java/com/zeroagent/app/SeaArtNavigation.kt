package com.zeroagent.app

import java.net.URI

/** Only Chrome's current address, never an in-page detail link, proves navigation. */
internal object SeaArtNavigation {
    enum class Page { EDITOR, DETAIL, SEAART_OTHER, OTHER, UNKNOWN }
    val returnStates = setOf("awaiting_editor_return", "awaiting_model_recovery")
    val detailRecoveryStates = setOf("awaiting_model_menu", "awaiting_model_choice",
        "awaiting_model_verification", "awaiting_lora_menu", "awaiting_lora_choice",
        SeaArtLora.VERIFY, "awaiting_editor", "awaiting_prompt_confirmation", "awaiting_generate")
    const val RETURN_LIMIT_MS = 15_000L

    fun page(address: String?): Page {
        val text = address?.trim().orEmpty()
        if (text.isEmpty()) return Page.UNKNOWN
        val uri = try { URI(if (text.contains("://")) text else "https://$text") }
            catch (_: Exception) { return Page.UNKNOWN }
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443) ||
            uri.host?.lowercase(java.util.Locale.ROOT) !in setOf("seaart.ai", "www.seaart.ai")) return Page.OTHER
        val path = uri.path.orEmpty()
        // Chrome can display just the host when the full address is hidden.
        if (path.isEmpty()) return Page.UNKNOWN
        return when {
            Regex("^/(?:[a-z]{2}/)?create/image/?$").matches(path) -> Page.EDITOR
            Regex("^/(?:[a-z]{2}/)?models/detail(?:/.*)?$").matches(path) -> Page.DETAIL
            else -> Page.SEAART_OTHER
        }
    }

    fun editor(page: Page, landmarks: Boolean): Boolean =
        page == Page.EDITOR || (page == Page.UNKNOWN && landmarks)

    enum class ReturnStep { RESUME, BACK, WAIT, STOP }
    fun recovery(page: Page, editor: Boolean, sentBack: Boolean, elapsed: Long): ReturnStep =
        when {
            elapsed !in 0 until RETURN_LIMIT_MS -> ReturnStep.STOP
            page != Page.DETAIL && editor -> ReturnStep.RESUME
            page == Page.DETAIL && !sentBack -> ReturnStep.BACK
            else -> ReturnStep.WAIT
        }
}
