package com.zeroagent.app

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** No UI or network actions. A snapshot is usable only with complete, named result-grid evidence. */
internal object SeaArtGenerationEvidence {
    data class Asset(val id: String, val fileName: String)
    data class Grid(val scope: String, val complete: Boolean, val assets: List<Asset?>)
    enum class Status { WAIT, UNKNOWN, FAILED, NEW_RESULTS }
    data class Outcome(val status: Status, val assets: List<Asset> = emptyList())

    // A raw path can spell an old key differently. Do not rewrite it or infer CDN semantics.
    private val encodedUnreserved = Regex("(?i)%(?:2[de]|3[0-9]|[46][1-9a-f]|[57][0-9a]|5f|7e)")
    private data class Parsed(val asset: Asset, val path: String) {
        fun evidence(): Asset? {
            if (path.split('/').any { it == "." || it == ".." } ||
                encodedUnreserved.containsMatchIn(path)) return null
            return asset
        }
    }

    fun asset(rawUrl: String): Asset? = parse(rawUrl)?.evidence()

    private fun parse(rawUrl: String): Parsed? = runCatching {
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
        Parsed(Asset(hash, name), path)
    }.getOrNull()

    private val observedUrl = Regex("""https://[^\s<>"']+""")

    fun assetFromLabel(label: String): Asset? =
        // Check uniqueness first so an ambiguous path cannot hide a second URL.
        observedUrl.findAll(label).mapNotNull { parse(it.value) }
            .distinctBy { it.asset.id }.toList().singleOrNull()?.evidence()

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
        alreadyRequested: Set<String>
    ): Outcome {
        if (failed) return Outcome(Status.FAILED)
        if (expired) return Outcome(Status.UNKNOWN)
        if (!sawBusy || busy || current == null || current.scope != expectedScope || baseline(current) == null) {
            return Outcome(Status.WAIT)
        }
        val present = current.assets.filterNotNull().distinctBy { it.id }
        // A different page/window of older results must not count as a new generation.
        if (!present.map { it.id }.toSet().containsAll(before)) return Outcome(Status.WAIT)
        val fresh = present
            .filter { it.id !in before && it.id !in alreadyRequested }
        return if (fresh.isEmpty()) Outcome(Status.WAIT) else Outcome(Status.NEW_RESULTS, fresh)
    }
}
