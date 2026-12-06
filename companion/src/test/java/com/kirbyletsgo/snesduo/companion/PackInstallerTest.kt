package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PackInstallerTest {
    private val tmp: File = Files.createTempDirectory("install").toFile()
    private val packsDir = File(tmp, "packs")

    private fun manifest(id: String = "demo-pack", version: String = "1.0.0") =
        """{"id":"$id","version":"$version","formatVersion":3,"match":{"title":["X"]}}"""

    private val layout = """{"type":"text","text":"hi"}"""

    private fun zip(entries: Map<String, ByteArray>): File {
        val zip = File(tmp, "p${System.nanoTime()}.zip")
        ZipOutputStream(zip.outputStream()).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return zip
    }

    private fun zipText(vararg entries: Pair<String, String>) =
        zip(entries.associate { it.first to it.second.toByteArray() })

    private fun refused(zip: File, limits: PackInstaller.Limits = PackInstaller.Limits()): String =
        assertThrows(PackInstaller.InstallException::class.java) {
            PackInstaller.install(zip, packsDir, limits)
        }.message!!

    private fun install(manifest: String) =
        PackInstaller.install(zipText("manifest.json" to manifest, "layout.json" to layout), packsDir)

    @Test
    fun installsAPackAtTheRoot() {
        val m = PackInstaller.install(zipText("manifest.json" to manifest(), "layout.json" to layout), packsDir)
        assertEquals("demo-pack", m.id)
        assertTrue(File(packsDir, "demo-pack/layout.json").isFile)
        assertEquals(listOf("demo-pack"), packsDir.list()!!.toList())
    }

    @Test
    fun installsAPackInsideOneTopFolderAndSkipsMacJunk() {
        val m = PackInstaller.install(
            zipText(
                "my-pack/manifest.json" to manifest(),
                "my-pack/layout.json" to layout,
                "__MACOSX/my-pack/._layout.json" to "junk",
                "my-pack/._layout.json" to "junk"
            ),
            packsDir
        )
        assertEquals("demo-pack", m.id)
        assertTrue(File(packsDir, "demo-pack/manifest.json").isFile)
        assertFalse(File(packsDir, "demo-pack/._layout.json").exists())
    }

    @Test
    fun replacesAnInstalledPackOnlyWhenTheNewOneIsGood() {
        install(manifest(version = "1.0.0"))
        refused(zipText("manifest.json" to manifest(version = "2.0.0")))
        assertTrue(File(packsDir, "demo-pack/manifest.json").readText().contains("1.0.0"))
        install(manifest(version = "2.0.0"))
        assertTrue(File(packsDir, "demo-pack/manifest.json").readText().contains("2.0.0"))
        assertEquals(listOf("demo-pack"), packsDir.list()!!.toList())
    }

    @Test
    fun rejectsZipSlipAndOddNames() {
        val base = arrayOf("manifest.json" to manifest(), "layout.json" to layout)
        assertTrue(refused(zipText(*base, "../../escaped.txt" to "x")).contains("Unsafe"))
        assertTrue(refused(zipText(*base, "/abs.txt" to "x")).contains("Unsafe"))
        assertTrue(refused(zipText(*base, "a\\b.txt" to "x")).contains("Unsafe"))
        assertFalse(File(tmp, "escaped.txt").exists())
        assertEquals(emptyList<String>(), packsDir.list()?.toList().orEmpty())
    }

    @Test
    fun enforcesSizeLimits() {
        val small = PackInstaller.Limits(maxEntries = 3, maxEntryBytes = 100, maxTotalBytes = 150)
        val base = arrayOf("manifest.json" to manifest().toByteArray(), "layout.json" to layout.toByteArray())
        assertTrue(refused(zip(mapOf(*base, "big.bin" to ByteArray(101))), small).contains("too large"))
        assertTrue(
            refused(zip(mapOf(*base, "a.bin" to ByteArray(60), "b.bin" to ByteArray(60))), small.copy(maxEntries = 9))
                .contains("too large")
        )
        assertTrue(refused(zip(mapOf(*base, "a" to ByteArray(1), "b" to ByteArray(1))), small).contains("files"))
    }

    @Test
    fun explainsWhatIsMissingOrWrong() {
        assertTrue(refused(zipText("layout.json" to layout)).contains("manifest.json"))
        assertTrue(refused(zipText("manifest.json" to manifest())).contains("layout.json"))
        assertTrue(refused(zipText("manifest.json" to "{", "layout.json" to layout)).contains("manifest.json"))
        assertTrue(refused(File(tmp, "nope.zip").apply { writeText("not a zip") }).isNotEmpty())
    }
}
