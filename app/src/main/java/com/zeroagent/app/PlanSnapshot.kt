package com.zeroagent.app

import android.content.SharedPreferences

internal data class PlanSnapshot(val body: String, val title: String, val draft: String) {
    fun entries() = arrayOf(
        "lastPlan" to body,
        "lastPlanTitle" to title,
        "planFollowupDraft" to draft
    )

    fun applyTo(prefs: SharedPreferences, vararg otherSettings: Pair<String, String>) {
        val edit = prefs.edit()
        entries().forEach { (name, value) -> edit.putString(name, value) }
        otherSettings.forEach { (name, value) -> edit.putString(name, value) }
        edit.apply()
    }
}
