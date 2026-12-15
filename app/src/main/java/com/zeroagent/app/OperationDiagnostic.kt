package com.zeroagent.app

// Neither dispatch nor a changed screen verifies the goal. Keep these labels diagnostic only.
internal fun operationDiagnostic(accepted: Boolean, changed: Boolean): String = when {
    !accepted -> "failed"
    changed -> "screen_changed"
    else -> "no_change"
}
