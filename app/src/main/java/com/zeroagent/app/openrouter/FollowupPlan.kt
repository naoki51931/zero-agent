package com.zeroagent.app.openrouter

import org.json.JSONObject
import org.json.JSONTokener

internal fun readFollowupPlan(text: String): String {
    val input = JSONTokener(text)
    val root = input.nextValue() as? JSONObject ?: error("更新版企画の応答が不正です")
    while (input.more()) {
        require(input.next() in " \r\n\t") { "更新版企画の応答末尾が不正です" }
    }
    require(root.isNull("error")) { "更新版企画の応答にエラーがあります" }
    val choice = root.getJSONArray("choices").getJSONObject(0)
    require(choice.isNull("error")) { "更新版企画の候補にエラーがあります" }
    require(choice.isNull("finish_reason") || choice.opt("finish_reason") == "stop") {
        "更新版企画の完了を確認できませんでした"
    }
    val content = choice.getJSONObject("message").opt("content")
    require(content is String && content.isNotBlank()) { "更新版企画の本文が不正です" }
    return content
}
