package com.zeroagent.app

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class PlanSnapshotTest {
    private val published = mutableListOf<Map<String, String>>()
    private var failAt: String? = null

    private inline fun <reified T> fake(crossinline call: (String, Array<out Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            call(method.name, args ?: emptyArray())
        } as T

    private val prefs = fake<SharedPreferences> { method, _ ->
        check(method == "edit")
        val pending = mutableMapOf<String, String>()
        lateinit var editor: SharedPreferences.Editor
        editor = fake { name, args ->
            when (name) {
                "putString" -> {
                    check(args[0] != failAt)
                    pending[args[0] as String] = args[1] as String
                    editor
                }
                "apply" -> published.add(pending.toMap())
                else -> error(name)
            }
        }
        editor
    }

    @Test fun onePublicationWithLegacyKeysAndUnmodifiedValues() {
        val plan = PlanSnapshot("本文\n", " 題名 ", "回答🍎")
        plan.applyTo(prefs)
        val expected = mapOf("lastPlan" to "本文\n", "lastPlanTitle" to " 題名 ", "planFollowupDraft" to "回答🍎")
        assertEquals(listOf(expected), published)
        assertEquals(expected, plan.entries().toMap())
    }

    @Test fun preservesStandaloneDraft() {
        PlanSnapshot("", "", "下書き").applyTo(prefs)
        assertEquals("下書き", published.single()["planFollowupDraft"])
    }

    @Test fun failedStagingNeverPublishesPartialPlan() {
        PlanSnapshot("旧", "旧題", "旧回答").applyTo(prefs)
        failAt = "planFollowupDraft"
        assertThrows(IllegalStateException::class.java) {
            PlanSnapshot("新", "新題", "新回答").applyTo(prefs)
        }
        assertEquals("旧", published.single()["lastPlan"])
    }
}
