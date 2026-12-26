package com.zeroagent.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnceSearchTest {
    private val context = SearchContext(1, 2, 3, "架空アプリ", "欄A", true)
    private val shown = SearchDisplay(context, "fill", "0", "検索", "架空豆")
    private fun ready(manual: Boolean = false, value: String = shown.value): OnceSearch =
        OnceSearch(context, manual).also {
            assertTrue(it.confirmSearch(context, value, true))
            assertTrue(it.publish(shown.copy(value = value)))
        }

    @Test fun exactOnce() {
        for (value in listOf(" 架空豆 ", "Blue Bean", "豆".repeat(300))) {
            val gate = ready(value = value)
            val proposal = shown.copy(value = value)
            assertTrue(gate.consume(proposal, true, true))
            assertFalse(gate.consume(proposal, true, true))
        }
    }

    @Test fun noImplicitOrRepeatedGrant() {
        val gate = OnceSearch(context, false)
        assertFalse(gate.publish(shown))
        assertFalse(gate.confirmSearch(context, shown.value, true))
        val twice = OnceSearch(context, false)
        assertTrue(twice.confirmSearch(context, shown.value, true))
        assertFalse(twice.confirmSearch(context, shown.value, true))
        assertFalse(twice.publish(shown))
    }

    @Test fun invalidForm() {
        for (value in listOf("", "  ", "豆".repeat(301)))
            assertFalse(OnceSearch(context, false).confirmSearch(context, value, true))
        assertFalse(OnceSearch(context, false).confirmSearch(context, "豆", false))
        for (c in listOf(context.copy(searchConfirmed = false), context.copy(field = ""), context.copy(app = "")))
            assertFalse(OnceSearch(c, true).confirmSearch(c, "豆", true))
    }

    @Test fun noTransform() {
        for ((typed, offered) in listOf(" 豆 " to "豆", "Ａ" to "A", "Beans" to "beans",
            "豆" to "豆花", "豆 花" to "花", "が" to "か\u3099")) {
            val gate = OnceSearch(context, false)
            assertTrue(gate.confirmSearch(context, typed, true))
            assertFalse(gate.publish(shown.copy(value = offered)))
        }
    }

    @Test fun changesBurnGrant() {
        for (c in listOf(context.copy(request = 2), context.copy(observation = 3),
            context.copy(revision = 4), context.copy(app = "別アプリ"), context.copy(field = "欄B"),
            context.copy(searchConfirmed = false))) {
            val gate = ready()
            assertFalse(gate.consume(shown.copy(context = c), true, true))
            assertFalse(gate.consume(shown, true, true))
        }
    }

    @Test fun manualBinding() {
        for (changed in listOf(shown.copy(kind = "click"), shown.copy(label = "別欄"),
            shown.copy(selector = "1"), shown.copy(value = "別の豆"))) {
            val gate = OnceSearch(context, true)
            assertTrue(gate.confirmSearch(context, shown.value, true))
            assertTrue(gate.publish(shown))
            assertTrue(gate.press(shown, context))
            assertFalse(gate.consume(changed, false, true))
        }
    }

    @Test fun staleButtonAndWrongMode() {
        assertFalse(ready(true).press(shown, context))
        assertFalse(ready(true).consume(shown, false, true))
        assertFalse(ready(true).consume(shown, true, true))
        assertFalse(ready().consume(shown, false, true))
        assertFalse(ready().consume(shown, true, false))
    }

    @Test fun stopAndLate() {
        val gate = OnceSearch(context, true)
        gate.cancel()
        assertFalse(gate.confirmSearch(context, shown.value, true))
        assertFalse(gate.publish(shown))
        assertFalse(gate.press(shown, context))
        assertFalse(gate.consume(shown, false, true))
    }

    @Test fun manualSuccessAndDoubleTap() {
        val gate = OnceSearch(context, true)
        assertTrue(gate.confirmSearch(context, shown.value, true))
        assertTrue(gate.publish(shown))
        assertTrue(gate.press(shown, context))
        assertTrue(gate.consume(shown, false, true))
        assertFalse(gate.press(shown, context))
        assertFalse(gate.consume(shown, false, true))
    }

    @Test fun ordinaryClick() {
        val click = shown.copy(kind = "click", value = "")
        for (manual in listOf(true, false)) {
            val gate = OnceSearch(context.copy(searchConfirmed = false), manual)
            val target = click.copy(context = context.copy(searchConfirmed = false))
            assertTrue(gate.publish(target))
            if (manual) assertTrue(gate.press(target, target.context))
            assertTrue(gate.consume(target, !manual, true))
        }
    }
}
