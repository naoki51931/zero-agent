package com.zeroagent.app

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val DRAFT_MODEL_LIMIT = 120
internal const val DRAFT_LORA_LIMIT = 200

internal suspend fun saveDraftSettings(
    model: String,
    lora: String,
    update: (String, String) -> Boolean,
    notify: (String) -> Unit
) {
    val saved = withContext(Dispatchers.IO) {
        try {
            update(model, lora)
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
    notify(when {
        !saved -> "モデル・LoRA設定を保存できませんでした"
        model.length > DRAFT_MODEL_LIMIT || lora.length > DRAFT_LORA_LIMIT -> "文字数上限を超えた部分は保存されませんでした"
        else -> "モデル・LoRA設定を保存しました"
    })
}
