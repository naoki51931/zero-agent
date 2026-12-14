package com.zeroagent.app

import android.app.Activity
import android.text.InputType
import android.widget.EditText

/** The same field construction and recreation path is used by the offline debug fixture. */
abstract class RepeatInputActivity : Activity() {
    private val repeatInputs = mutableMapOf<String, EditText>()

    private fun snapshot() = RepeatDrafts(repeatInputs.mapValues { it.value.text.toString() })

    final override fun onRetainNonConfigurationInstance(): Any = snapshot()

    private var firstRender = true

    protected fun render() {
        // A delayed import must see edits made since recreation, not the original snapshot.
        val drafts = if (firstRender) {
            lastNonConfigurationInstance as? RepeatDrafts ?: RepeatDrafts()
        } else {
            snapshot()
        }
        firstRender = false
        repeatInputs.clear()
        renderContent { draftId ->
            EditText(this).apply {
                hint = "生成回数（1〜20）"
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(drafts.initialText(draftId))
                repeatInputs[draftId] = this
            }
        }
    }

    protected abstract fun renderContent(repeatField: (String) -> EditText)
}
