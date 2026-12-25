package com.zeroagent.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** JVM only. Fake WebView, encoder, storage, clock delays and OpenRouter. */
class WebPageCaptureTest {
    private class Page(val sdk: Int) {
        val events = mutableListOf<String>()
        var consent = true
        var send = true
        var current = true
        var secure = false
        var wait: suspend () -> Unit = {}
        var image: () -> ByteArray? = { byteArrayOf(1) }
        var model: suspend () -> String = { "確認" }
        suspend fun capture(timeout: Long = 20000) = WebPageCapture.run(
            sdk, consent, send, { current && consent }, { secure }, { send }, wait,
            { events += "draw"; image() },
            { it.contentEquals(byteArrayOf(1)) },
            { events += "save"; "page.png" },
            { events += "cloud"; model() },
            { events += "memory:$it" }, timeout
        )
    }

    private val saved = "スクリーンショットを保存: page.png"
    private val cloud = listOf("draw", "save", "cloud")
    private fun matrix(block: suspend CoroutineScope.(Page) -> Unit) = runBlocking {
        for (sdk in listOf(26, 29, 30, 35)) block(Page(sdk))
    }

    @Test fun explicitConsent() = matrix { p ->
        p.wait = { delay(1) }
        assertEquals(saved, p.capture())
        assertEquals(cloud + "memory:確認", p.events)
    }

    @Test fun localOnly() = matrix { p ->
        p.send = false
        assertEquals(saved, p.capture())
        assertEquals(listOf("draw", "save"), p.events)
    }

    @Test fun beforeDraw() = matrix { p ->
        p.consent = false
        assertEquals("スクショ保存はオフです", p.capture())
        p.consent = true
        p.secure = true
        assertEquals("スクショ未保存：保護画面", p.capture())
        p.secure = false
        p.wait = { awaitCancellation() }
        assertEquals("スクショ未保存：時間切れ", p.capture(50))
        p.wait = { p.current = false }
        assertEquals("スクショ未保存：画面変更または同意取消", p.capture())
        p.current = true
        p.wait = { p.consent = false }
        assertEquals("スクショ未保存：画面変更または同意取消", p.capture())
        assertTrue(p.events.isEmpty())
    }

    @Test fun failedDrawNeverRetries() = matrix { sample ->
        suspend fun failure(reason: String, draw: () -> ByteArray?) {
            val p = Page(sample.sdk)
            p.image = draw
            assertEquals("スクショ未保存：$reason", p.capture())
            assertEquals(listOf("draw"), p.events)
        }
        failure("非対応") { throw UnsupportedOperationException() }
        failure("アクセス拒否") { throw SecurityException() }
        failure("画像取得失敗") { null }
        failure("画像取得失敗") { byteArrayOf() }
        failure("画像取得失敗") { byteArrayOf(2) }
    }

    @Test fun changedAfterDraw() = matrix { p ->
        p.image = { p.current = false; byteArrayOf(1) }
        assertEquals("スクショ未保存：画面変更または同意取消", p.capture())
        assertEquals(listOf("draw"), p.events)
    }

    @Test fun lateResult() = matrix { p ->
        p.model = { p.current = false; "旧画面" }
        assertEquals("$saved／画像認識中止：画面変更または同意取消", p.capture())
        assertEquals(cloud, p.events)
    }

    @Test fun revokedResult() = matrix { p ->
        p.model = { p.send = false; "旧結果" }
        assertEquals("$saved／画像認識中止：送信条件未確認", p.capture())
        assertEquals(cloud, p.events)
    }

    @Test fun cloudTimeout() = matrix { p ->
        p.model = { awaitCancellation() }
        assertEquals("$saved／画像認識中止：時間切れ", p.capture(100))
        assertEquals(cloud, p.events)
    }

    @Test fun cancelledDuringWaitOrAnalysis() = matrix { p ->
        for (duringCloud in listOf(false, true)) {
            val ready = CompletableDeferred<Unit>()
            p.wait = { if (!duringCloud) { ready.complete(Unit); awaitCancellation() } }
            p.model = { ready.complete(Unit); awaitCancellation() }
            val job = launch { p.capture(); fail("取消後の結果") }
            ready.await()
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(if (duringCloud) "スクショ保存済み／画像認識中止" else "スクショ保存中止",
                WebPageCapture.cancelled(duringCloud))
            assertEquals(if (duringCloud) cloud else emptyList<String>(), p.events)
        }
    }

    @Test fun repeatedFinishAndDelayedCallback() = matrix { p ->
        val url = "https://example.test/"
        var last = ""
        var waits = 0
        p.wait = {
            WebPageCapture.waitForDraw(0, { 1300 }) {
                waits++
                assertEquals(1300L, it)
            }
        }
        repeat(2) {
            if (WebPageCapture.shouldSchedule(p.consent, url, last)) {
                last = url
                assertEquals(saved, p.capture())
            }
        }
        assertEquals(1, waits)
        assertEquals(cloud + "memory:確認", p.events)
        p.events.clear()
        p.wait = { WebPageCapture.waitForDraw(0, { 20_000 }) {} }
        assertEquals("スクショ未保存：時間切れ", p.capture())
        assertTrue(p.events.isEmpty())
    }

    @Test fun sensitivePages() {
        assertTrue(WebPageCapture.eligible("https://example.test/"))
        for (url in listOf("http://example.test/", "https://example.test/Login", "https://accounts.google.com/"))
            assertFalse(WebPageCapture.eligible(url))
    }
}
