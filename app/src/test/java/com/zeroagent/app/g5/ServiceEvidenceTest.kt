package com.zeroagent.app.g5

import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

private data class Account(val issuer: String, val subject: String)
private data class Request(val account: Account, val run: Run, val nonce: String, val deadline: Long)
private data class Job(val account: Account, val id: String)
private data class Receipt(val request: Request, val job: Job, val media: Set<String>, val expires: Long)
private data class Artifact(val job: Job, val media: String, val url: String, val bytes: String)

// Two independent inputs. Neither the acceptance registry nor the expected payload
// comes from the observed grid, download, prompt, timestamp or local draft.
private class Provider(val issued: Receipt, val originals: Map<Pair<Job, String>, String>) {
    var cancelled = false
    fun authentic(ticket: Receipt) = !cancelled && ticket == issued
    fun matches(a: Artifact) = originals[a.job to a.media] == a.bytes
}

private data class Lease(val ticket: Receipt, val artifact: Artifact)
private class Journal(val request: Request, val disk: Disk) {
    var phase = Phase.WAITING
    var ticket: Receipt? = null
    var batch = emptyList<Artifact>()
    var reservation: Lease? = null
    val saves = mutableListOf<Copy>()
    var downloads = 0
    var stopped = false
    var now = 10L
    var current = request.run
    fun hold(): Boolean {
        phase = Phase.HELD
        return false
    }
}

// One outstanding generation intent already exists. No method to submit or resend it.
private class Automatic(val j: Journal, val source: Provider?) {
    private fun valid(t: Receipt) = !j.stopped && j.current == j.request.run &&
        t.request == j.request && t.request.nonce.isNotBlank() && t.job.account == t.request.account &&
        t.job.id.isNotBlank() && j.now < t.expires && t.expires <= j.request.deadline &&
        t.media.size == 4 && t.media.none { it.isBlank() } && source?.authentic(t) == true

    private fun matches(t: Receipt, a: Artifact) = a.job == t.job && a.media in t.media &&
        a.bytes.isNotEmpty() && source?.matches(a) == true

    fun observe(t: Receipt?, results: List<Artifact>): Boolean = synchronized(j) {
        if (j.phase != Phase.WAITING) return false
        if (t == null || !valid(t)) return j.hold()
        j.ticket = t.copy(media = t.media.toSet())
        if (results.size != 4 || results.map { it.media }.toSet() != t.media ||
            !results.all { matches(t, it) }) return j.hold()
        j.batch = results.toList()
        j.phase = Phase.COPYING
        true
    }

    fun reserve(detail: Artifact): Lease? = synchronized(j) {
        if (j.phase != Phase.COPYING || j.reservation != null) return null
        val t = checkNotNull(j.ticket)
        if (!j.disk.permission || !valid(t) || detail !in j.batch || !matches(t, detail) ||
            j.saves.any { it.item == detail.media }) {
            j.hold()
            return null
        }
        Lease(t, detail).also { j.reservation = it; j.downloads++ }
    }

    fun finish(lease: Lease, downloaded: Artifact?, destination: String?): Boolean = synchronized(j) {
        if (j.phase != Phase.COPYING || lease != j.reservation) return false
        val t = lease.ticket
        if (!valid(t) || t != j.ticket || downloaded != lease.artifact || !matches(t, downloaded) ||
            destination.isNullOrBlank() || !j.disk.permission) return j.hold()
        val proof = Copy(t.request.run, downloaded.media, destination, downloaded.bytes)
        if (j.disk.files[destination] != proof || !j.disk.used.add(destination)) return j.hold()
        j.saves.add(proof)
        j.reservation = null
        if (j.saves.size == 4) {
            if (j.saves.map { it.item }.toSet() != t.media || !j.disk.verify(j.saves)) return j.hold()
            j.phase = Phase.AUTOMATIC_REVIEW
        }
        true
    }

    fun stop() = synchronized(j) { j.stopped = true; j.hold() }
    fun restart() = synchronized(j) {
        if (j.reservation != null || j.ticket == null || !valid(checkNotNull(j.ticket))) j.hold()
        Automatic(j, source)
    }
}

private class Fixture(index: Int = 1, disk: Disk = Disk()) {
    val account = Account("fictional", "alice")
    val run = Run("local", index.toLong())
    val request = Request(account, run, "nonce-$index", 100)
    val job = Job(account, "job-$index")
    val ids = (1..4).map { "m$it" }
    val ticket = Receipt(request, job, ids.toSet(), 90)
    val provider = Provider(ticket, ids.associate { (job to it) to "bytes-$index-$it" })
    val grid = ids.map { Artifact(job, it, "same-url/$it", "bytes-$index-$it") }
    val j = Journal(request, disk)
    var flow = Automatic(j, provider)
    fun begin() = check(flow.observe(ticket, grid))
    fun write(a: Artifact, path: String = "${job.id}/${a.media}"): String {
        j.disk.files[path] = Copy(run, a.media, path, a.bytes)
        return path
    }
    fun save(a: Artifact) {
        val lease = checkNotNull(flow.reserve(a))
        check(flow.finish(lease, a, write(a)))
    }
    fun held(count: Int = 0) {
        check(j.phase == Phase.HELD && j.saves.size == count)
        val before = j.downloads
        repeat(3) {
            check(!flow.observe(ticket, grid))
            check(flow.reserve(grid.first()) == null)
        }
        check(j.downloads == before)
    }
}

class ServiceEvidenceTest {
    @Test fun thirtySets() {
        val disk = Disk()
        var saved = 0
        for (i in 1..30) with(Fixture(i, disk)) {
            begin()
            grid.forEachIndexed { n, a ->
                check(j.phase == Phase.COPYING)
                save(a)
                if (n == 1) flow = flow.restart()
            }
            check(j.phase == Phase.AUTOMATIC_REVIEW && j.downloads == 4)
            saved += j.saves.size
        }
        check(saved == 120 && disk.used.size == 120)
    }

    @Test fun thirtyForeignSetsWithIdenticalVisibleInputs() {
        val disk = Disk()
        for (i in 1..30) with(Fixture(i, disk)) {
            // Same visible URL, same bytes, same prompt context. Only provenance differs.
            val foreign = grid.map { it.copy(job = job.copy(id = "foreign-$i")) }
            check(!flow.observe(ticket, foreign))
            held()
            check(j.downloads == 0 && j.saves.isEmpty())
        }
        check(disk.used.isEmpty() && disk.files.isEmpty())
    }

    @Test fun rejectBeforeDownload() = with(Fixture()) {
        val other = job.copy(id = "other")
        val first = grid.first()
        val cases = mapOf(
            "same prompt, other job" to grid.map { it.copy(job = other) },
            "previous job" to Fixture(0).grid,
            "same id, other account" to grid.map { it.copy(job = job.copy(account = account.copy(subject = "bob"))) },
            "same URL, changed bytes" to grid.drop(1) + first.copy(bytes = "different"),
            "swapped media" to grid.mapIndexed { i, a -> a.copy(bytes = grid[3-i].bytes) },
            "partial" to grid.take(3),
            "extra" to grid + first.copy(media = "m5"),
            "duplicate" to grid.take(3) + first,
            "mixed" to grid.drop(1) + first.copy(job = other)
        )
        for ((name, rows) in cases) with(Fixture()) {
            check(!flow.observe(ticket, rows)) { name }
            held()
            check(j.downloads == 0)
        }
    }

    @Test fun receiptBinding() = with(Fixture()) {
        val invalid = listOf(Fixture(0).ticket, ticket.copy(request = request.copy(nonce = "old")),
            ticket.copy(request = request.copy(run = run.copy(generation = 0))),
            ticket.copy(job = job.copy(account = account.copy(issuer = "lookalike"))),
            ticket.copy(media = ids.take(3).toSet()), ticket.copy(media = ids.toSet() + "extra"))
        for (t in invalid) with(Fixture()) {
            // Even a provider-issued ticket must match this request and cardinality.
            flow = Automatic(j, Provider(t, provider.originals))
            check(!flow.observe(t, grid))
            held()
        }
    }

    @Test fun rejectUnissuedReceiptAndLateCallbackAfterABA() {
        with(Fixture()) {
            check(!flow.observe(ticket.copy(expires = 89), grid))
            held()
        }
        val old = Fixture(1)
        old.begin()
        val abandoned = checkNotNull(old.flow.reserve(old.grid.first()))
        old.flow.stop()
        old.held()
        // Draft A -> B -> A, but the local generation and nonce never roll back.
        val middle = Run("B", 2)
        with(Fixture(3)) {
            check(run.draft == old.run.draft && run.generation > middle.generation)
            begin()
            val live = checkNotNull(flow.reserve(grid.first()))
            check(!flow.observe(old.ticket, old.grid))
            check(!flow.finish(abandoned, old.grid.first(), old.write(old.grid.first())))
            check(j.reservation == live && j.ticket == ticket && j.saves.isEmpty())
        }
    }

    @Test fun unknownAcceptanceAndAbsentSource() {
        for (missingSource in listOf(false, true)) with(Fixture()) {
            if (missingSource) flow = Automatic(j, null)
            check(!flow.observe(if (missingSource) ticket else null, grid))
            flow = flow.restart()
            held()
            check(j.request == request && j.downloads == 0)
        }
    }

    @Test fun oneConcurrentLease() = with(Fixture()) {
        begin()
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val calls = List(2) { pool.submit<Lease?> { start.await(); Automatic(j, provider).reserve(grid[0]) } }
            start.countDown()
            val won = calls.mapNotNull { it.get() }.single()
            check(j.downloads == 1 && flow.finish(won, grid[0], write(grid[0])))
            check(!flow.finish(won, grid[0], write(grid[0])) && j.saves.size == 1)
        } finally { pool.shutdownNow() }
    }

    @Test fun stopAndUncertainCopyKeepReservation() {
        for (event in listOf("stop","restart","expire","cancel","ABA","unknown","wrong bytes",
            "swapped","partial","permission","reused","wrong run")) with(Fixture()) {
            begin()
            save(grid[0])
            val a = grid[1]
            val lease = checkNotNull(flow.reserve(a))
            val path = write(a)
            when (event) {
                "stop" -> flow.stop()
                "restart" -> flow = flow.restart()
                "expire" -> j.now = ticket.expires
                "cancel" -> provider.cancelled = true
                "ABA" -> j.current = run.copy(generation = run.generation + 2)
                "partial" -> write(a.copy(bytes = "short"))
                "permission" -> j.disk.permission = false
                "reused" -> j.disk.used.add(path)
                "wrong run" -> j.disk.files[path] = j.disk.files.getValue(path).copy(run = Run("other", 2))
            }
            val result = when (event) {
                "wrong bytes" -> a.copy(bytes = "unrelated")
                "swapped" -> grid[2]
                else -> a
            }
            check(!flow.finish(lease, result, path.takeUnless { event == "unknown" })) { event }
            held(1)
            check(j.reservation == lease && j.downloads == 2)
        }
    }

    @Test fun recheckDetailAndEarlierCopies() {
        with(Fixture()) {
            begin()
            check(flow.reserve(grid[0].copy(job = job.copy(id = "different"))) == null)
            held()
        }
        with(Fixture()) {
            begin()
            grid.take(3).forEach(::save)
            j.disk.files.remove(j.saves.first().destination)
            val a = grid.last()
            check(!flow.finish(checkNotNull(flow.reserve(a)), a, write(a)))
            held(4)
        }
    }

    @Test fun stopOrExpireBeforeReservation() {
        for (event in listOf("stop", "expire", "revoke", "cancel")) with(Fixture()) {
            begin()
            when (event) {
                "stop" -> flow.stop()
                "expire" -> j.now = ticket.expires
                "revoke" -> j.disk.permission = false
                "cancel" -> provider.cancelled = true
            }
            check(flow.reserve(grid.first()) == null)
            held()
            check(j.downloads == 0)
        }
    }

    @Test fun compromisedProviderCounterexample() = with(Fixture()) {
        // The oracle alone knows the true owner. BOTH trusted inputs lie consistently.
        val forged = grid.map { it.copy(bytes = "foreign-${it.media}") }
        flow = Automatic(j, Provider(ticket, forged.associate { (job to it.media) to it.bytes }))
        check(flow.observe(ticket, forged))
        forged.forEach(::save)
        check(j.phase == Phase.AUTOMATIC_REVIEW && j.saves.size == 4)
    }
}
