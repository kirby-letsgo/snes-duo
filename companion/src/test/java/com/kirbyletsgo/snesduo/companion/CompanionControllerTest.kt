package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionControllerTest {
    private val builtIn = PackStyles.builtInFrom(File("src/main/assets/companion/default.css").readText())

    private fun pack(layout: String, script: String? = null): LoadedPack {
        val dir = Files.createTempDirectory("pack").toFile()
        val scriptEntry = if (script != null) ""","script":"main.lua"""" else ""
        File(dir, "manifest.json").writeText(
            """{"id":"p","name":"P","formatVersion":3,"match":{"title":["X"]}$scriptEntry}"""
        )
        File(dir, "layout.json").writeText(layout)
        script?.let { File(dir, "main.lua").writeText(it) }
        return (PackLoader.load(dir) as PackLoader.Result.Ok).pack
    }

    @Test
    fun startsWithAMessage() {
        val c = CompanionController(builtIn)
        assertTrue(c.content is CompanionController.Content.Message)
        assertNull(c.tree)
    }

    @Test
    fun showsAPackAndAppliesSnapshots() {
        val c = CompanionController(builtIn)
        c.showPack(pack("""{"type":"text","text":"HP {hp}"}"""))
        c.update(mapOf("hp" to 42L))
        assertEquals("HP 42", c.tree!!.root.text)
    }

    @Test
    fun forwardsUiChangesAndCalls() {
        val c = CompanionController(builtIn)
        c.showPack(
            pack(
                """{"type":"button","text":"Go",
                   "onClick":[{"set":{"picked":1}},{"call":"go","args":["{@index}",2]}]}"""
            )
        )
        var ui: Map<String, Any?>? = null
        var call: Pair<String, List<Any?>>? = null
        c.onUiChange = { ui = it }
        c.onCall = { name, args -> call = name to args }
        c.tree!!.tap(c.tree!!.root)
        // Layout numbers arrive as Long (JsonTree).
        assertEquals(1L, ui!!["picked"])
        assertEquals("go", call!!.first)
        assertEquals(2L, call!!.second[1])
    }

    @Test
    fun appliesScriptActionResults() {
        val c = CompanionController(builtIn)
        c.showPack(pack("""{"type":"text","text":"{ui.message}"}"""))
        c.applyScriptResult(mapOf("set" to mapOf("message" to "done")))
        assertEquals("done", c.tree!!.root.text)
    }

    @Test
    fun showsProblemsAndScriptFailures() {
        val c = CompanionController(builtIn)
        c.showProblem("P", PackProblem("layout.json", "missing"))
        assertEquals(PackProblem("layout.json", "missing"), (c.content as CompanionController.Content.Problem).problem)
        c.showPack(pack("""{"type":"text","text":"x"}"""))
        assertNull(c.scriptFailure)
        c.showScriptFailure(ScriptFailure("boom", paused = true))
        assertEquals(ScriptFailure("boom", true), c.scriptFailure)
        c.showPack(pack("""{"type":"text","text":"y"}"""))
        assertNull(c.scriptFailure) // a new pack starts clean
    }

    @Test
    fun ignoresSnapshotsWithoutAPack() {
        val c = CompanionController(builtIn)
        c.update(mapOf("hp" to 1L))
        c.applyScriptResult(mapOf("set" to mapOf("a" to 1)))
        assertTrue(c.content is CompanionController.Content.Message)
    }

    @Test
    fun tracksTextEditingForTheHost() {
        val c = CompanionController(builtIn)
        val seen = mutableListOf<Boolean>()
        c.onTextFocus = { seen += it }
        c.textFocusChanged(true)
        assertTrue(c.isEditingText)
        c.textFocusChanged(false)
        assertEquals(false, c.isEditingText)
        assertEquals(listOf(true, false), seen)
    }

    @Test
    fun textEditingEndsWithItsHostOrNewContent() {
        val c = CompanionController(builtIn)
        val hook: (Boolean) -> Unit = {}
        c.onTextFocus = hook
        c.textFocusChanged(true)
        c.releaseTextFocus {} // not the installed hook: ignored
        assertTrue(c.isEditingText)
        c.releaseTextFocus(hook)
        assertEquals(false, c.isEditingText)
        c.textFocusChanged(true)
        c.showMessage("t", "b")
        assertEquals(false, c.isEditingText)
        c.textFocusChanged(true)
        c.showPack(pack("""{"type":"text","text":"x"}"""))
        assertEquals(false, c.isEditingText)
    }

    @Test
    fun aNoticeShowsOverThePackUntilNewContent() {
        val c = CompanionController(builtIn)
        c.showPack(pack("""{"type":"text","text":"x"}"""))
        c.showNotice("made for another version")
        assertEquals("made for another version", c.notice)
        c.showMessage("t", "b")
        assertNull(c.notice)
    }
}
