package com.kirbyletsgo.snesduo.companion

import com.kirbyletsgo.snesduo.companion.style.CssParser
import com.kirbyletsgo.snesduo.companion.style.Stylesheet
import java.io.File
import java.io.IOException

/** What's wrong with a pack, for the companion's problem card: the pack-relative [file] and a readable [message]. */
data class PackProblem(val file: String, val message: String)

/**
 * A pack ready to show: parsed manifest, layout and stylesheets, and its script's raw file bytes (null without one;
 * not decoded: the Lua engine takes main.lua as bytes).
 */
class LoadedPack(
    val manifest: PackManifest,
    val dir: File,
    val layout: Widget,
    val styles: List<Stylesheet>,
    val script: ByteArray?,
    /** Layout/CSS problems that were skipped (logged for pack authors, not shown). */
    val warnings: List<String>,
    /** The pack's `assets/<name>.atlas.json` sheets by name. */
    val atlases: Map<String, PixelAtlas> = emptyMap()
)

/**
 * Reads an installed (or just-extracted) pack folder. Fails on the first problem: unreadable or invalid manifest,
 * missing or invalid layout, missing stylesheet or script. CSS is forgiving like a browser's: bad rules become
 * warnings, not failures. Does file IO: call off the main thread.
 */
object PackLoader {
    sealed interface Result {
        data class Ok(val pack: LoadedPack) : Result

        data class Failed(val problem: PackProblem) : Result
    }

    private const val MANIFEST = "manifest.json"
    private const val ASSETS = "assets"

    /** Carries the first problem out of [loadOrFail]. */
    private class ProblemException(val problem: PackProblem, cause: Throwable? = null) :
        Exception(problem.message, cause)

    fun load(dir: File): Result = try {
        Result.Ok(loadOrFail(dir))
    } catch (e: ProblemException) {
        Result.Failed(e.problem)
    }

    private fun loadOrFail(dir: File): LoadedPack {
        val manifestText = read(dir, MANIFEST)
        val manifest = parsing(MANIFEST) {
            try {
                PackManifest.parse(manifestText)
            } catch (e: PackManifest.InvalidManifestException) {
                fail(MANIFEST, e.message ?: "invalid")
            }
        }
        val layoutText = read(dir, manifest.layoutFile)
        val layout = parsing(manifest.layoutFile) {
            try {
                LayoutParser.parseWithWarnings(layoutText)
            } catch (e: LayoutParser.InvalidLayoutException) {
                fail(manifest.layoutFile, e.message ?: "invalid")
            }
        }
        val warnings = layout.warnings.map { "${manifest.layoutFile}: ${it.message}" }.toMutableList()
        val styles = manifest.styleFiles.map { path ->
            val baseDir = file(dir, path).parentFile
            val text = read(dir, path)
            val sheet = parsing(path) { CssParser.parse(text, baseDir = baseDir, packDir = dir, sourceName = path) }
            warnings += sheet.warnings.map { "$path: ${it.message}" }
            sheet
        }
        val script = manifest.scriptFile?.let { path -> readBytes(dir, path) }
        return LoadedPack(manifest, dir, layout.root, styles, script, warnings, loadAtlases(dir))
    }

    /**
     * Every `assets/<name>.atlas.json`, parsed; a bad name or sheet is a problem naming the file. The limits
     * ([PixelAtlas.MAX_ATLASES] sheets, [PixelAtlas.MAX_FILE_BYTES] each, [PixelAtlas.MAX_PIXELS] pixels in all) are
     * checked before anything big is read or allocated.
     */
    private fun loadAtlases(dir: File): Map<String, PixelAtlas> {
        val files = File(dir, ASSETS).listFiles { f -> f.isFile && f.name.endsWith(PixelAtlas.SUFFIX) }.orEmpty()
            .sortedBy { it.name }
        if (files.size > PixelAtlas.MAX_ATLASES) {
            fail(
                "$ASSETS/${files[PixelAtlas.MAX_ATLASES].name}",
                "a pack has at most ${PixelAtlas.MAX_ATLASES} atlases"
            )
        }
        var pixelsLeft = PixelAtlas.MAX_PIXELS
        return files.associate { file ->
            val path = "$ASSETS/${file.name}"
            val name = file.name.removeSuffix(PixelAtlas.SUFFIX)
            if (!PixelAtlas.isValidName(name)) fail(path, "atlas names are 1-32 of a-z, 0-9 and '-'")
            if (file.length() > PixelAtlas.MAX_FILE_BYTES) {
                fail(path, "atlases are at most ${PixelAtlas.MAX_FILE_BYTES / 1024} KB")
            }
            val text = read(dir, path)
            val atlas = parsing(path) {
                try {
                    PixelAtlas.parse(text, pixelsLeft)
                } catch (e: PixelAtlas.InvalidAtlasException) {
                    fail(path, e.message ?: "invalid")
                }
            }
            pixelsLeft -= atlas.pixels
            name to atlas
        }
    }

    /**
     * Runs [parse] over the untrusted pack file [file]. Whatever a parser throws unexpectedly (a JSONException, any
     * other RuntimeException, or a StackOverflowError from absurdly deep nesting) becomes a problem naming the file
     * instead of crashing the app. [ProblemException] is a checked exception, so it passes through untouched.
     */
    @Suppress("TooGenericExceptionCaught") // see KDoc: a crash parsing a pack file is the file's problem
    private inline fun <T> parsing(file: String, parse: () -> T): T = try {
        parse()
    } catch (e: RuntimeException) {
        fail(file, e.message ?: e.javaClass.simpleName, e)
    } catch (e: StackOverflowError) {
        fail(file, "nested too deeply", e)
    }

    private fun fail(file: String, message: String, cause: Throwable? = null): Nothing =
        throw ProblemException(PackProblem(file, message), cause)

    /** A pack file, only if it resolves inside [dir]; a missing one is a problem naming [path]. */
    private fun file(dir: File, path: String): File =
        CssParser.resolveUrl(path, dir, dir)?.takeIf { it.isFile } ?: fail(path, "missing")

    private fun read(dir: File, path: String): String = String(readBytes(dir, path), Charsets.UTF_8)

    private fun readBytes(dir: File, path: String): ByteArray {
        val file = file(dir, path)
        return try {
            file.readBytes()
        } catch (e: IOException) {
            fail(path, "unreadable (${e.message})")
        }
    }
}
