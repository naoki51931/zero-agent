#!/usr/bin/env bash
# Offline characterization of display expressions only. Run with kotlinc on PATH.
set -euo pipefail
cd "$(dirname "$0")/../app/src/main/java/com/zeroagent/app"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
service=ChromeAssistService.kt

# Compile the actual final when, preserving branch order. No Android service,
# decisions, retries, callbacks or settings are instantiated.
{
    echo 'fun terminal(succeeded: Boolean, changed: Boolean, stepsRemaining: Int): String ='
    sed -n '/message?.text = when {/,/^ *}$/ { s/message?.text = //; p; }' "$service"
    echo 'fun main() {'
    echo '    val completed ='
    sed -n '/BrowserAgent.verifyGoal(/,/return@launch/s/.*message?.text = //p' "$service"
    echo '    val stopped ='
    sed -n '/val stop = Button/,/showXResearchPanel/s/.*message?.text = \("[^"]*"\) + .*/\1 + "未作成"/p' "$service"

    # Separate diagnostic surface. Read literal fixtures only, never run the gate.
    echo '    fun diagnostic(value: String) ='
    sed -n 's/.*label(\("[^"]*"\) + LocalSettings(this).get("seaartLastError".*/\1 + value/p' CharacterDraftActivity.kt
    echo '    val paused = diagnostic('
    sed -n '/is SeaArtAuthGate.Decision.Pause ->/,/return/s/.*put("seaartLastError", \("[^"]*"\)).*/\1/p' SeaArtAndroidFlow.kt
    echo '    )'
    echo '    val unknown = diagnostic('
    sed -n 's/.*put("seaartLastError", \("[^"]*時間切れ[^"]*"\)).*/\1/p' "$service"
    cat <<'KT'
    )
    val limit = terminal(true, false, 12)
    val failed = terminal(false, false, 12)
    val lastChanged = terminal(true, true, 0)
    val lastUnchanged = terminal(true, false, 0)
    listOf(completed, stopped, paused, unknown, limit, failed, lastChanged, lastUnchanged)
        .forEach { println(it) }

    check("目標達成を確認" in completed)
    check("停止しました" in stopped && "上限" !in stopped)
    check("手動でログイン" in paused && "確認できず" in unknown)
    check("復旧" in limit && "上限" in limit && "停止" in limit && "未確認" in limit)
    check("失敗" in failed && "停止" in failed)
    check("最大50回" in lastChanged && "未確認" in lastChanged)
    // Characterize the ambiguity on this baseline, not a desired priority.
    check(lastUnchanged == limit) { "Reassess E07: final-step precedence changed" }
    for (text in listOf(stopped, paused, unknown, limit, failed, lastChanged)) {
        check(listOf("実行中", "完了", "目標達成を確認", "次の画面を確認中", "次の操作を解析")
            .none { it in text }) { text }
    }
}
KT
} > "$tmp/Display.kt"
kotlinc "$tmp/Display.kt" -include-runtime -d "$tmp/display.jar"
java -jar "$tmp/display.jar"
