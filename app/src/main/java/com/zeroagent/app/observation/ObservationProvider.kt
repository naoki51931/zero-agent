package com.zeroagent.app.observation

/** Process-local capabilities. Only the issuing owner's live references are recognized. */
internal class ObservationId
internal class Job
internal class Target
internal enum class App { NATIVE, WEB }
internal enum class Surface { CONTENT, AUTH, NOTIFICATION, OTHER, INTERRUPTED, OFF, LOCKED }
internal enum class Source { TREE, IMAGE, OCR }
internal enum class Quality { COMPLETE, PARTIAL, AMBIGUOUS, UNAVAILABLE, CONFLICT }
internal enum class Role { BUTTON, FIELD }

internal data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun inside(width: Int, height: Int) =
        left >= 0 && top >= 0 && left < right && top < bottom && right <= width && bottom <= height
}

internal data class Screen(
    val job: Job, val generation: Long, val app: App, val window: Long, val version: Long,
    val rotation: Int, val width: Int, val height: Int,
    val foreground: Boolean, val unlocked: Boolean, val consent: Boolean,
    val permission: Boolean, val surface: Surface
) {
    fun safe() = generation > 0 && window > 0 && version > 0 &&
        rotation in 0..270 && rotation % 90 == 0 && width in 1..8192 && height in 1..8192 &&
        foreground && unlocked && consent && permission && surface == Surface.CONTENT
}

/** Owner-attested logical instance, never derived from text, bounds or platform equality. */
internal data class Node(
    val target: Target?, val role: Role, val region: Region, val visible: Boolean,
    val enabled: Boolean, val actionable: Boolean, val focused: Boolean
)

internal data class Region(val post: Target, val media: Target, val area: Area)
internal enum class Request(val image: Boolean, val ocr: Boolean) {
    TREE(false, false), TREE_IMAGE(true, false), TREE_OCR(false, true), ALL(true, true)
}

internal enum class Phase { START, COMPLETE }
internal class Issuer(val source: Source)
internal class Ticket(
    val id: ObservationId, val issuer: Issuer, val phase: Phase,
    val scope: Region, val issuedAt: Long
)

internal class Evidence(
    val ticket: Ticket, val capturedAt: Long,
    val id: ObservationId, val source: Source, val scope: Region,
    val quality: Quality, val bytes: Long
)

internal class Observation(
    val request: Request, val id: ObservationId, val screen: Screen, val started: Long, val completed: Long,
    val expires: Long, val node: Node, val tree: Evidence, val image: Evidence?, val ocr: Evidence?
)

internal interface ObservationProvider {
    fun begin(request: Request): ObservationId?
    fun current(id: ObservationId): Observation?
}
