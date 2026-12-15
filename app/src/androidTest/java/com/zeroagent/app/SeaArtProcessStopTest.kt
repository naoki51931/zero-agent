package com.zeroagent.app

import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only scripts/t07-stop.sh supplies the phase, on a clean disposable emulator. */
class SeaArtProcessStopTest {
    @Test fun pendingIntent() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("t07Phase")
        assumeTrue(phase != null)
        require(phase == "seed" || phase == "verify")
        val token = requireNotNull(args.getString("t07Token"))
        require(token.matches(Regex("[a-f0-9]{32}")))
        val generate = when (args.getString("t07Case")) {
            "generate" -> true
            "download" -> false
            else -> error("Missing case")
        }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = LocalSettings(ctx)
        val state = "seaartPendingState"
        val expected = if (generate) setOf("awaiting_generate")
            else setOf("awaiting_download_detail", "awaiting_image_download_menu")
        val unknown = if (generate) "generation_submission_unknown" else "download_intent_unknown"
        val accepted = if (generate) "awaiting_download" else "download_requested"
        val evidence = if (generate) arrayOf("seaartGenerationBaseline" to "oldasset1",
            "seaartGenerationScope" to "create", "seaartGenerationSawBusy" to "",
            "seaartRequestedAssetIds" to "", "seaartSelectedAssetId" to "",
            "seaartExpectedDownloadName" to "", "seaartImportReservation" to "",
            "seaartPendingSince" to "100")
        else arrayOf("seaartRequestedAssetIds" to "asset0001", "seaartDownloadIntentAt" to "100",
            "seaartImportReservation" to "")
        val guard = SeaArtIrreversibleStep({ prefs.get(state) },
            { prefs.putAllDurably(*it) }, { prefs.put(state, it) })
        val pid = Process.myPid()
        var calls = 0
        fun checkIntent() {
            assertEquals(token, prefs.get("seaartPendingId"))
            assertEquals(unknown, prefs.get(state))
            evidence.forEach { (key, value) -> assertEquals(value, prefs.get(key, "missing")) }
        }
        if (phase == "seed") {
            assertEquals("", prefs.get(state))
            assertEquals("", prefs.get("seaartDownloadTree"))
            assertTrue(prefs.putAllDurably(state to expected.first(), "seaartPendingId" to token,
                "seaartSelectedAssetId" to "asset0001", "seaartExpectedDownloadName" to "asset0001.png"))
            guard.run(expected, unknown, accepted, *evidence) {
                checkIntent()
                assertEquals(1, ++calls)
                assertTrue(prefs.putAllDurably("t07Calls" to calls.toString(), "t07Pid" to pid.toString()))
                File(ctx.filesDir, token).writeText(pid.toString())
                Thread.sleep(90000)
                error("Host did not stop the app")
            }
            fail("Initial dispatch missing")
        } else {
            checkIntent()
            assertNotEquals(pid, prefs.get("t07Pid").toInt())
            assertEquals("1", prefs.get("t07Calls"))
            assertNull(guard.run(expected, unknown, accepted, *evidence) { calls++; true })
            assertEquals(0, calls)
            checkIntent()
            fun scan() = runBlocking { SeaArtDownloadImporter.scan(ctx).status }
            assertEquals("not_pending", scan())
            checkIntent()
            if (!generate) {
                val match = SeaArtGenerationEvidence
                val name = prefs.get("seaartExpectedDownloadName")
                val at = prefs.get("seaartDownloadIntentAt").toLong()
                assertFalse(match.matchesDownload(name, "other.png", at, 101L))
                assertFalse(match.matchesDownload(name, name, at, at))
                assertTrue(match.matchesDownload(name, name, at, 101L))
                // Control only after the unknown-state assertions. No directory permission.
                assertTrue(prefs.putAllDurably(state to accepted))
                assertEquals("permission_needed", scan())
            }
            println("T07 ${args.getString("t07Case")} state=$unknown retry=null scan=not_pending")
            File(ctx.filesDir, "$token.done").writeText("$pid calls=1 retries=0 importer=not_pending")
        }
    }
}
