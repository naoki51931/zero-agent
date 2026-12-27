package com.zeroagent.app

import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Files

// Same public operations on each revision. Only synthetic files under this temp directory.
fun storageProbe() {
    val dir = Files.createTempDirectory("x07-store").toFile()
    try {
        val file = dir.resolve("popular_x_posts.json")
        val store = PopularPostMemory(android.content.Context(dir))
        fun record(id: String = "22222", name: String = "mock", likes: Int = 2) =
            requireNotNull(XPostRecordEvidence.fromCard("com.twitter.android:id/tweet", "本文",
                "https://x.com/$name/status/$id\n$likes likes"))
        fun row(id: String = "11111", url: String = "https://x.com/mock/status/$id") =
            JSONObject().put("id", id).put("url", url).put("text", "本文")
                .put("author", "mock").put("likes", 2).put("collectedAt", 10)
        val bad = listOf("user@x.com/mock", "x.com:81/mock", "x.com/sub/mock", "x.com/%6dock", "x.com/other")
        var links = 0
        var writes = 0
        var holds = 0
        val cases = bad.map { "[${row(url = "https://$it/status/11111")}]" } + listOf(
            "[${row()},", "{\"version\":2}", "[${row()},null]", "[${row().put("future", true)}]",
            "[${row()},${row()}]", "[${row().put("likes", "2")}]", "[${row()}] trailing"
        )
        cases.forEachIndexed { index, data ->
            file.writeText(data)
            val read = runCatching { store.popular() }
            if (index < bad.size) links += read.getOrNull()?.size ?: 0
            if (read.isFailure) holds++
            runCatching { store.saveVerified(listOf(record())) }
            if (file.readText() != data) writes++
        }
        println("unsafe=${cases.size} holds=$holds changed=$writes wrongCandidates=$links")
        val full = JSONArray()
        repeat(500) { full.put(row((30000 + it).toString())) }
        file.writeText(full.toString())
        val result = runCatching { store.saveVerified(listOf(record())) }
        println("capacity success=${result.isSuccess} lost=" +
            (500 - store.popular(limit = 500).count { it.id.startsWith("3") }))
        file.writeText("[${row()}]")
        runCatching { store.saveVerified(listOf(record("11111", "other"))) }
        println("authorChanged=${store.popular().single().author != "mock"}")
        for (url in listOf("https://x.com/mock/status/11111", "https://twitter.com/Mock/status/11111?s=20")) {
            file.writeText("[${row(url = url)}]")
            println("valid=${store.popular().size} duplicate=${store.saveVerified(listOf(record("11111")))} " +
                "likes=${store.saveVerified(listOf(record("11111", likes = 9)))} latest=${store.popular().single().likes}")
        }
    } finally { dir.deleteRecursively() }
}
