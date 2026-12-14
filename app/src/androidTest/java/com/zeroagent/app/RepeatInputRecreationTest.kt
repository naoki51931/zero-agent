package com.zeroagent.app

import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class RepeatInputRecreationTest {
    @Test fun recreationThenImportedKeepsDraftsById() {
        ActivityScenario.launch(RepeatInputFixtureActivity::class.java).use { scenario ->
            lateinit var original: RepeatInputFixtureActivity
            scenario.onActivity {
                original = it
                it.field("a").setText("7")
                it.field("b").setText("20")
            }
            scenario.recreate()
            scenario.onActivity {
                assertNotSame(original, it)
                val restored = it.field("a")
                assertEquals("7", restored.text.toString())
                it.imported()
                assertNotSame(restored, it.field("a"))
                assertEquals("7", it.field("a").text.toString())
                assertEquals("20", it.field("b").text.toString())
                assertEquals("1", it.field("new").text.toString())

                it.field("a").setText("9")
                it.field("b").setText("21")
                it.imported()
                assertEquals("9", it.field("a").text.toString())
                assertEquals("1", it.field("b").text.toString())
            }
        }
    }
}
