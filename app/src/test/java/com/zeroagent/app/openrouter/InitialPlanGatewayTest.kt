package com.zeroagent.app.openrouter

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class InitialPlanGatewayTest {
    @Test fun returnsOriginalPlan() = checkDelegation(null)

    @Test fun propagatesFailure() = checkDelegation(IllegalStateException("fake failure"))

    @Test fun propagatesCancellation() = checkDelegation(CancellationException("cancelled"))

    private fun checkDelegation(error: Exception?) = runBlocking {
        val calls = mutableListOf<List<String>>()
        val plan = "  企画\n"
        val gateway = InitialPlanGateway { key, model, objective, effort ->
            calls.add(listOf(key, model, objective, effort))
            if (error != null) throw error
            plan
        }

        assertEquals(0, calls.size)
        val result = runCatching { gateway.createPlan(" fake ", "test-model", " 目的\n", "low") }

        assertEquals(listOf(listOf(" fake ", "test-model", " 目的\n", "low")), calls)
        if (error == null) assertSame(plan, result.getOrThrow())
        else assertSame(error, result.exceptionOrNull())
    }
}
