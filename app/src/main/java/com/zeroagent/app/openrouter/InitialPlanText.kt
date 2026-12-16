package com.zeroagent.app.openrouter

import org.json.JSONObject
import org.json.JSONTokener

internal fun initialPlanText(text: String): String {
    require('\u0000' !in text) { "企画応答に不正な制御文字があります" }
    val input = JSONTokener(text)
    val root = input.nextValue() as? JSONObject ?: error("企画応答が不正です")
    // nextClean skips comments on Android. Only JSON whitespace may follow the object.
    while (input.more()) {
        require(input.next() in " \t\r\n") { "企画応答の末尾に余分なデータがあります" }
    }
    val choice = root.getJSONArray("choices").getJSONObject(0)
    require(choice.opt("finish_reason") != "length") { "企画応答が途中で終了しました" }
    // Android getString also converts numbers, booleans and JSON null.
    val content = choice.getJSONObject("message").opt("content")
    require(content is String && content.isNotBlank()) { "企画本文が不正です" }
    return content
}
