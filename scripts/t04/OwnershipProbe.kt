package com.zeroagent.app

import com.zeroagent.app.openrouter.OpenRouterClient
import kotlinx.coroutines.runBlocking

internal class OkHttpOpenRouterActionTransport : OpenRouterActionGateway.Transport {
    override suspend fun send(apiKey: String, payload: String): OpenRouterActionGateway.Reply {
        check(usageJournal.state.value.pending == 1L)
        println("fake-dispatched pending=1")
        Runtime.getRuntime().halt(23)
        error("unreachable")
    }
}

fun main(args: Array<String>) {
    if (args.single() == "kill") {
        runBlocking { OpenRouterClient().createPlan("synthetic","test/model","synthetic") }
        error("expected halt")
    }
    val recovered = usageJournal.state.value
    println("restart pending=${recovered.pending} unknown=${recovered.unknown}")
    val report = UsageReport(UsageStatus.REPORTED,"1 USD")
    val a = UsageJournal()
    val b = UsageJournal()
    fun UsageJournal.begin() = start(UsagePurpose.PLAN)
    fun defect(name: String, bad: Boolean) {
        println("$name=${if (bad) 1 else 0}")
        if (args.single()=="new") check(!bad)
    }
    val foreign = a.begin()
    val local = b.begin()
    val before = b.state.value
    b.finish(foreign, report, "id")
    defect("foreign", b.state.value != before)
    a.finish(foreign, report, "id")
    defect("ownerLost", a.state.value.pending != 0L)
    b.finish(local, UsageReport(UsageStatus.HTTP))
    defect("underflow", b.state.value.pending < 0)
    val done = b.state.value
    b.finish(local, report, "id")
    defect("repeat", done != b.state.value)
    for (reset in listOf(false,true)) {
        val j = UsageJournal(1)
        val late = j.begin()
        if (reset) j.settingsChanged()
        j.finish(j.begin(), report,"current")
        val row = j.state.value.rows.first()
        j.finish(late, report,"current")
        defect("late-reset-$reset", row != j.state.value.rows.first())
        j.finish(j.begin(),report,"overflow")
        defect("capacity-$reset", j.state.value.rows.first().status != UsageStatus.CAPACITY)
    }
    val j = UsageJournal()
    UsageJournal::class.java.getDeclaredField("serial").apply { isAccessible=true }.setLong(j,Long.MAX_VALUE)
    j.finish(j.begin(),report,"x")
    defect("wrap",j.state.value.rows.any { it.number <= 0 })
}
