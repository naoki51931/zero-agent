package com.zeroagent.app.observation

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Test

class ObservationProviderTest {
    private val screen = Screen(Job(), 1, App.NATIVE, 1, 1, 0, 720, 1280,
        foreground = true, unlocked = true, consent = true, permission = true, surface = Surface.CONTENT)
    private val region = Region(Target(), Target(), Area(10, 20, 200, 100))
    private val wanted = Target()
    private val field = Node(wanted, Role.FIELD, region, true, true, true, true)
    private fun tree(vararg nodes: Node?) = Tree(nodes.toList())
    private val frame = Scene(screen, region, tree(field))
    private fun owner(input: Scene = frame) = FakeOwner(screen, wanted, region, input)
    private fun FakeOwner.begin(request: Request = Request.TREE) = requireNotNull(provider.begin(request))
    private fun FakeOwner.publish(id: ObservationId, scene: Scene) =
        finish(id, completeRead(id, scene))
    private val all = frame.copy(image = Generate(), ocr = Generate())

    @Test fun reobserve() {
        val source = owner(frame.copy(image = Generate(), ocr = Generate()))
        source.tick(5)
        val id = source.begin(Request.ALL)
        source.tick(8)
        val result = requireNotNull(source.publish(id, all.copy()))
        assertSame(result, source.provider.current(id))
        assertEquals(listOf(5L, 8L, 1005L), listOf(result.started, result.completed, result.expires))
        assertSame(wanted, result.node.target)
        val evidence = listOf(result.tree, result.image!!, result.ocr!!)
        assertEquals(Source.entries, evidence.map { it.source })
        assertTrue(evidence.all { it.id === id && it.scope == region })
        assertNull(source.publish(id, all.copy()))
        val next = source.begin(Request.ALL)
        assertNotSame(id, next)
        assertNull(source.provider.current(id))
        assertNull(source.publish(id, all.copy()))
        assertNotNull(source.publish(next, all.copy()))
    }

    @Test fun nativeAndWebWithoutLabelsOrViewIds() {
        for (rotation in listOf(0, 90, 180, 270)) for (app in App.entries) {
            val s = screen.copy(rotation = rotation, app = app,
                width = if (rotation == 90) 1920 else 1080, height = 1080)
            for (size in listOf(1, 501, 800, 1024)) {
                val nodes = Tree(List(size) { if (it == 0) field else field.copy(target = Target()) })
                val source = FakeOwner(s, wanted, region, frame.copy(screen = s, nodes = nodes))
                assertEquals(s, source.publish(source.begin(), frame.copy(screen = s, nodes = nodes))?.screen)
            }
        }
    }

    private fun changes() = listOf(screen.copy(job = Job()), screen.copy(generation = 2),
        screen.copy(app = App.WEB), screen.copy(window = 2), screen.copy(version = 2),
        screen.copy(rotation = 90), screen.copy(width = 721), screen.copy(height = 1279),
        screen.copy(consent = false), screen.copy(permission = false),
        screen.copy(unlocked = false), screen.copy(foreground = false)) +
        Surface.entries.drop(1).map { screen.copy(surface = it) }

    @Test fun unsafeBeforeDuringAndAfter() {
        for (other in changes()) {
            val changed = frame.copy(screen = other)
            val source = owner(changed)
            assertNull(source.provider.begin(Request.TREE))
            assertEquals(0, source.reads)
            source.event(frame)
            assertNull(source.publish(source.begin(), changed))
            assertEquals(1, source.reads)
            source.event(frame)
            val id = source.begin()
            assertNotNull(source.publish(id, frame.copy()))
            source.event(changed)
            assertNull(source.provider.current(id))
            source.event(frame)
            assertNull(source.provider.current(id))
        }
    }

    @Test fun abaAndDelayedCallback() {
        for (other in changes().map { frame.copy(screen = it) } +
            frame.copy(nodes = tree(field.copy(target = Target())))) {
            val source = owner()
            val old = source.begin()
            source.event(other)
            source.event(frame)
            val fresh = source.begin()
            assertNull(source.publish(old, frame.copy()))
            assertNotNull(source.publish(fresh, frame.copy()))
        }
    }

    @Test fun independentEndProbe() {
        for (bad in listOf(frame.copy(nodes = tree(field.copy(target = Target()))),
            frame.copy(region = region.copy(post = Target())),
            frame.copy(nodes = tree(field.copy(role = Role.BUTTON))),
            frame.copy(tree = Generate(bytes = 65)), frame.copy(tree = null))) {
            val source = owner()
            assertNull(source.publish(source.begin(), bad))
        }
    }

    @Test fun missingOrAmbiguous() {
        for (nodes in listOf(tree(), tree(null), tree(field, null), tree(field, field),
            Tree(List(1025) { field }), Tree(object : AbstractList<Node?>() {
                override val size = Int.MAX_VALUE
                override fun get(index: Int): Node = error("oversized tree traversed")
            })) + listOf(field.copy(target = null), field.copy(target = Target()),
            field.copy(enabled = false), field.copy(visible = false), field.copy(actionable = false),
            field.copy(focused = false), field.copy(region = region.copy(post = Target()))).map { tree(it) }) {
            assertNull(owner(frame.copy(nodes = nodes)).provider.begin(Request.TREE))
        }
    }

    @Test fun noInference() {
        val bad = Quality.entries.drop(1).map { Generate(it) } + listOf(
            Generate(bytes = Long.MAX_VALUE), Generate(bytes = 0), Generate(bytes = -1))
        for (sample in bad) for (input in listOf(all.copy(tree = sample),
            all.copy(image = sample), all.copy(ocr = sample))) {
            assertNull(owner(input).provider.begin(Request.ALL))
        }
        for (input in listOf(all.copy(tree = null, ocr = null), all.copy(tree = null, image = null),
            all.copy(tree = null), all.copy(image = Generate(bytes = 1_048_576)))) {
            assertNull(owner(input).provider.begin(Request.ALL))
        }
    }

    @Test fun issuerAndStop() {
        val source = owner()
        val other = owner()
        val id = source.begin()
        val foreign = other.begin()
        assertNull(source.publish(foreign, frame.copy()))
        assertNull(source.publish(ObservationId(), frame.copy()))
        assertNotNull(source.publish(id, frame.copy()))
        assertNull(source.provider.current(foreign))
        source.stop()
        assertNull(source.provider.current(id))
        other.stop()
        other.event(frame)
        assertNull(other.publish(foreign, frame.copy()))
        assertNull(other.provider.begin(Request.TREE))
        assertEquals(1, other.reads)
    }

    @Test fun clockFaultsAndDeadline() {
        for (time in listOf(-1L, 9L, Long.MAX_VALUE, 1010L)) {
            val source = owner()
            source.tick(10)
            val id = source.begin()
            source.tick(time)
            assertNull(source.publish(id, frame.copy()))
            if (time != 1010L) assertNull(source.provider.begin(Request.TREE))
        }
        val source = owner()
        val id = source.begin()
        source.tick(999)
        assertNotNull(source.publish(id, frame.copy()))
        source.tick(1000)
        assertNull(source.provider.current(id))
        val late = source.begin()
        source.tick(2000)
        val next = source.begin()
        assertNull(source.publish(late, frame.copy()))
        assertNotNull(source.publish(next, frame.copy()))
    }

    @Test fun viewportAndButton() {
        val button = field.copy(role = Role.BUTTON, focused = false)
        val source = owner(frame.copy(nodes = tree(button)))
        assertEquals(button, source.publish(source.begin(), frame.copy(nodes = tree(button)))?.node)
        for (area in listOf(Area(-1, 0, 1, 1), Area(0, 0, 721, 1), Area(1, 1, 1, 2))) {
            val outside = region.copy(area = area)
            val input = frame.copy(region = outside, nodes = tree(button.copy(region = outside)))
            assertNull(FakeOwner(screen, wanted, outside, input).provider.begin(Request.TREE))
        }
    }

    @Test fun concurrentRequests() {
        val source = owner()
        val gate = CountDownLatch(1)
        val tasks = List(2) {
            FutureTask { gate.await(); source.provider.begin(Request.TREE) }.also { Thread(it).start() }
        }
        gate.countDown()
        val winner = tasks.mapNotNull { it.get() }.single()
        assertEquals(1, source.reads)
        assertNotNull(source.publish(winner, frame.copy()))
    }

    @Test fun onlyRequestedChannelsAreRead() {
        for (request in Request.entries) {
            val source = owner(all)
            val id = source.begin(request)
            val result = requireNotNull(source.publish(id, all.copy()))
            assertEquals(request, result.request)
            assertEquals(2, source.calls(Source.TREE))
            assertEquals(if (request.image) 2 else 0, source.calls(Source.IMAGE))
            assertEquals(if (request.ocr) 2 else 0, source.calls(Source.OCR))
            assertEquals(request.image, result.image != null)
            assertEquals(request.ocr, result.ocr != null)
        }
    }

    @Test fun omissionInEitherPhase() {
        for (request in Request.entries) {
            val missing = listOf(all.copy(tree = null)) +
                (if (request.image) listOf(all.copy(image = null), all.copy(image = Replay(null))) else emptyList()) +
                (if (request.ocr) listOf(all.copy(ocr = null), all.copy(ocr = Replay(null))) else emptyList())
            for (input in missing) {
                assertNull(owner(input).provider.begin(request))
                val source = owner(all)
                val id = source.begin(request)
                assertNull(source.publish(id, input))
                assertNull(source.publish(id, all.copy()))
            }
        }
    }

    @Test fun completionRequired() {
        val source = owner()
        assertNull(source.finish(source.begin(), null))
        assertNull(source.publish(source.begin(), frame))
        val id = source.begin()
        val start = source.startReply()!!
        assertNotNull(source.completeRead(id, frame.copy()))
        assertNull(source.finish(id, start))
        assertNull(source.provider.current(id))
    }

    @Test fun exactOnceAndFreshness() {
        val source = owner(all)
        source.tick(20)
        val id = source.begin(Request.ALL)
        val start = source.startReply()!!
        source.tick(40)
        val end = source.completeRead(id, all.copy())!!
        assertNull(source.completeRead(id, all.copy()))
        val before = listOf(start.tree, start.image!!, start.ocr!!)
        val after = listOf(end.tree, end.image!!, end.ocr!!)
        assertEquals(6, (before + after).map { it.ticket }.distinct().size)
        assertEquals(3, after.map { it.ticket.issuer }.distinct().size)
        for ((a, b) in before.zip(after)) {
            assertSame(a.ticket.issuer, b.ticket.issuer)
            assertSame(id, b.ticket.id)
            assertEquals(region, b.ticket.scope)
            assertEquals(a.source, a.ticket.issuer.source)
            assertEquals(Phase.START, a.ticket.phase)
            assertEquals(Phase.COMPLETE, b.ticket.phase)
            assertEquals(20L, a.capturedAt)
            assertEquals(40L, b.capturedAt)
        }
        assertNotNull(source.finish(id, end))
        assertNull(source.finish(id, end))
        val next = source.begin(Request.ALL)
        assertNotNull(source.completeRead(next, all.copy()))
        assertNull(source.finish(next, end))
    }

    @Test fun cachedSameSizeAndWrongChannel() {
        val source = owner(all)
        val id = source.begin(Request.ALL)
        val old = source.publish(id, all.copy())!!
        val next = source.begin(Request.ALL)
        assertNull(source.publish(next, all.copy(image = Replay(old.image))))
        source.event(all.copy(ocr = Replay(old.image)))
        assertNull(source.provider.begin(Request.ALL))
        assertNull(owner(all.copy(tree = Replay(old.tree))).provider.begin(Request.ALL))
        for (kind in Source.entries) {
            val other = owner(all)
            val current = other.begin(Request.ALL)
            val first = other.startReply()!!
            val replay = when (kind) {
                Source.TREE -> all.copy(tree = Replay(first.tree))
                Source.IMAGE -> all.copy(image = Replay(first.image))
                Source.OCR -> all.copy(ocr = Replay(first.ocr))
            }
            assertNull(other.publish(current, replay))
        }
    }

    @Test fun revocationAfterRead() {
        for (change in changes()) {
            val source = owner(all)
            val id = source.begin(Request.ALL)
            val reply = source.completeRead(id, all.copy())
            assertNotNull(reply)
            source.event(all.copy(screen = change))
            source.event(all)
            assertNull(source.finish(id, reply))
        }
        val source = owner()
        val id = source.begin()
        val reply = source.completeRead(id, frame.copy())
        source.stop()
        assertNull(source.finish(id, reply))
    }

    @Test fun exactCapacity() {
        val limit = all.copy(image = Generate(bytes = 1_048_576 - 128))
        val source = owner(limit)
        assertNotNull(source.publish(source.begin(Request.ALL), limit.copy()))
        assertNull(owner(limit.copy(tree = Generate(bytes = 65))).provider.begin(Request.ALL))
    }

    @Test fun currentTicketWithWrongAttribution() {
        for (fault in Fault.entries) for (bad in listOf(
            all.copy(tree = fault), all.copy(image = fault), all.copy(ocr = fault)
        )) {
            val early = owner(bad)
            early.tick(5)
            assertNull(early.provider.begin(Request.ALL))
            val source = owner(all)
            val id = source.begin(Request.ALL)
            source.tick(5)
            assertNull(source.publish(id, bad))
        }
    }
}
