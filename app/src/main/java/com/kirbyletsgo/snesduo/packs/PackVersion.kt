package com.kirbyletsgo.snesduo.packs

/**
 * Compares pack `version` strings with semver precedence: the core (`1.10.0`) part by part, numerically (missing
 * parts are 0); then a release beats its prerelease (`1.0.0` > `1.0.0-beta`); prereleases compare identifier by
 * identifier (numeric ones numerically and below alphanumeric ones; more identifiers win when all else is equal).
 * `+build` metadata is ignored. A version that isn't of that form ranks below every one that is (two such are equal),
 * so a bundled update always beats an imported copy with a junk version.
 */
object PackVersion {
    private val VALID = Regex("^[0-9]+(\\.[0-9]+)*(-[0-9A-Za-z-]+(\\.[0-9A-Za-z-]+)*)?$")

    fun compare(a: String, b: String): Int {
        val x = a.substringBefore('+').trim()
        val y = b.substringBefore('+').trim()
        val validX = VALID.matches(x)
        val validY = VALID.matches(y)
        if (!validX || !validY) return validX.compareTo(validY)
        val (coreA, preA) = split(x)
        val (coreB, preB) = split(y)
        val core = compareCore(coreA.split('.'), coreB.split('.'))
        return when {
            core != 0 -> core
            preA == null && preB == null -> 0
            preA == null -> 1
            preB == null -> -1
            else -> comparePrerelease(preA.split('.'), preB.split('.'))
        }
    }

    private fun split(version: String): Pair<String, String?> {
        val dash = version.indexOf('-')
        return if (dash < 0) version to null else version.substring(0, dash) to version.substring(dash + 1)
    }

    private fun compareCore(x: List<String>, y: List<String>): Int {
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = compareIdentifier(x.getOrElse(i) { "0" }, y.getOrElse(i) { "0" })
            if (c != 0) return c
        }
        return 0
    }

    private fun comparePrerelease(x: List<String>, y: List<String>): Int {
        for (i in 0 until minOf(x.size, y.size)) {
            val c = compareIdentifier(x[i], y[i])
            if (c != 0) return c
        }
        return x.size.compareTo(y.size)
    }

    private fun compareIdentifier(x: String, y: String): Int {
        val nx = x.toLongOrNull()
        val ny = y.toLongOrNull()
        return when {
            nx != null && ny != null -> nx.compareTo(ny)
            nx != null -> -1
            ny != null -> 1
            else -> x.compareTo(y)
        }
    }
}
