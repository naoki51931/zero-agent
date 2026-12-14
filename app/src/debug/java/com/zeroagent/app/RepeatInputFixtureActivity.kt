package com.zeroagent.app

import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout

/** Synthetic rows only. No importer, settings, storage or start button. */
class RepeatInputFixtureActivity : RepeatInputActivity() {
    private var ids = listOf("a", "b")
    private lateinit var rows: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(rows)
        render()
    }

    override fun renderContent(repeatField: (String) -> EditText) {
        rows.removeAllViews()
        ids.forEach { rows.addView(repeatField(it)) }
    }

    fun field(id: String) = rows.getChildAt(ids.indexOf(id)) as EditText

    fun imported() {
        ids = listOf("b", "new", "a")
        render()
    }
}
