// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.companion

import android.content.Context
import com.kirbyletsgo.snesduo.companion.style.CssParser
import com.kirbyletsgo.snesduo.companion.style.Stylesheet

/** The app's built-in stylesheet, applied before a pack's own (so a pack can override any rule). */
object PackStyles {
    const val BUILT_IN_ASSET = "companion/default.css"

    fun builtIn(context: Context): Stylesheet =
        builtInFrom(context.assets.open(BUILT_IN_ASSET).bufferedReader().use { it.readText() })

    fun builtInFrom(css: String): Stylesheet = CssParser.parse(css, sourceName = BUILT_IN_ASSET)
}
