package com.kirbyletsgo.snesduo.player.companion

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.companion.runtime.ScriptResult
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The demo pack through the real JNI sandbox (`NativeScript`), the way the player runs it. On a device or emulator:
 *   ./gradlew :app:connectedDebugAndroidTest
 * No game is loaded, so `mem.*` reads the emulator's idle work RAM; the demo pack treats it as data only.
 */
@RunWith(AndroidJUnit4::class)
class NativePackScriptHostTest {
    private lateinit var packDir: File
    private val host = NativePackScriptHost

    @Before fun copyDemoPack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        packDir = File(instrumentation.targetContext.cacheDir, "demo-pack-test").apply {
            deleteRecursively()
            mkdirs()
        }
        for (name in assets.list(ASSET_DIR).orEmpty()) {
            assets.open("$ASSET_DIR/$name").use { input -> File(packDir, name).outputStream().use(input::copyTo) }
        }
    }

    @After fun unload() = host.unload()

    private fun load(store: Map<String, Any?> = emptyMap()): String? =
        host.load(File(packDir, "main.lua").readBytes(), packDir, CartMap.LOROM, store)

    private fun ok(result: ScriptResult): String {
        assertTrue("$result", result is ScriptResult.Ok)
        return (result as ScriptResult.Ok).json.orEmpty()
    }

    @Test fun loadsTheDemoPackFromItsBytesAndTicks() {
        assertNull(load())
        val snapshot = ok(host.update(120))
        assertTrue(snapshot, snapshot.contains("\"frame\":120"))
        assertTrue(snapshot, snapshot.contains("\"name\":\"Apple\""))
    }

    @Test fun seedsTheStoreAndHandsBackChanges() {
        assertNull(load(mapOf("counts" to 5L, "ignored" to listOf(1))))
        assertTrue(ok(host.update(1)).contains("\"counts\":5"))
        assertNull(host.takeStore()) // seeding isn't a change
        assertTrue(ok(host.action("count", emptyList(), CompanionRuntime.DEFAULT_DENY)).contains("Counted 6"))
        val store = host.takeStore().orEmpty()
        assertTrue(store, store.contains("\"counts\":6"))
    }

    @Test fun passesUiAndArgumentsAndRefusesWritesWithTheReason() {
        assertNull(load())
        assertNull(host.setUi(mapOf("page" to "items", "n" to 3, "on" to true, "x" to 1.5f)))
        val refused = ok(host.action("poke", listOf(1), CompanionRuntime.DEFAULT_DENY))
        assertTrue(refused, refused.contains("Not changed: ${CompanionRuntime.DEFAULT_DENY}"))
        val missing = host.action("nope", emptyList(), CompanionRuntime.DEFAULT_DENY)
        assertTrue("$missing", missing is ScriptResult.Failed)
    }

    @Test fun unloadIsIdempotentAndSafeAfterAFailedLoad() {
        val error = host.load("this is not lua".toByteArray(), packDir, CartMap.LOROM, emptyMap())
        assertTrue(error.orEmpty(), !error.isNullOrEmpty())
        host.unload()
        host.unload()
        assertNull(load())
        host.unload()
        host.unload()
        val after = host.update(2)
        assertTrue("$after", after is ScriptResult.Failed)
        assertEquals("no script loaded", (after as ScriptResult.Failed).message)
    }

    private companion object {
        const val ASSET_DIR = "demo-pack"
    }
}
