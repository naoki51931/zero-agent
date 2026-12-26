package com.zeroagent.app

/** Input is limited to a verified Chrome page and excludes field values. */
internal object SeaArtAuthGate {
    const val WAITING_STATE = "awaiting_user_login"
    val downloads = setOf("awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu")
    val active = downloads + setOf(
        "awaiting_create", "awaiting_create_navigation", "awaiting_model_menu", "awaiting_model_choice",
        "awaiting_model_choice_review", "awaiting_model_recovery", "awaiting_model_verification",
        "awaiting_editor_return", "awaiting_lora_menu", "awaiting_lora_choice", "awaiting_editor",
        "awaiting_prompt_confirmation", "awaiting_generate"
    )
    val observed = active + WAITING_STATE
    private val challenge = Regex(
        """(?i)(ログイン|サインイン|認証|パスワード|ワンタイム|確認コード|ロボット|Googleで続行|Googleで続ける|二段階|本人確認|アクセス拒否|セキュリティコード|""" +
            """\b(sign[ -]?in|log[ -]?in|continue with google|otp|captcha|recaptcha|hcaptcha|2fa|mfa|passcode|sign up|invalid credentials|code expired|confirm your email|password|""" +
            """verification|verify|two.factor|one.time|authentication|security code|access denied)\b)"""
    )
    private val signedIn = Regex("(?i)^(ログアウト|Log ?out|Sign out)$")

    data class VisibleNode(val label: String, val isPassword: Boolean = false, val actionable: Boolean = true)

    sealed interface Decision {
        data object Continue : Decision
        data object Wait : Decision
        data class Pause(val resumeState: String) : Decision
        data class Resume(val state: String) : Decision
    }

    fun evaluate(state: String, resumeState: String, nodes: Sequence<VisibleNode>): Decision {
        var authenticated = false
        for (node in nodes) {
            // This exact badge is informational. Mixed text and all other challenges still win.
            if (node.isPassword || (node.label != "認証済みバッジ" && challenge.containsMatchIn(node.label))) {
                return if (state == WAITING_STATE) Decision.Wait else Decision.Pause(state)
            }
            if (node.actionable && signedIn.matches(node.label)) authenticated = true
        }
        if (state != WAITING_STATE) return Decision.Continue
        // No default restart and no direct return to a paid action.
        return if (authenticated && resumeState in active && resumeState != "awaiting_generate")
            Decision.Resume(resumeState) else Decision.Wait
    }
}
