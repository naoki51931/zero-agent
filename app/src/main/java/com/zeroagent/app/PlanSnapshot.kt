package com.zeroagent.app

import android.content.SharedPreferences

internal data class PlanSnapshot(val body: String, val title: String, val draft: String) {
    fun entries() = arrayOf(
        "lastPlan" to body,
        "lastPlanTitle" to title,
        "planFollowupDraft" to draft
    )
    fun applyTo(prefs: SharedPreferences) {
        val edit = prefs.edit()
        entries().forEach { (name, value) -> edit.putString(name, value) }
        edit.apply()
    }
}
