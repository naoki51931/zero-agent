package com.zeroagent.app

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DraftSettingsSaveTest {
    private val success = "モデル・LoRA設定を保存しました"
    private val failure = "モデル・LoRA設定を保存できませんでした"

    private fun checkMessage(expected: String, update: (String, String) -> Boolean) = runBlocking {
        val messages = mutableListOf<String>()
        saveDraftSettings("test-model", "test-lora", update) { messages.add(it) }
        assertEquals(listOf(expected), messages)
    }

    @Test fun missingDraft() = checkMessage(failure) { _, _ -> false }

    @Test fun writeFailed() = checkMessage(failure) { _, _ -> throw IOException() }

    @Test fun accessDenied() = checkMessage(failure) { _, _ -> throw SecurityException() }

    @Test fun truncatedInputIsNotFullSuccess() = runBlocking {
        val messages = mutableListOf<String>()
        saveDraftSettings("m".repeat(121), "", { _, _ -> true }) { messages.add(it) }
        assertEquals(listOf("文字数上限を超えた部分は保存されませんでした"), messages)
    }

    @Test fun cancelledSaveDoesNotAnnounceSuccess() = runBlocking {
        val messages = mutableListOf<String>()
        val job = launch {
            val owner = coroutineContext.job
            saveDraftSettings("model", "", { _, _ ->
                owner.cancel()
                true
            }) { messages.add(it) }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(messages.isEmpty())
    }

    @Test(timeout = 10000) fun waitsForWriteOffCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val messages = mutableListOf<String>()
        val job = launch {
            saveDraftSettings("test-model", "test-lora", { model, lora ->
                started.complete(Unit)
                assertNotSame(caller, Thread.currentThread())
                assertEquals("test-model", model)
                assertEquals("test-lora", lora)
                release.await(5, TimeUnit.SECONDS)
            }) {
                assertSame(caller, Thread.currentThread())
                messages.add(it)
            }
        }
        try {
            started.await()
            assertTrue(messages.isEmpty())
        } finally {
            release.countDown()
        }
        job.join()
        assertEquals(listOf(success), messages)
    }
}
