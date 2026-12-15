package com.zeroagent.app

import android.content.SharedPreferences

internal fun SharedPreferences.applyModelSelection(provider: String, model: String) {
    edit()
        .putString("provider", provider)
        .putString("model", model)
        .apply()
}
