package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.PackInstaller
import com.kirbyletsgo.snesduo.companion.PackStore
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledPacksTest {
    private val tmp: File = Files.createTempDirectory("bundled").toFile()
    private val assets = File(tmp, "assets").apply { mkdirs() }
    private val packsDir = File(tmp, "packs")
    private val stateFile = File(tmp, "bundled-packs.json")
    private val brokenStreams = mutableSetOf<String>()

    private fun zipPack(file: File, id: String, version: String, text: String) {
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(path: String, body: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put("manifest.json", """{"id":"$id","version":"$version","formatVersion":3,"match":{"title":["X"]}}""")
            put("layout.json", """{"type":"text","text":"$text"}""")
        }
    }

    private fun bundle(id: String, version: String, text: String) = zipPack(File(assets, "$id.zip"), id, version, text)

    private fun bundled(versionCode: Long = 1) = BundledPacks(
        names = { assets.list().orEmpty().toList() },
        open = { path ->
            val name = path.removePrefix("${BundledPacks.ASSET_DIR}/")
            check(name !in brokenStreams) { "stream for $name broke" }
            File(assets, name).inputStream()
        },
        packsDir = packsDir,
        cacheDir = File(tmp, "cache"),
        stateFile = stateFile,
        versionCode = versionCode
    )

    private fun installed(id: String) = PackStore(packsDir).byId(id)

    private fun installedText(id: String) = File(packsDir, "$id/layout.json").readText()

    private fun importPack(id: String, version: String, text: String) {
        val zip = File(tmp, "import-${System.nanoTime()}.zip")
        zipPack(zip, id, version, text)
        PackInstaller.install(zip, packsDir)
    }

    @Test
    fun installsMissingPacksAndSkipsAnUnchangedSecondRun() {
        bundle("demo", "1.0.0", "a")
        assertEquals(listOf("demo"), bundled().installNewer().installed)
        assertEquals("1.0.0", installed("demo")?.version)
        val again = bundled().installNewer()
        assertTrue(again.skipped)
        assertEquals(emptyList<String>(), again.installed)
        assertFalse(bundled(versionCode = 2).installNewer().skipped) // an app update re-checks
    }

    @Test
    fun anUntouchedCopyFollowsTheApkWithoutAVersionBump() {
        bundle("demo", "1.0.0", "a")
        bundled().installNewer()
        bundle("demo", "1.0.0", "b") // same version, new content
        assertEquals(listOf("demo"), bundled().installNewer().installed)
        assertTrue(installedText("demo").contains("\"b\""))
    }

    @Test
    fun aPlayersOwnCopyIsReplacedOnlyByAStrictlyNewerVersion() {
        bundle("demo", "1.0.0", "a")
        bundled().installNewer()
        importPack("demo", "1.0.0", "mine") // the player replaced it: fingerprint differs from the bundled one
        bundle("demo", "1.0.0", "c")
        assertEquals(emptyList<String>(), bundled().installNewer().installed)
        assertTrue(installedText("demo").contains("mine"))
        bundle("demo", "1.1.0", "d")
        assertEquals(listOf("demo"), bundled().installNewer().installed)
        assertTrue(installedText("demo").contains("\"d\""))
    }

    @Test
    fun aNewerImportIsKept() {
        importPack("demo", "9.0.0", "mine")
        bundle("demo", "1.1.0", "bundled")
        assertEquals(emptyList<String>(), bundled().installNewer().installed)
        assertEquals("9.0.0", installed("demo")?.version)
    }

    @Test
    fun aBrokenBundleIsReportedAndTheRestStillInstall() {
        File(assets, "a-not-a-zip.zip").writeText("not a zip")
        // An entry name that isn't valid UTF-8: ZipInputStream throws IllegalArgumentException for it.
        ZipOutputStream(File(assets, "b-bad-name.zip").outputStream(), StandardCharsets.ISO_8859_1).use { zip ->
            zip.putNextEntry(ZipEntry("ÿmanifest.json"))
            zip.write("{}".toByteArray())
            zip.closeEntry()
        }
        bundle("c-stream", "1.0.0", "x")
        brokenStreams += "c-stream.zip" // open() throws a RuntimeException for this one
        bundle("demo", "1.0.0", "a")
        val result = bundled().installNewer()
        assertEquals(listOf("demo"), result.installed)
        assertEquals(setOf("a-not-a-zip.zip", "b-bad-name.zip", "c-stream.zip"), result.failed.keys)
        assertFalse(bundled().installNewer().skipped) // failed bundles are retried on the next start
    }

    /** Zips [dir]'s files (without the sample snapshot) the way the Gradle task does. */
    private fun zipDir(dir: File, zipFile: File) {
        val files = dir.walkTopDown().filter { it.isFile && it.name != "sample-snapshot.json" }
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            for (f in files) {
                zip.putNextEntry(ZipEntry(f.relativeTo(dir).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** The real packs, zipped the way the Gradle task does, all install. */
    @Test
    fun theRepoPacksInstall() {
        val dirs = File("../packs").listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }
        assertTrue("expected 8 packs, found ${dirs.size}", dirs.size >= 8)
        for (dir in dirs) zipDir(dir, File(assets, "${dir.name}.zip"))
        val result = bundled().installNewer()
        assertEquals(result.failed.toString(), emptyMap<String, String>(), result.failed)
        assertEquals(dirs.map { it.name }, result.installed.sorted())
    }

    @Test
    fun aDeletedBundledPackStaysDeletedUntilReinstalled() {
        bundle("demo", "1.0.0", "a")
        bundled().installNewer()
        File(packsDir, "demo").deleteRecursively() // the player deleted it
        bundle("demo", "1.0.1", "b") // even a newer bundle doesn't bring it back
        assertEquals(emptyList<String>(), bundled(versionCode = 2).installNewer().installed)
        assertFalse(File(packsDir, "demo").exists())
        assertEquals(setOf("demo"), BundledState.read(stateFile).deleted)
        assertTrue(bundled(versionCode = 2).installNewer().skipped) // nothing changed since: skipped
        assertEquals(null, bundled(versionCode = 2).reinstall("demo")) // from the chooser
        assertTrue(installedText("demo").contains("\"b\""))
        assertEquals(emptySet<String>(), BundledState.read(stateFile).deleted)
    }

    @Test
    fun anInterruptedSwapIsRecoveredNotTakenForADeletion() {
        bundle("demo", "1.0.0", "a")
        bundled().installNewer()
        // The process died mid-swap: the installed copy sits aside as .old-*, with no live folder.
        File(packsDir, "demo").renameTo(File(packsDir, ".old-1234"))
        val result = bundled(versionCode = 2).installNewer()
        assertTrue(File(packsDir, "demo").isDirectory)
        assertEquals(emptySet<String>(), BundledState.read(stateFile).deleted)
        assertEquals(emptyMap<String, String>(), result.failed)
    }

    @Test
    fun reinstallAndInstallNewerNeverLoseEachOthersState() {
        bundle("a", "1.0.0", "a1")
        bundle("b", "1.0.0", "b1")
        bundled().installNewer()
        File(packsDir, "b").deleteRecursively()
        bundled(versionCode = 2).installNewer() // b is now recorded as deleted
        bundle("a", "1.0.0", "a2") // new content for a
        repeat(20) { round ->
            val reinstall = Thread { bundled(versionCode = 3L + round).reinstall("b") }
            val install = Thread { bundled(versionCode = 3L + round).installNewer() }
            reinstall.start()
            install.start()
            reinstall.join(10_000)
            install.join(10_000)
            val state = BundledState.read(stateFile)
            assertEquals("round $round", emptySet<String>(), state.deleted) // reinstall's change survived
            assertTrue("round $round", installedText("a").contains("a2")) // installNewer's change survived
            assertEquals(
                "round $round",
                PackLibrary.fingerprintDir(File(packsDir, "a")),
                state.installed["a"]
            )
            File(packsDir, "b").deleteRecursively() // set up the next round
            bundled(versionCode = 3L + round).installNewer()
        }
    }

    @Test
    fun aStateWriteFailureStillReportsTheInstalls() {
        val blocker = File(tmp, "not-a-folder").apply { writeText("x") }
        bundle("demo", "1.0.0", "a")
        val result = BundledPacks(
            names = { assets.list().orEmpty().toList() },
            open = { path -> File(assets, path.removePrefix("${BundledPacks.ASSET_DIR}/")).inputStream() },
            packsDir = packsDir,
            cacheDir = File(tmp, "cache"),
            stateFile = File(blocker, "bundled-packs.json"), // its "folder" is a file: the write fails
            versionCode = 1
        ).installNewer()
        assertEquals(listOf("demo"), result.installed)
        assertTrue(result.stateError != null)
        assertEquals(emptyMap<String, String>(), result.failed)
    }

    /** A run whose state file can't be written. */
    private fun unrecorded() = BundledPacks(
        names = { assets.list().orEmpty().toList() },
        open = { path -> File(assets, path.removePrefix("${BundledPacks.ASSET_DIR}/")).inputStream() },
        packsDir = packsDir,
        cacheDir = File(tmp, "cache"),
        stateFile = File(File(tmp, "blocker").apply { writeText("x") }, "bundled-packs.json"),
        versionCode = 1
    )

    @Test
    fun anUnrecordedInstallIsAdoptedAndStillFollowsTheApk() {
        bundle("demo", "1.0.0", "a")
        assertTrue(unrecorded().installNewer().stateError != null) // installed, but never recorded
        assertEquals(emptyList<String>(), bundled().installNewer().installed) // identical: adopted, not reinstalled
        assertEquals(PackLibrary.fingerprintDir(File(packsDir, "demo")), BundledState.read(stateFile).installed["demo"])
        bundle("demo", "1.0.0", "fixed") // a same-version content fix
        assertEquals(listOf("demo"), bundled().installNewer().installed)
        assertTrue(installedText("demo").contains("fixed"))
    }

    @Test
    fun anAdoptedPackThatIsDeletedStaysDeleted() {
        bundle("demo", "1.0.0", "a")
        unrecorded().installNewer()
        bundled().installNewer() // adopted
        File(packsDir, "demo").deleteRecursively()
        bundle("demo", "1.1.0", "b")
        assertEquals(emptyList<String>(), bundled(versionCode = 2).installNewer().installed)
        assertFalse(File(packsDir, "demo").exists())
        assertEquals(setOf("demo"), BundledState.read(stateFile).deleted)
    }
}
