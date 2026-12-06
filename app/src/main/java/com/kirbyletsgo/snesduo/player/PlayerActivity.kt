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
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.launch.LaunchTarget
import java.io.File

/**
 * Plays one game full-screen on the display it was opened on. BACK quits (the quick menu arrives in plan 2b).
 * Stopping the activity pauses the game, which writes the battery save; quitting unloads it, which writes it again.
 */
class PlayerActivity : ComponentActivity() {
    private val input = InputState()
    private val frames = FrameExchange()
    private var gameView: GameView? = null
    private var emu: EmuThread? = null
    private var sessionToken: Long? = null
    private var lastHatX = 0f
    private var lastHatY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val romPath = intent.getStringExtra(EXTRA_ROM_PATH)
        val saveDir = intent.getStringExtra(EXTRA_SAVE_DIR)
        if (romPath == null || saveDir == null) {
            // A bring-forward intent that arrived after the game had already closed.
            finish()
            return
        }
        // Adopt the session the library reserved for us; refused if another player owns the core.
        val sessions = graph.sessions
        val token = intent.getLongExtra(EXTRA_TOKEN, NO_TOKEN)
        if (!sessions.begin(token) { runOnUiThread { finish() } }) {
            Toast.makeText(this, "Another game is already running", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        sessionToken = token
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val view = GameView(this, frames).also { gameView = it }
        setContentView(view)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        emu = EmuThread(romPath, File(saveDir), input, frames, Events(sessions, token)).also { it.start() }
    }

    private inner class Events(private val sessions: PlayerSessions, private val token: Long) : EmuEvents {
        override fun onFrame() {
            gameView?.requestRender()
        }

        override fun onError(message: String) = runOnUiThread {
            Toast.makeText(this@PlayerActivity, message, Toast.LENGTH_LONG).show()
            finish()
        }

        override fun onNotice(message: String) = runOnUiThread {
            Toast.makeText(this@PlayerActivity, message, Toast.LENGTH_SHORT).show()
        }

        override fun onExit() = sessions.end(token)
    }

    // onStart/onStop rather than onResume/onPause: with two screens, focus moving to the other
    // display must not pause the game.
    override fun onStart() {
        super.onStart()
        emu?.paused = false
        gameView?.onResume()
    }

    override fun onStop() {
        input.clear()
        emu?.paused = true // the emulation thread writes the battery save when it pauses
        gameView?.onPause()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) input.clear()
    }

    override fun onDestroy() {
        // From here on there's no activity to bring forward; the library waits for the thread to end instead.
        sessionToken?.let { graph.sessions.detach(it) }
        gameView = null // the emulation thread may outlive us for a moment; stop it requesting renders
        emu?.quit() // doesn't wait: the session's end, not this activity, tells the library the save is written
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
        private const val EXTRA_TOKEN = "session_token"
        private const val NO_TOKEN = -1L

        /** Starts [target]'s player; [token] is the session reserved for it with [PlayerSessions.reserve]. */
        fun intent(context: Context, target: LaunchTarget, token: Long): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_ROM_PATH, target.romFile.absolutePath)
                .putExtra(EXTRA_SAVE_DIR, target.saveDir.absolutePath)
                .putExtra(EXTRA_TOKEN, token)

        /** Brings the running player to the front without restarting it. */
        fun bringForward(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}
