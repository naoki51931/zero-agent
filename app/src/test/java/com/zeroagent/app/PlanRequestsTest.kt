package com.zeroagent.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.*

class PlanRequestsTest {
    private class Screen(scope: CoroutineScope) {
        var time = 0L
        val requests = PlanRequests(scope) { time }
        var input = input()
        var waits = 0
        var failures = 0
        var launches = 0
        var body = "old"
        val pending = mutableListOf<Continuation<String>>()
        val prompts = mutableListOf<String>()
        fun input(goal: String = "goal", update: Boolean = false) =
            PlanInput("fake-key", "sample/id", goal, "high", "provider", "mode", "old", "title", " answer ", update)

        fun click() {
            val snapshot = input
            requests.start(snapshot, { snapshot.matches(input) }, { key, model, goal, effort ->
                assertEquals("fake-key", key)
                assertEquals("sample/id", model)
                assertEquals("high", effort)
                prompts.add(goal)
                suspendCoroutine { pending.add(it) }
            }, { waits++ }, { failures++ }, { body = it; launches++ })
        }
    }

    @Test fun simultaneousButtonsReserveBeforeLaunchAndUseOneSnapshot() = runBlocking {
        val ui = Screen(this)
        ui.click()
        ui.click()
        ui.requests.start(ui.input(update = true), { true }, { _, _, _, _ -> error("duplicate") },
            { fail() }, { fail() }, { fail() })
        assertEquals(1, ui.waits)
        yield()
        assertEquals(listOf("goal"), ui.prompts)
        ui.pending.single().resume("企画")
        yield()
        assertEquals("企画", ui.body)
        assertEquals(1, ui.launches)
    }

    @Test fun updatePreservesPromptAndRejectsMissingDraft() = runBlocking {
        val ui = Screen(this)
        ui.input = PlanInput("k","a/b","goal","low","p","m","old","title"," ",true)
        ui.click()
        assertEquals(0, ui.waits)
        ui.input = ui.input(update = true)
        ui.click()
        yield()
        val prompt = ui.prompts.single()
        assertTrue(prompt.contains("old") && prompt.contains("answer"))
        assertFalse(prompt.contains("fake-key"))
        ui.pending.single().resume("更新")
        yield()
        assertEquals("更新", ui.body)
    }

    @Test fun exceptionsAndEmptyContentKeepOldPlan() = runBlocking {
        for (reply in listOf(Result.success("  "), Result.failure(IllegalStateException("fake-key")),
            Result.failure(CancellationException("marker")))) {
            val ui = Screen(this)
            ui.click()
            yield()
            ui.pending.single().resumeWith(reply)
            yield()
            ui.click()
            assertEquals(1, ui.waits)
            assertEquals(1, ui.failures)
            assertEquals("old", ui.body)
            assertEquals(0, ui.launches)
        }
    }

    @Test fun staleInputAndDeadlineDoNotPublish() = runBlocking {
        for (edit in listOf(true,false)) {
            val ui = Screen(this)
            ui.click()
            yield()
            if (edit) ui.input = ui.input("changed") else ui.time = 20_000_000_000L
            ui.pending.single().resume("late")
            yield()
            assertEquals(0, ui.launches)
            assertEquals(1, ui.failures)
        }
    }

    @Test fun cancelledBeforeDispatchDoesNotSend() = runBlocking {
        val ui = Screen(this)
        ui.click()
        assertTrue(ui.requests.cancel())
        yield()
        assertTrue(ui.pending.isEmpty())
    }

    @Test fun cancelledOwnerCannotFinishAfterNewerSuccess() = runBlocking {
        for (old in listOf(Result.success("obsolete"), Result.failure(Exception("marker")))) {
            val ui = Screen(this)
            ui.click()
            yield()
            ui.requests.cancel()
            ui.time += 700_000_000L
            ui.click()
            yield()
            ui.pending[1].resume("new")
            yield()
            ui.pending[0].resumeWith(old)
            yield()
            assertEquals(1, ui.launches)
            assertEquals(0, ui.failures)
            assertEquals("new", ui.body)
        }
    }

    @Test fun noTrailingDataButNoPlanTextSchema() = runBlocking {
        val envelope = """{"model":"sample/id","choices":[{"finish_reason":"stop","message":{"content":"案"}}]}"""
        for (suffix in listOf("", " \n", "junk", "{}", "\u0000")) {
            var calls = 0
            val gateway = OpenRouterActionGateway { _, _ ->
                calls++
                OpenRouterActionGateway.Reply(200, envelope + suffix)
            }
            val result = gateway.complete("fake", "sample/id", JSONArray().put("goal"), JSONObject())
            assertEquals(suffix.isBlank(), result is OpenRouterActionGateway.Outcome.Content)
            assertEquals(1, calls)
        }
    }

    @Test fun failedSaveDoesNotLaunchAndReleasesOwner() = runBlocking {
        val ui = Screen(this)
        ui.requests.start(ui.input, { true }, { _, _, _, _ -> "new" }, {},
            { ui.failures++ }, { error("fake write failure") })
        yield()
        assertEquals(1, ui.failures)
        assertEquals("old", ui.body)
        ui.time = 700_000_000L
        ui.click()
        yield()
        ui.pending.single().resume("next")
        yield()
        assertEquals("next", ui.body)
    }
}
