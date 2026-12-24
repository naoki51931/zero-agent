package com.zeroagent.app

/** Decides whether a verified SeaArt window is usable without performing UI or network actions. */
internal object SeaArtAuthGate {
    const val WAITING_STATE = "awaiting_user_login"
    private const val DEFAULT_RESUME_STATE = "awaiting_create"
    private val signIn = Regex("(?i)^(Log ?in|Sign ?in|Sign up|ログイン|サインイン|Sign in with Google|Continue with Google|Googleでログイン|メールアドレスでログイン)$")
    private val signedIn = Regex("(?i)^(マイページ|プロフィール|ログアウト|My profile|Log out|Sign out)$")

    data class VisibleNode(val label: String, val isPassword: Boolean = false)

    sealed interface Decision {
        data object Continue : Decision
        data object Wait : Decision
        data class Pause(val resumeState: String) : Decision
        data class Resume(val state: String) : Decision
    }

    fun evaluate(state: String, resumeState: String, nodes: Sequence<VisibleNode>): Decision {
        var authenticated = false
        for (node in nodes) {
            // A sign-in form wins even when a profile marker is visible elsewhere.
            if (node.isPassword || signIn.matches(node.label)) {
                return if (state == WAITING_STATE) Decision.Wait else Decision.Pause(state)
            }
            if (state == WAITING_STATE && signedIn.matches(node.label)) authenticated = true
        }
        if (state != WAITING_STATE) return Decision.Continue
        return if (authenticated) Decision.Resume(resumeState.ifBlank { DEFAULT_RESUME_STATE }) else Decision.Wait
    }
}
