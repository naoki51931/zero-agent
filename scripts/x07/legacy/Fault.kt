package com.zeroagent.app

import java.nio.file.Files
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread

object Fault {
    var mode = ""
    val ready = CyclicBarrier(2)
    val moves = java.util.concurrent.atomic.AtomicInteger()
    var direct = 0

    fun run() {
        val dir = Files.createTempDirectory("legacy-fault").toFile()
        try {
            val file = dir.resolve("popular_x_posts.json")
            fun store() = PopularPostMemory(android.content.Context(dir))
            fun save(id: Int) = store().saveVerified(listOf(requireNotNull(
                XPostRecordEvidence.fromCard("com.twitter.android:id/tweet", "本文",
                    "https://x.com/mock/status/$id\n1 likes"))))
            save(11111)
            val old = file.readBytes()
            file.writeText("""[{"id":"11111","author":"Mock","url":"https://twitter.com/Mock/status/11111?s=20","text":"本文","likes":1,"collectedAt":10}]""")
            moves.set(0)
            save(11111)
            println("alias duplicate moves=${moves.getAndSet(0)}")
            store().saveVerified(listOf(requireNotNull(XPostRecordEvidence.fromCard(
                "com.twitter.android:id/tweet", "本文", "https://x.com/mock/status/11111\n7 likes"))))
            println("likes update moves=${moves.getAndSet(0)}")
            for (test in listOf("read", "rename", "race")) {
                file.writeBytes(old)
                mode = test
                val jobs = (1..if (test == "race") 2 else 1).map { i ->
                    thread { runCatching { save(22220 + i) }.onFailure { println(it.javaClass.simpleName) } }
                }
                jobs.forEach { it.join() }
                mode = ""
                val rows = store().popular()
                println("$test unchanged=${old.contentEquals(file.readBytes())} oldRows=${rows.count { it.id == "11111" }} newRows=${rows.count { it.id != "11111" }} direct=$direct")
                direct = 0
            }
        } finally { dir.deleteRecursively() }
    }
}
