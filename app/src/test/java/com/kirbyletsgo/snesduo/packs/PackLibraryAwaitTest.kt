package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

/** A launching game waits for the bundled install before reading the packs folder. */
class PackLibraryAwaitTest {
    @Test
    fun readsWaitForTheBundledInstall() {
        val tmp: File = Files.createTempDirectory("lib").toFile()
        var waits = 0
        val library =
            PackLibrary(File(tmp, "packs"), File(tmp, "data"), File(tmp, "cache"), awaitBundled = { waits++ })
        library.prepare(CompanionGame(0x12345678L, "T", "T", CartMap.LOROM, null))
        library.resolve(null, 0x12345678L, "T")
        library.fingerprint("demo")
        library.choicesFor(0x12345678L, "T")
        library.byId("demo")
        library.delete("demo")
        assertEquals("no bundled packs", library.reinstallBundled("demo")) // the default hook
        // prepare (2: it also resolves), resolve, fingerprint, choicesFor, byId, delete, reinstallBundled
        assertEquals(8, waits)
    }
}
