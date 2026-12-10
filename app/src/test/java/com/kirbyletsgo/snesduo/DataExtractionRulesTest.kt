package com.kirbyletsgo.snesduo

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Android 12+ transfers only the saves to a new device and backs nothing up to the cloud. */
class DataExtractionRulesTest {
    private val rules = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/xml/data_extraction_rules.xml")).documentElement

    private fun section(name: String) = rules.getElementsByTagName(name).item(0) as Element

    private fun entries(section: Element, tag: String): List<Pair<String, String>> {
        val nodes = section.getElementsByTagName(tag)
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .map { it.getAttribute("domain") to it.getAttribute("path") }
    }

    @Test fun `device transfer carries only the saves`() {
        val transfer = section("device-transfer")
        assertEquals(listOf("file" to "saves/"), entries(transfer, "include"))
        assertTrue(entries(transfer, "exclude").isEmpty())
    }

    @Test fun `cloud backup carries nothing`() {
        val cloud = section("cloud-backup")
        assertTrue(entries(cloud, "include").isEmpty())
        val domains = entries(cloud, "exclude").map { it.first }.toSet()
        val all = setOf("root", "file", "database", "sharedpref", "external")
        assertTrue(domains.containsAll(all + all.filter { it != "external" }.map { "device_$it" }))
    }

    @Test fun `the manifest uses these rules`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/full_backup_content\""))
        val old = File("src/main/res/xml/full_backup_content.xml").readText()
        assertTrue(!old.contains("<include"))
    }
}
