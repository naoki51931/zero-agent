package com.zeroagent.app

// Display only. A late observation must leave the current panel message intact.
internal fun continuousStopMessage(
    currentRun: Boolean,
    succeeded: Boolean,
    changed: Boolean,
    stepsRemaining: Int,
    recoveryAttempts: Int,
    maxRecoveryAttempts: Int
): String? = when {
    !currentRun -> null
    !succeeded -> "操作に失敗したため停止しました"
    stepsRemaining == 0 -> "最大50回の操作を終了しました。目標達成は未確認です"
    !changed && stepsRemaining > 0 && maxRecoveryAttempts > 0 &&
        recoveryAttempts == maxRecoveryAttempts ->
        "復旧回数の上限に達したため停止しました。目標達成は未確認です"
    else -> "連続操作を停止しました。停止理由と目標達成は未確認です"
}
