package com.zeroagent.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SettingsEnvelopeWriterTest {
    @Test fun serializationFailureLeavesTruncatingDestinationUnopened() {
        val original = byteArrayOf(1, 2, 3)
        val destination = ByteArrayOutputStream().apply { write(original) }
        var opens = 0
        val failure = IllegalStateException("injected")
        val result = runCatching {
            writeSettingsEnvelope({ throw failure }) {
                opens++
                destination.reset()
                destination
            }
        }
        assertSame(failure, result.exceptionOrNull())
        assertEquals(0, opens)
        assertArrayEquals(original, destination.toByteArray())
    }

    @Test fun writesExactUtf8OnceAndCloses() {
        val events = mutableListOf<String>()
        val destination = object : ByteArrayOutputStream() {
            override fun close() { events.add("close") }
        }
        val json = """{"data":"例"}"""
        writeSettingsEnvelope({ events.add("serialize"); json }) {
            events.add("open")
            destination
        }
        assertEquals(listOf("serialize", "open", "close"), events)
        assertArrayEquals(json.toByteArray(Charsets.UTF_8), destination.toByteArray())
    }

    @Test fun unavailableDestinationKeepsExistingError() {
        val result = runCatching { writeSettingsEnvelope({ "{}" }) { null } }
        assertEquals("保存先を開けません", result.exceptionOrNull()?.message)
    }

    @Test fun closeFailurePropagates() {
        val failure = IOException("close")
        val result = runCatching {
            writeSettingsEnvelope({ "{}" }) {
                object : ByteArrayOutputStream() {
                    override fun close() = throw failure
                }
            }
        }
        assertSame(failure, result.exceptionOrNull())
    }
}
