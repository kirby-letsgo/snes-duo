package com.kirbyletsgo.snesduo.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.kirbyletsgo.snesduo.launch.LaunchTarget

/** Plays one game full-screen on the display it was opened on. BACK quits (quick menu arrives in plan 2). */
class PlayerActivity : ComponentActivity() {
    private val input = InputState()
    private val frames = FrameExchange()
    private lateinit var gameView: GameView
    private var emu: EmuThread? = null
    private var lastHatX = 0f
    private var lastHatY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        gameView = GameView(this, frames)
        setContentView(gameView)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val romPath = requireNotNull(intent.getStringExtra(EXTRA_ROM_PATH))
        val saveDir = requireNotNull(intent.getStringExtra(EXTRA_SAVE_DIR))
        emu = EmuThread(
            romPath = romPath,
            saveDir = saveDir,
            input = input,
            frames = frames,
            onFrame = gameView::requestRender,
            onError = { message ->
                runOnUiThread {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        ).also { it.start() }
    }

    // onStart/onStop rather than onResume/onPause: with two screens, focus moving to the other
    // display must not pause the game.
    override fun onStart() {
        super.onStart()
        emu?.paused = false
        gameView.onResume()
    }

    override fun onStop() {
        input.clear()
        emu?.paused = true
        gameView.onPause()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) input.clear()
    }

    override fun onDestroy() {
        emu?.quit()
        emu = null
        super.onDestroy()
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
            if (input.onKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.action == MotionEvent.ACTION_MOVE) {
            val x = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val y = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val hadHat = lastHatX != 0f || lastHatY != 0f
            lastHatX = x
            lastHatY = y
            if (x != 0f || y != 0f || hadHat) {
                input.onHat(x, y)
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    companion object {
        private const val EXTRA_ROM_PATH = "rom_path"
        private const val EXTRA_SAVE_DIR = "save_dir"
        private const val EXTRA_CRC = "crc32"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, target: LaunchTarget): Intent = Intent(context, PlayerActivity::class.java)
            .putExtra(EXTRA_ROM_PATH, target.romFile.absolutePath)
            .putExtra(EXTRA_SAVE_DIR, target.saveDir.absolutePath)
            .putExtra(EXTRA_CRC, target.crc32)
            .putExtra(EXTRA_TITLE, target.title)
    }
}
