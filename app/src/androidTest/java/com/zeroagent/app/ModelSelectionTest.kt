package com.zeroagent.app

import android.content.Context
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelSelectionTest {
    @Test
    fun notificationsSeeCompleteSelectionEvenWhenClearingModel() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "d02_synthetic_selection"
        instrumentation.runOnMainSync {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            prefs.edit().clear().putString("other", "keep").apply()
            prefs.edit().putString("provider", "A").putString("model", "a1").apply()
            val seen = mutableListOf<Pair<String?, String?>>()
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, _ ->
                seen.add(store.getString("provider", null) to store.getString("model", null))
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            try {
                fun checkSelection(provider: String, model: String) {
                    seen.clear()
                    prefs.applyModelSelection(provider, model)
                    assertEquals(listOf(provider to model), seen.distinct())
                    assertEquals("keep", prefs.getString("other", null))
                }
                checkSelection("B", "")
                checkSelection("B", "b1")
            } finally {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
                context.deleteSharedPreferences(name)
            }
        }
    }
}
