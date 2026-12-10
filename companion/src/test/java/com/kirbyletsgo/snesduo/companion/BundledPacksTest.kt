package com.kirbyletsgo.snesduo.companion

import com.kirbyletsgo.snesduo.companion.style.CssParser
import com.kirbyletsgo.snesduo.companion.style.CssValues
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every bundled pack under the repo's `packs/`:
 * - loads without problems or warnings;
 * - lives in a folder named after its id;
 * - matches exactly the expected headerless ROM CRC32s;
 * - asks for no permissions (Plan 5 ships no memory writes);
 * - ships a parseable sample snapshot;
 * - contains only text: JSON, Lua and CSS, with images only as `*.atlas.json` pixel atlases. No image file can
 *   carry art ripped from a game;
 * - authors no text below 12px, in its stylesheets or in the layout's inline `style`/`bindStyle`.
 */
class BundledPacksTest {
    private val root = File("../packs")

    /**
     * Pack id -> headerless ROM CRC32s. Only dumps whose CRC32 was computed from a ROM in app/roms are listed; other
     * revisions are matched by header title only (the chooser offers them as "may work").
     */
    private val expected = mapOf<String, List<Long>>(
        "zelda-alttp" to listOf(0x777AAC2FL),
        "chrono-trigger" to listOf(0x2D206BF7L),
        "super-metroid" to listOf(0xD63ED5F8L),
        "super-mario-world" to listOf(0xB19ED489L),
        "super-castlevania-4" to listOf(0xB64FFB12L),
        "super-mario-kart" to listOf(0xCD80DB86L),
        "super-mario-rpg" to listOf(0x1B8A0625L),
        "yoshis-island" to listOf(0xCF98DDAAL)
    )

    private fun packs(): List<File> = root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }

    @Test
    fun everyExpectedPackExists() {
        for (id in expected.keys) assertTrue("packs/$id is missing", File(root, id).isDirectory)
    }

    @Test
    fun crcsAreUniqueAcrossPacks() {
        val owners = HashMap<Long, String>()
        for (dir in packs()) {
            val crcs = PackManifest.parse(File(dir, "manifest.json").readText()).crc32s
            assertEquals("${dir.name} lists a CRC twice", crcs.size, crcs.toSet().size)
            for (crc in crcs) {
                val other = owners.put(crc, dir.name)
                assertTrue("CRC %08X is in both $other and ${dir.name}".format(crc), other == null)
            }
        }
    }

    @Test
    fun everyPackHasAHeaderTitle() {
        for (dir in packs()) {
            val titles = PackManifest.parse(File(dir, "manifest.json").readText()).titles
            assertTrue("${dir.name}: match.title needs the internal header title", titles.isNotEmpty())
        }
    }

    @Test
    fun everyPackIsExpected() {
        for (dir in packs()) assertTrue("unexpected packs/${dir.name}: add it to expected", dir.name in expected)
    }

    @Test
    fun packsLoadCleanly() {
        for (dir in packs()) {
            val result = PackLoader.load(dir)
            assertTrue("${dir.name}: $result", result is PackLoader.Result.Ok)
            val pack = (result as PackLoader.Result.Ok).pack
            assertEquals(dir.name, pack.manifest.id)
            assertEquals("${dir.name} warnings", emptyList<String>(), pack.warnings)
            assertEquals(dir.name, expected[dir.name], pack.manifest.crc32s)
            assertEquals("${dir.name} permissions", emptySet<String>(), pack.manifest.permissions)
            val sample = File(dir, "sample-snapshot.json")
            assertTrue("${dir.name}: sample-snapshot.json", sample.isFile)
            JsonTree.parseObject(sample.readText())
        }
    }

    @Test
    fun packsAreTextOnly() {
        for (dir in packs()) {
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                assertTrue("${dir.name}: ${f.name} is not allowed in a pack", f.extension in ALLOWED)
            }
            File(dir, "assets").walkTopDown().filter { it.isFile }.forEach { f ->
                assertTrue("${dir.name}: assets/${f.name} must be a *.atlas.json", f.name.endsWith(PixelAtlas.SUFFIX))
            }
        }
    }

    /** Legibility (Decision 6): packs are scaled down ~12% on the Thor, so no authored text is below 12px. */
    @Test
    fun fontsAreAtLeast12px() {
        for (dir in packs()) {
            fun check(where: String, value: String) {
                val px = CssValues.px(value)
                assertTrue(
                    "${dir.name}/$where: font-size $value (use px, at least ${MIN_FONT_PX.toInt()}px)",
                    px != null && px >= MIN_FONT_PX
                )
            }
            val manifest = PackManifest.parse(File(dir, "manifest.json").readText())
            for (path in manifest.styleFiles) {
                val sheet = CssParser.parse(File(dir, path).readText(), sourceName = path)
                sheet.rules.flatMap { it.declarations }
                    .filter { it.property == "font-size" }
                    .forEach { check(path, it.value) }
            }
            // Inline `style` (and legacy `size`) and `bindStyle` in the layout count too.
            for (widget in allWidgets(LayoutParser.parse(File(dir, manifest.layoutFile).readText()))) {
                widget.meta.inline
                    .filter { it.property == "font-size" }
                    .forEach { check(manifest.layoutFile, it.value) }
                widget.meta.bindStyle["font-size"]?.let { template ->
                    assertFalse("${dir.name}: bound font-size '$template' can't be checked", '{' in template)
                    check(manifest.layoutFile, template)
                }
            }
        }
    }

    private fun allWidgets(widget: Widget): Sequence<Widget> = sequence {
        yield(widget)
        val children = when (widget) {
            is Widget.Column -> widget.children
            is Widget.Row -> widget.children
            is Widget.Box -> widget.children
            is Widget.Button -> widget.children
            is Widget.Tabs -> widget.tabs.map { it.child }
            is Widget.Pages -> widget.pages.map { it.child }
            is Widget.ItemList -> listOf(widget.template)
            else -> emptyList()
        }
        for (child in children) yieldAll(allWidgets(child))
    }

    private companion object {
        val ALLOWED = setOf("json", "lua", "css")
        const val MIN_FONT_PX = 12f
    }
}
