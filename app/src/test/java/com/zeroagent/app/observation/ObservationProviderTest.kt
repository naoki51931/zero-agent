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
    private val frame = Frame(screen, region, tree(field))
    private fun owner(input: Frame = frame) = FakeOwner(screen, wanted, region, input)
    private fun FakeOwner.begin() = requireNotNull(provider.begin())

    @Test fun reobserve() {
        val source = owner(frame.copy(image = Sample(), ocr = Sample()))
        source.tick(5)
        val id = source.begin()
        source.tick(8)
        val result = requireNotNull(source.finish(id))
        assertSame(result, source.provider.current(id))
        assertEquals(listOf(5L, 8L, 1005L), listOf(result.started, result.completed, result.expires))
        assertSame(wanted, result.node.target)
        val evidence = listOf(result.tree, result.image!!, result.ocr!!)
        assertEquals(Source.entries, evidence.map { it.source })
        assertTrue(evidence.all { it.id === id && it.scope == region })
        assertNull(source.finish(id))
        val next = source.begin()
        assertNotSame(id, next)
        assertNull(source.provider.current(id))
        assertNull(source.finish(id))
        assertNotNull(source.finish(next))
    }

    @Test fun nativeAndWebWithoutLabelsOrViewIds() {
        for (rotation in listOf(0, 90, 180, 270)) for (app in App.entries) {
            val s = screen.copy(rotation = rotation, app = app,
                width = if (rotation == 90) 1920 else 1080, height = 1080)
            for (size in listOf(1, 501, 800, 1024)) {
                val nodes = Tree(List(size) { if (it == 0) field else field.copy(target = Target()) })
                val source = FakeOwner(s, wanted, region, frame.copy(screen = s, nodes = nodes))
                assertEquals(s, source.finish(source.begin())?.screen)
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
            assertNull(source.provider.begin())
            assertEquals(0, source.reads)
            source.event(frame)
            assertNull(source.finish(source.begin(), changed))
            assertEquals(1, source.reads)
            source.event(frame)
            val id = source.begin()
            assertNotNull(source.finish(id))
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
            assertNull(source.finish(old))
            assertNotNull(source.finish(fresh))
        }
    }

    @Test fun independentEndProbe() {
        for (bad in listOf(frame.copy(nodes = tree(field.copy(target = Target()))),
            frame.copy(region = region.copy(post = Target())),
            frame.copy(nodes = tree(field.copy(role = Role.BUTTON))),
            frame.copy(tree = Sample(bytes = 65)), frame.copy(image = Sample()))) {
            val source = owner()
            assertNull(source.finish(source.begin(), bad))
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
            assertNull(owner(frame.copy(nodes = nodes)).provider.begin())
        }
    }

    @Test fun noInference() {
        val old = owner().begin()
        val bad = Quality.entries.drop(1).map { Sample(it) } + listOf(Sample(stale = old),
            Sample(region = region.copy(post = Target())), Sample(region = region.copy(media = Target())),
            Sample(region = region.copy(area = Area(1, 1, 2, 2))), Sample(bytes = Long.MAX_VALUE),
            Sample(bytes = 0), Sample(bytes = -1))
        for (sample in bad) for (input in listOf(frame.copy(tree = sample),
            frame.copy(image = sample), frame.copy(ocr = sample))) assertNull(owner(input).provider.begin())
        for (input in listOf(frame.copy(tree = null, image = Sample()), frame.copy(tree = null, ocr = Sample()),
            frame.copy(tree = null, image = Sample(), ocr = Sample()),
            frame.copy(image = Sample(bytes = 1_048_576)))) assertNull(owner(input).provider.begin())
    }

    @Test fun issuerAndStop() {
        val source = owner()
        val other = owner()
        val id = source.begin()
        val foreign = other.begin()
        assertNull(source.finish(foreign))
        assertNull(source.finish(ObservationId()))
        assertNotNull(source.finish(id))
        assertNull(source.provider.current(foreign))
        source.stop()
        assertNull(source.provider.current(id))
        other.stop()
        other.event(frame)
        assertNull(other.finish(foreign))
        assertNull(other.provider.begin())
        assertEquals(1, other.reads)
    }

    @Test fun clockFaultsAndDeadline() {
        for (time in listOf(-1L, 9L, Long.MAX_VALUE, 1010L)) {
            val source = owner()
            source.tick(10)
            val id = source.begin()
            source.tick(time)
            assertNull(source.finish(id))
            if (time != 1010L) assertNull(source.provider.begin())
        }
        val source = owner()
        val id = source.begin()
        source.tick(999)
        assertNotNull(source.finish(id))
        source.tick(1000)
        assertNull(source.provider.current(id))
        val late = source.begin()
        source.tick(2000)
        val next = source.begin()
        assertNull(source.finish(late))
        assertNotNull(source.finish(next))
    }

    @Test fun viewportAndButton() {
        val button = field.copy(role = Role.BUTTON, focused = false)
        val source = owner(frame.copy(nodes = tree(button)))
        assertEquals(button, source.finish(source.begin())?.node)
        for (area in listOf(Area(-1, 0, 1, 1), Area(0, 0, 721, 1), Area(1, 1, 1, 2))) {
            val outside = region.copy(area = area)
            val input = frame.copy(region = outside, nodes = tree(button.copy(region = outside)))
            assertNull(FakeOwner(screen, wanted, outside, input).provider.begin())
        }
    }

    @Test fun concurrentRequests() {
        val source = owner()
        val gate = CountDownLatch(1)
        val tasks = List(2) {
            FutureTask { gate.await(); source.provider.begin() }.also { Thread(it).start() }
        }
        gate.countDown()
        val winner = tasks.mapNotNull { it.get() }.single()
        assertEquals(1, source.reads)
        assertNotNull(source.finish(winner))
    }
}
