package com.zeroagent.app

import kotlinx.coroutines.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class NavigationEpisodeTest {
    @Test fun postNavigationAndNextPrompt() = runBlocking {
        val dir = createTempDirectory().toFile()
        try {
            for ((scenario, expected) in mapOf(
                "confirmed" to "success", "unchanged" to "failed", "unknown" to "unknown",
                "stopped" to null, "cancelled" to null, "lateUrl" to "unknown",
                "changedText" to "unknown", "manualApproval" to "unknown", "alreadyStale" to "unknown"
            )) {
                val file = File(dir, scenario)
                val memory = EpisodeMemory(file)
                val host = "fixture.invalid"
                memory.record("other.invalid", "other", "legacy", "", "", "success")
                val old = memory.list().single()
                var url = "/b"
                var text = "done"
                var revision = if (scenario == "alreadyStale") 1 else 0
                var running = true
                var calls = 0
                if (scenario == "unchanged") url = "/a"
                val evidence = EpisodeOutcomeVerifier.Evidence(host, host, "/a",
                    if (scenario == "unchanged") "/a" else url, "[]", "[]", text, false)
                val job = launch {
                    val result = NavigationEpisode(evidence, "fixture", "/b", "/a", evidence.currentUrl)
                        .finish(memory, { running }, { url == evidence.currentUrl && revision == 0 }, {
                            calls++
                            yield()
                            when (scenario) {
                                "lateUrl" -> url = "/login"
                                "changedText" -> text = "pending"
                                "manualApproval" -> revision++
                                "stopped" -> running = false
                                "cancelled" -> cancel()
                            }
                            scenario != "unknown"
                        }, { text })
                    val continuing = scenario in listOf("confirmed", "unchanged", "unknown")
                    assertEquals(scenario, if (continuing) expected else null, result?.outcome)
                }
                job.join()
                assertEquals(scenario, scenario == "cancelled", job.isCancelled)
                assertEquals(scenario, if (scenario in listOf("unchanged", "alreadyStale")) 0 else 1, calls)
                val reopened = EpisodeMemory(file)
                assertTrue(old in reopened.list())
                val added = reopened.list() - old
                assertEquals(scenario, listOfNotNull(expected), added.map { it.outcome })
                val hints = reopened.navigationHints(host, "fixture").take(400)
                assertFalse(hints.contains("legacy"))
                assertEquals(scenario, if (expected == "success") 1 else 0,
                    Regex("navigate:/b=success").findAll(hints).count())
                if (expected != null) {
                    assertTrue(hints.contains("navigate:/b=$expected("))
                    assertEquals(setOf("id","time","host","goal","action","before","after","outcome","reason"),
                        JSONArray(file.readText()).getJSONObject(1).keys().asSequence().toSet())
                } else assertEquals("", hints)
            }
        } finally {
            dir.deleteRecursively()
        }
        Unit
    }
}
