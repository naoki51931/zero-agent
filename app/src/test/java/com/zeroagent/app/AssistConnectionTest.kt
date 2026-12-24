package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class AssistConnectionTest {
    private val connection = AssistConnection()

    @Test fun unbindRevokesBeforeCleanupAndDestroyIsIdempotent() {
        assertFalse(connection.owns(null))
        var releases = 0
        lateinit var ticket: Any
        ticket = connection.connect {
            assertFalse(connection.owns(ticket))
            assertFalse(connection.seaArtStarted)
            releases++
        }
        connection.startSeaArt()
        assertTrue(connection.owns(ticket))
        connection.disconnect(ticket)
        connection.disconnect(ticket)
        assertEquals(1, releases)
    }

    @Test fun repeatedConnectWithSameCleanupReplacesGeneration() {
        var releases = 0
        val release = { releases += 1 }
        val first = connection.connect(release)
        connection.startSeaArt()
        val next = connection.connect(release)
        assertEquals(1, releases)
        assertFalse(connection.owns(first))
        assertTrue(connection.owns(next))
        assertFalse(connection.seaArtStarted)
    }

    @Test fun replacementAndLateTeardownInEitherOrder() {
        for (oldFirst in listOf(true, false)) {
            val log = mutableListOf<String>()
            val old = connection.connect { log.add("A") }
            val current = connection.connect { log.add("B") }
            connection.startSeaArt()
            connection.stop(old)
            if (oldFirst) connection.disconnect(old)
            assertTrue(connection.owns(current))
            assertTrue(connection.seaArtStarted)
            assertEquals(listOf("A"), log)
            connection.disconnect(current)
            if (!oldFirst) connection.disconnect(old)
            assertEquals(listOf("A", "B"), log)
            assertFalse(connection.owns(current))
        }
    }

    @Test fun stopKeepsPanelButRequiresFreshStart() {
        val ticket = connection.connect { fail("stop must keep the panel") }
        connection.startSeaArt()
        connection.stop(ticket)
        assertTrue(connection.owns(ticket))
        assertFalse(connection.seaArtStarted)
        connection.startSeaArt()
        assertTrue(connection.seaArtStarted)
    }
}
