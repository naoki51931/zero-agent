package com.zeroagent.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTransferTest {
    @Test fun encryptedPreferencesAreExcludedEvenIfDeviceTransferIgnoresAllowBackup() {
        val main = File("src/main")
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        val manifest = parser.parse(main.resolve("AndroidManifest.xml"))
        val app = manifest.getElementsByTagName("application").item(0).attributes
        val android = "http://schemas.android.com/apk/res/android"
        assertEquals("false", app.getNamedItemNS(android, "allowBackup").nodeValue)
        val ref = app.getNamedItemNS(android, "dataExtractionRules").nodeValue
        assertTrue(ref.startsWith("@xml/"))
        val rules = parser.parse(main.resolve("res/" + ref.drop(1) + ".xml"))
        val xpath = XPathFactory.newInstance().newXPath()
        val transfer = "/data-extraction-rules/device-transfer"
        assertEquals("1", xpath.evaluate("count($transfer/*)", rules))
        assertEquals("zero_agent_settings.xml",
            xpath.evaluate("$transfer/exclude[@domain='sharedpref']/@path", rules))
    }
}
