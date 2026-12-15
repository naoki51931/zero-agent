package com.zeroagent.app.openrouter

import org.junit.Assert.*
import org.junit.Test

class ModelCatalogTest {
    private val id = "p/m"
    private fun row(inputs: String, model: String = id) =
        """{"id":"$model","name":"Vision","architecture":{"output_modalities":["image"],"input_modalities":$inputs}}"""
    private val yes = row("""["text","image"]""")
    private val no = row("""["text","audio","file","video"]""")
    private fun body(vararg rows: String) = """{"data":[${rows.joinToString()}]}"""
    private fun parse(text: String, selected: String? = id) = manualCatalog(text, selected, 200, false)

    @Test fun exactInputOnly() {
        assertEquals(Evidence(Listing.PRESENT, ImageInput.SUPPORTED), parse(body(yes)).evidence)
        val other = row("""["image"]""", "p/m:free")
        assertEquals(Evidence(Listing.PRESENT, ImageInput.UNSUPPORTED), parse(body(other, no)).evidence)
        for (selected in listOf("Vision", "P/m", "p/m:free")) {
            assertEquals(Evidence(Listing.ABSENT), parse(body(yes), selected).evidence)
        }
        for (selected in listOf(null, "", "p/m ")) assertEquals(Evidence(), parse(body(yes), selected).evidence)
    }

    @Test fun badMetadataDoesNotEraseListing() {
        for (value in listOf("null", "[]", "true", "123", """"image"""", """["image",1]""",
            """["IMAGE"]""", """["text","unknown"]""", """["image","image"]""")) {
            assertEquals(value, Evidence(Listing.PRESENT), parse(body(row(value))).evidence)
        }
        assertEquals(Evidence(Listing.PRESENT),
            parse(body("""{"id":"p/m","architecture":{"output_modalities":["image"]}}""")).evidence)
    }

    @Test fun rejectIncompleteEvenAfterMatch() {
        for (text in listOf("invalid", "{}", body(), body(yes, no), body(yes, "{}"), body("null"),
            body("""{"id":123}"""), body("""{"id":" "}"""), body("""{"id":" p/m"}"""),
            body(yes) + " trailing", body(yes, """{"id":"bad id"}"""))) {
            assertTrue(text, runCatching { parse(text) }.isFailure)
        }
        for (flag in listOf(""""error":null""", """"has_more":true""", """"has_more":"false"""",
            """"next":1""", """"next_cursor":"x"""", """"total":2""", """"total":"1"""")) {
            assertTrue(flag, runCatching { parse("""{"data":[$yes],$flag}""") }.isFailure)
        }
        for (code in listOf(206, 401, 500)) {
            assertTrue(runCatching { manualCatalog(body(yes), id, code, false) }.isFailure)
        }
        assertTrue(runCatching { manualCatalog(body(yes), id, 200, true) }.isFailure)
    }

    @Test fun newestWinsIncludingFailureAndStartup() {
        val loads = CatalogLoads()
        val startup = loads.begin(id, false)
        val first = loads.begin(id, true)
        val second = loads.begin(id, true)
        val current = loads.begin(id, true)
        val seen = mutableListOf<Evidence?>()
        fun finish(request: CatalogLoads.Request, result: Catalog?) {
            loads.finish(request, id, result) { _, notice -> seen.add(notice) }
        }
        finish(first, parse(body(yes)))
        finish(current, parse(body(no)))
        finish(startup, parse(body(yes)))
        finish(second, null)
        assertEquals(listOf(Evidence(Listing.PRESENT, ImageInput.UNSUPPORTED)), seen)
        val slow = loads.begin(id, true)
        finish(loads.begin(id, true), null)
        finish(slow, parse(body(yes)))
        assertEquals(2, seen.size)
        assertEquals(Evidence(), seen.last())
    }

    @Test fun startupBlankAndSelectionChangesHideBothFields() {
        val loads = CatalogLoads()
        val seen = mutableListOf<Evidence?>()
        fun finish(request: CatalogLoads.Request, current: String) {
            loads.finish(request, current, parse(body(yes))) { _, notice -> seen.add(notice) }
        }
        finish(loads.begin(id, false), id)
        finish(loads.begin("", true), "")
        finish(loads.begin(id, true), "other")
        val request = loads.begin(id, true)
        loads.selectionChanged()
        loads.selectionChanged()
        finish(request, id)
        assertEquals(listOf(null, null, null, null), seen)
    }
}
