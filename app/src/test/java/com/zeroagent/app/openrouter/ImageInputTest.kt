package com.zeroagent.app.openrouter

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageInputTest {
    private fun row(inputs: String, id: String = "p/m") =
        """{"id":"$id","name":"Vision","architecture":{"output_modalities":["image"],"input_modalities":$inputs}}"""

    private fun catalog(vararg rows: String) = JSONObject("""{"data":[${rows.joinToString()}]}""")

    @Test fun requiresSuccessfulFetchAndExactIdentity() {
        val root = catalog(row("""["text","image"]"""))
        assertEquals(ImageInput.SUPPORTED, imageInputFor(true, root, "p/m"))
        assertEquals(ImageInput.UNKNOWN, imageInputFor(false, root, "p/m"))
        assertEquals(ImageInput.UNKNOWN, imageInputFor(true, null, "p/m"))
        for (id in listOf("", "P/m", "p/m ", "p/m:free", "Vision")) {
            assertEquals(ImageInput.UNKNOWN, imageInputFor(true, root, id))
        }
        assertEquals(ImageInput.UNKNOWN, imageInputFor(true, root.put("error", true), "p/m"))
    }

    @Test fun inputEvidenceBelongsToOneRowOnly() {
        val no = row("""["text","audio","video","file"]""")
        val other = row("""["image"]""", "p/m:free")
        assertEquals(ImageInput.UNSUPPORTED, imageInputFor(true, catalog(other, no), "p/m"))
        val conflict = catalog(no, row("""["image"]"""))
        assertEquals(ImageInput.UNKNOWN, imageInputFor(true, conflict, "p/m"))
    }

    @Test fun invalidEvidenceIsUnknown() {
        for (value in listOf("null", "[]", "true", "\"image\"", """["image",1]""", """["IMAGE"]""", """["text","unknown"]""")) {
            assertEquals(value, ImageInput.UNKNOWN, imageInputFor(true, catalog(row(value)), "p/m"))
        }
        val missing = """{"id":"p/m","architecture":{"output_modalities":["image"]}}"""
        val numeric = row("""["image"]""").replace("\"p/m\"", "123")
        assertEquals(ImageInput.UNKNOWN, imageInputFor(true, catalog(numeric), "123"))
        assertEquals(ImageInput.UNKNOWN, imageInputFor(true, catalog(missing), "p/m"))
        assertEquals(ImageInput.UNKNOWN, imageInputFor(true, catalog(row("""["image"]""", " p/m")), "p/m"))
    }
}
