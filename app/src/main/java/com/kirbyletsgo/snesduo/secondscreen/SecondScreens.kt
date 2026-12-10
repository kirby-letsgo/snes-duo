package com.kirbyletsgo.snesduo.secondscreen

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement

/** Whether this device has a second screen for companions and the shelf ([CompanionPlacement.hasSecondScreen]). */
object SecondScreens {
    fun available(context: Context): Boolean {
        val manager = context.getSystemService(DisplayManager::class.java) ?: return false
        val presentation = manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).map { it.displayId }
        val facts = manager.displays.map {
            CompanionPlacement.DisplayFacts(
                id = it.displayId,
                presentation = it.displayId in presentation,
                private = (it.flags and Display.FLAG_PRIVATE) != 0
            )
        }
        return CompanionPlacement.hasSecondScreen(facts)
    }
}

/** [SecondScreens.available], kept up to date while displays come and go. */
@Composable
fun rememberHasSecondScreen(): Boolean {
    val context = LocalContext.current
    var available by remember { mutableStateOf(SecondScreens.available(context)) }
    DisposableEffect(context) {
        val manager = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = update()

            override fun onDisplayRemoved(displayId: Int) = update()

            override fun onDisplayChanged(displayId: Int) = Unit

            private fun update() {
                available = SecondScreens.available(context)
            }
        }
        manager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { manager?.unregisterDisplayListener(listener) }
    }
    return available
}
