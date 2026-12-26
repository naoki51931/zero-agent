package com.zeroagent.app

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class UsageJournalTest {
    private val messages = JSONArray().put("private-marker")
    private fun reply(id: String, usage: String = """{"cost":0,"currency":"USD"}""") =
        OpenRouterActionGateway.Reply(200, """{"id":"$id","model":"test/model","usage":$usage,"choices":[{"finish_reason":"stop","message":{"content":"private-marker"}}]}""")

    @Test fun exactAmountsAndIndependentTokens() = runBlocking {
        val j = UsageJournal()
        var n = 0
        suspend fun observe(fields: String): UsageReport {
            val g = OpenRouterActionGateway(j) { _, _ -> reply("private-marker-${++n}", "{$fields}") }
            assertTrue(g.complete("private-marker","test/model",messages) is OpenRouterActionGateway.Outcome.Content)
            assertFalse(j.state.value.toString().contains("private-marker"))
            return j.state.value.rows.first().report
        }
        assertEquals("0.123456789012345678901 USD", observe(""""cost":0.123456789012345678901,"currency":"USD"""").amount)
        assertEquals("0 credits", observe(""""cost":0,"currency":"credits"""").amount)
        val tokens = """"prompt_tokens":1,"completion_tokens":2,"total_tokens":3"""
        assertEquals("入力1・出力2・計3", observe(tokens).tokens)
        assertEquals(UsageStatus.UNIT, observe(""""cost":0,$tokens""").status)
        for (bad in listOf("-0","null","true","1e-25","1e12","1e999999999","\"0\"","[]","{}")) {
            assertNull(observe(""""cost":$bad,"currency":"USD"""").amount)
        }
        for (bad in listOf("-1","null","true","1.0","1000000000000000","\"1\"","0")) {
            assertNull(observe(""""cost":1,"currency":"USD",${tokens.replace(":1",":$bad")}""").amount)
        }
        assertEquals(18L,j.state.value.unknown)
    }

    @Test fun notDispatched() = runBlocking {
        val j = UsageJournal()
        val g = OpenRouterActionGateway(j) { _, _ -> error("unexpected send") }
        g.complete("","test/model",messages)
        launch { cancel(); g.complete("fake","test/model",messages) }.join()
        assertEquals(listOf(UsageStatus.NOT_SENT,UsageStatus.NOT_SENT),j.state.value.rows.map { it.status })
        assertEquals(0L,j.state.value.unknown)
    }

    @Test fun parallelReverseOrderAndCancellation() = runBlocking {
        val j = UsageJournal()
        val waiting = mutableListOf<Continuation<OpenRouterActionGateway.Reply>>()
        val g = OpenRouterActionGateway(j) { _, _ -> suspendCoroutine { waiting.add(it) } }
        fun submit() = launch(PlanUsage(UsagePurpose.UPDATE),start = CoroutineStart.UNDISPATCHED) {
            g.complete("fake","test/model",messages,JSONObject())
        }
        val first = submit()
        val second = submit()
        assertEquals(2L,j.state.value.pending)
        waiting[1].resume(reply("new"))
        second.join()
        val current = j.state.value.rows.first()
        assertEquals(UsagePurpose.UPDATE,current.purpose)
        assertEquals(UsageStatus.REPORTED,current.status)
        waiting[0].resume(reply("old"))
        first.join()
        assertEquals(current,j.state.value.rows.first())
        val cancelled = submit()
        cancelled.cancel()
        waiting[2].resume(reply("late"))
        cancelled.join()
        assertEquals(UsageStatus.CANCELLED,j.state.value.rows.first().status)
        val retired = submit()
        j.settingsChanged()
        waiting[3].resume(reply("previous"))
        retired.join()
        assertTrue(j.state.value.rows.isEmpty())
        assertEquals(2L,j.state.value.unknown)
        assertEquals(0L,j.state.value.pending)
        assertEquals(4,waiting.size)
    }

    @Test fun duplicateAndEviction() {
        val j = UsageJournal(1)
        val report = UsageReport(UsageStatus.REPORTED,"0 USD")
        fun start() = j.start(UsagePurpose.ACTION)
        val first = start()
        j.finish(first,report,"a")
        j.finish(first,report,"a")
        assertEquals(0L,j.state.value.unknown)
        j.finish(start(),report,"a")
        assertTrue(j.state.value.rows.all { it.status == UsageStatus.DUPLICATE })
        repeat(7) { j.finish(start(),report,"b") }
        assertEquals(6,j.state.value.rows.size)
        assertEquals(9L,j.state.value.unknown)
        assertTrue(j.state.value.rows.all { it.status == UsageStatus.CAPACITY })
        j.settingsChanged()
        assertEquals(9L,j.state.value.unknown)
        assertEquals(UsageView(),UsageJournal().state.value)
    }
}
