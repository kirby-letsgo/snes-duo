package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackInstallerReplaceTest {
    private val tmp: File = Files.createTempDirectory("replace").toFile()
    private val packsDir = File(tmp, "packs")

    private fun zip(version: String, text: String): File {
        val zip = File(tmp, "p${System.nanoTime()}.zip")
        ZipOutputStream(zip.outputStream()).use { zos ->
            fun put(name: String, body: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(body.toByteArray())
                zos.closeEntry()
            }
            put("manifest.json", """{"id":"demo","version":"$version","formatVersion":3,"match":{"title":["X"]}}""")
            put("layout.json", """{"type":"text","text":"$text"}""")
        }
        return zip
    }

    private fun installedText() = File(packsDir, "demo/layout.json").readText()

    @Test
    fun aRefusedReplaceKeepsTheInstalledPackAndCleansUp() {
        PackInstaller.install(zip("1.0.0", "old"), packsDir)
        var seen: Pair<String?, String>? = null
        val incomingZip = zip("2.0.0", "new")
        val result = PackInstaller.installIf(incomingZip, packsDir) { existingDir, existing, incomingDir, incoming ->
            seen = existing?.version to incoming.version
            assertEquals(File(packsDir, "demo"), existingDir)
            assertTrue(File(incomingDir, "manifest.json").isFile)
            false
        }
        assertNull(result)
        assertEquals("1.0.0" to "2.0.0", seen)
        assertTrue(installedText().contains("old"))
        assertTrue(packsDir.list().orEmpty().none { it.startsWith(".") }) // temp folder removed
    }

    @Test
    fun anAcceptedReplaceInstallsAndNothingInstalledIsReported() {
        val first = PackInstaller.installIf(zip("1.0.0", "a"), packsDir) { existingDir, existing, _, _ ->
            assertNull(existingDir)
            assertNull(existing)
            true
        }
        assertEquals("1.0.0", first?.version)
        assertEquals("1.1.0", PackInstaller.installIf(zip("1.1.0", "b"), packsDir) { _, _, _, _ -> true }?.version)
        assertTrue(installedText().contains("b"))
    }

    /** The policy runs under the install lock: an import started meanwhile waits until the decision is applied. */
    @Test
    fun thePolicyRunsUnderTheInstallLock() {
        PackInstaller.install(zip("1.0.0", "base"), packsDir)
        val order = Collections.synchronizedList(mutableListOf<String>())
        val deciding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val bundled = Thread {
            PackInstaller.installIf(zip("1.0.1", "bundled"), packsDir) { _, _, _, _ ->
                deciding.countDown()
                release.await(5, TimeUnit.SECONDS)
                order += "bundled decided"
                true
            }
        }
        bundled.start()
        assertTrue(deciding.await(5, TimeUnit.SECONDS))
        val import = Thread {
            PackInstaller.install(zip("9.0.0", "import"), packsDir)
            order += "import installed"
        }
        import.start()
        Thread.sleep(200) // the import must be blocked on the lock now
        order += "released"
        release.countDown()
        bundled.join(5_000)
        import.join(5_000)
        assertEquals(listOf("released", "bundled decided", "import installed"), order)
        assertTrue(installedText().contains("import")) // the later import wins, never the reverse
    }

    @Test
    fun aThrowingPolicyIsAnInstallException() {
        PackInstaller.install(zip("1.0.0", "old"), packsDir)
        val e = runCatching {
            PackInstaller.installIf(zip("2.0.0", "new"), packsDir) { _, _, _, _ -> error("boom") }
        }.exceptionOrNull()
        assertTrue(e is PackInstaller.InstallException)
        assertTrue(installedText().contains("old"))
    }
}
