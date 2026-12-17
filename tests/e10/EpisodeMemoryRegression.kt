package com.zeroagent.app

import android.content.Context
import java.io.File
import kotlin.io.path.createTempDirectory
import org.json.JSONArray

fun main() {
    val dir = createTempDirectory("e10-").toFile()
    try {
        val context = Context(dir)
        val file = File(dir, "agent_episodes.json")
        fun record(outcome: String) {
            EpisodeMemory(context).record(
                "example.invalid", "goal", "step", "before", "after", outcome, "audit-$outcome"
            )
        }

        record("success")
        val success = EpisodeMemory(context).list().single()
        check(success.outcome == "success")
        record("failed")
        val beforeCancel = file.readBytes()
        val cancellation = runCatching { record("cancelled") }.exceptionOrNull()
        check(cancellation is IllegalArgumentException)
        check(file.readBytes().contentEquals(beforeCancel))
        record("unknown")

        val stored = JSONArray(file.readText())
        check(stored.length() == 3)
        listOf("success", "failed", "unknown").forEachIndexed { index, outcome ->
            val row = stored.getJSONObject(index)
            check(row.getString("outcome") == outcome)
            check(row.getString("reason") == "audit-$outcome")
        }
        val episodes = EpisodeMemory(context).list()
        check(episodes.single { it.outcome == "success" } == success)
        check(episodes.single { it.outcome == "failed" }.reason == "audit-failed")
        check(episodes.single { it.outcome == "unknown" }.reason == "audit-unknown")
        println("PASS success, failed, cancelled (rejected), unknown")
    } finally {
        dir.deleteRecursively()
    }
}
