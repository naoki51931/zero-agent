package com.zeroagent.app

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** No UI or network actions. A snapshot is usable only with complete, named result-grid evidence. */
internal object SeaArtGenerationEvidence {
    data class Asset(val id: String, val fileName: String)
    // Independent receipt and result metadata. Never derive these from labels or URL order.
    data class Receipt(val listId: String, val jobId: String)
    data class JobResults(val receipt: Receipt, val ids: Set<String>)
    data class Grid(
        val scope: String, val complete: Boolean, val assets: List<Asset?>,
        val listId: String? = null, val results: JobResults? = null
    )
    enum class Status { WAIT, UNKNOWN, FAILED, NEW_RESULTS }
    data class Outcome(val status: Status, val assets: List<Asset> = emptyList())

    fun asset(rawUrl: String): Asset? = runCatching {
        val u = URI(rawUrl)
        val host = u.host?.lowercase(Locale.ROOT) ?: return null
        if (!u.scheme.equals("https", true) || u.userInfo != null || (u.port != -1 && u.port != 443) ||
            (host != "seaart.ai" && !host.endsWith(".seaart.ai"))) return null
        val path = u.rawPath ?: return null
        val name = path.substringAfterLast('/')
        if (!name.matches(Regex("(?i)[a-z0-9_-]{8,180}\\.(png|jpg|jpeg|webp)"))) return null
        val hash = MessageDigest.getInstance("SHA-256")
            .digest((host + path).toByteArray(Charsets.UTF_8))
            .joinToString("") { b -> "%02x".format(b.toInt() and 0xff) }
        Asset(hash, name)
    }.getOrNull()

    private val observedUrl = Regex("""https://[^\s<>"']+""")

    fun assetFromLabel(label: String): Asset? =
        observedUrl.findAll(label).mapNotNull { asset(it.value) }.distinctBy { it.id }.toList().singleOrNull()

    fun uniqueDownloadCandidate(outcome: Outcome, grid: Grid?): Asset? =
        outcome.assets.firstOrNull { candidate ->
            grid?.assets?.filterNotNull()?.filter { it.fileName == candidate.fileName }
                ?.map { it.id }?.distinct()?.size == 1
        }

    fun matchesDownload(expected: String, name: String, intendedAt: Long, modifiedAt: Long): Boolean =
        expected.isNotBlank() && name == expected && intendedAt > 0L && modifiedAt > intendedAt

    fun baseline(grid: Grid?): Set<String>? {
        if (grid == null || !grid.complete || grid.scope.isBlank() || grid.assets.any { it == null }) return null
        return grid.assets.filterNotNull().map { it.id }.toSet()
    }

    fun evaluate(
        before: Set<String>, expectedScope: String, current: Grid?,
        sawBusy: Boolean, busy: Boolean, failed: Boolean, expired: Boolean,
        alreadyRequested: Set<String>, accepted: Receipt? = null
    ): Outcome {
        if (failed) return Outcome(Status.FAILED)
        if (expired) return Outcome(Status.UNKNOWN)
        if (!sawBusy || busy || current == null || current.scope != expectedScope || baseline(current) == null) {
            return Outcome(Status.WAIT)
        }
        val present = current.assets.filterNotNull().distinctBy { it.id }
        // A different page/window of older results must not count as a new generation.
        if (!present.map { it.id }.toSet().containsAll(before)) return Outcome(Status.WAIT)
        val job = current.results ?: return Outcome(Status.WAIT)
        if (accepted == null || accepted.listId.isBlank() || accepted.jobId.isBlank() ||
            current.listId != accepted.listId || job.receipt != accepted) return Outcome(Status.WAIT)
        // Verify the whole set before excluding previously requested downloads.
        val added = present.filter { it.id !in before }
        if (added.size != 4 || added.map { it.id }.toSet() != job.ids ||
            !job.ids.containsAll(alreadyRequested)) return Outcome(Status.WAIT)
        val fresh = added.filter { it.id !in alreadyRequested }
        return if (fresh.isEmpty()) Outcome(Status.WAIT) else Outcome(Status.NEW_RESULTS, fresh)
    }
}
