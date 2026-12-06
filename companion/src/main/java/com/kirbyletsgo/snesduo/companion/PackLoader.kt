package com.kirbyletsgo.snesduo.companion

import com.kirbyletsgo.snesduo.companion.style.CssParser
import com.kirbyletsgo.snesduo.companion.style.Stylesheet
import java.io.File
import java.io.IOException
import org.json.JSONException

/** What's wrong with a pack, for the companion's problem card: the pack-relative [file] and a readable [message]. */
data class PackProblem(val file: String, val message: String)

/** A pack ready to show: parsed manifest, layout and stylesheets, and its script's source (null without one). */
class LoadedPack(
    val manifest: PackManifest,
    val dir: File,
    val layout: Widget,
    val styles: List<Stylesheet>,
    val scriptSource: String?,
    /** Layout/CSS problems that were skipped (logged for pack authors, not shown). */
    val warnings: List<String>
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

    /** Carries the first problem out of [loadOrFail]. */
    private class ProblemException(val problem: PackProblem) : Exception(problem.message)

    fun load(dir: File): Result = try {
        Result.Ok(loadOrFail(dir))
    } catch (e: ProblemException) {
        Result.Failed(e.problem)
    }

    private fun loadOrFail(dir: File): LoadedPack {
        val manifest = try {
            PackManifest.parse(read(dir, MANIFEST))
        } catch (e: PackManifest.InvalidManifestException) {
            fail(MANIFEST, e.message ?: "invalid")
        }
        val layoutText = read(dir, manifest.layoutFile)
        val layout = try {
            LayoutParser.parseWithWarnings(layoutText)
        } catch (e: LayoutParser.InvalidLayoutException) {
            fail(manifest.layoutFile, e.message ?: "invalid")
        } catch (e: JSONException) {
            fail(manifest.layoutFile, e.message ?: "invalid")
        }
        val warnings = layout.warnings.map { "${manifest.layoutFile}: ${it.message}" }.toMutableList()
        val styles = manifest.styleFiles.map { path ->
            val baseDir = file(dir, path).parentFile
            val sheet = CssParser.parse(read(dir, path), baseDir = baseDir, packDir = dir, sourceName = path)
            warnings += sheet.warnings.map { "$path: ${it.message}" }
            sheet
        }
        val script = manifest.scriptFile?.let { path -> read(dir, path) }
        return LoadedPack(manifest, dir, layout.root, styles, script, warnings)
    }

    private fun fail(file: String, message: String): Nothing = throw ProblemException(PackProblem(file, message))

    /** A pack file, only if it resolves inside [dir]; a missing one is a problem naming [path]. */
    private fun file(dir: File, path: String): File =
        CssParser.resolveUrl(path, dir, dir)?.takeIf { it.isFile } ?: fail(path, "missing")

    private fun read(dir: File, path: String): String {
        val file = file(dir, path)
        return try {
            file.readText()
        } catch (e: IOException) {
            fail(path, "unreadable (${e.message})")
        }
    }
}
