package com.kirbyletsgo.snesduo.player

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.kirbyletsgo.snesduo.achievements.RaSession
import com.kirbyletsgo.snesduo.controls.InputMapper
import com.kirbyletsgo.snesduo.controls.KeyResult
import com.kirbyletsgo.snesduo.engine.NativeCore
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.launch.LaunchTarget
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.CompanionGame
import com.kirbyletsgo.snesduo.packs.PACK_NONE
import com.kirbyletsgo.snesduo.player.companion.CompanionInput
import com.kirbyletsgo.snesduo.player.companion.CompanionSession
import com.kirbyletsgo.snesduo.player.companion.ConsentDialog
import com.kirbyletsgo.snesduo.player.companion.ConsentPrompt
import com.kirbyletsgo.snesduo.player.companion.ConsentRequest
import com.kirbyletsgo.snesduo.player.companion.ConsentSources
import com.kirbyletsgo.snesduo.player.companion.FocusReclaim
import com.kirbyletsgo.snesduo.player.menu.MenuEffect
import com.kirbyletsgo.snesduo.player.menu.MenuItem
import com.kirbyletsgo.snesduo.player.menu.MenuLabels
import com.kirbyletsgo.snesduo.player.menu.MenuSettings
import com.kirbyletsgo.snesduo.player.menu.PlayerSettings
import com.kirbyletsgo.snesduo.player.menu.QuickMenuModel
import com.kirbyletsgo.snesduo.player.menu.QuickMenuOverlay
import com.kirbyletsgo.snesduo.player.menu.QuickMenuState
import com.kirbyletsgo.snesduo.player.menu.RaMenu
import com.kirbyletsgo.snesduo.player.menu.SettingChange
import com.kirbyletsgo.snesduo.saves.SaveFolders
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.saves.StateSlots
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import com.kirbyletsgo.snesduo.settings.VideoSettings
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.achievements.AchievementOverlay
import com.kirbyletsgo.snesduo.ui.library.shelf.NoPackShelf
import com.kirbyletsgo.snesduo.ui.library.shelf.ShelfDetails
import com.kirbyletsgo.snesduo.ui.library.shelf.ShelfDetailsLoader
import com.kirbyletsgo.snesduo.ui.library.shelf.ShowsGame
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plays one game full-screen on the display it was opened on. BACK (key or gesture) opens the quick menu, which pauses
 * the game; R2 (by default) holds fast-forward; hotkeys come from the control scheme. Stopping the activity pauses the
 * game, which writes the battery save; quitting unloads it, which writes it again.
 *
 * With a second display, the game's companion pack shows there ([CompanionSession]); keys and joystick motion that
 * reach the companion's windows are handled here as if they reached the game. When a pack's tap first wants to
 * change the game, the game pauses and a controller dialog asks the player here, on the game's screen.
 */
class PlayerActivity :
    ComponentActivity(),
    ShowsGame {
    private val frames = FrameExchange()
    private val hotkeys = HotkeyActions(HotkeyHost())
    private val dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    private var gameView: GameView? = null
    private var emu: EmuThread? = null
    private var mapper: InputMapper? = null
    private var companion: CompanionSession? = null

    /** This game's RetroAchievements session; null when not logged in. State: the overlay appears with it. */
    private var ra by mutableStateOf<RaSession?>(null)

    /** The achievements the quick menu shows, read off the main thread when it opens ([refreshAchievements]). */
    private var raMenu by mutableStateOf<RaMenu?>(null)
    private var topResumed = false
    private val companionInput = CompanionInput(
        onKey = { onControllerKey(it) || KeyEvent.isGamepadButton(it.keyCode) },
        onMotion = ::onControllerMotion,
        onBecameTop = ::keepFocusOnGame
    )
    private var sessionToken: Long? = null
    private var crc32 = 0L

    /** The game's library row (read when the game starts); null if it couldn't be read. */
    private var libraryGame: GameEntity? = null
    private var slots: StateSlots? = null

    /** The slots' save times, read off the main thread ([refreshSlots]); the menu and hotkeys use this copy. */
    private var slotInfo: List<SlotInfo> = StateSlots.SLOTS.map { SlotInfo(it, null) }

    /** The safety states ([StateSlots.SAFETY_STATES]), read with the slots. */
    private var safetyInfo: List<SlotInfo> = emptyList()
    private var slotReads = 0
    private val joystick = JoystickKeyGuard()
    private var settings = PlayerSettings(GlobalSettings.DEFAULT_FF_SPEED, VideoSettings(AspectMode.FOUR_THREE, false))
    private var menu: QuickMenuModel? = null
    private var menuState by mutableStateOf<QuickMenuState?>(null)

    /** The quick menu's hint for the quick save / load hotkeys, from the controls ([MenuLabels.hotkeyHint]). */
    private var hotkeyHint: String? = null

    /** The notice over the game ([notice]); null when none. */
    private var shownNotice by mutableStateOf<PlayerNotice?>(null)
    private var notices = 0L

    /** The consent question on screen (the game is paused meanwhile); null when none. Set by [consentPrompt]. */
    private var consentRequest by mutableStateOf<ConsentRequest?>(null)
    private val consentPrompt = ConsentPrompt(ConsentHost())

    /** A save/load the menu is waiting for; menu input is ignored until it answers (or times out). */
    private var commandPending = false

    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = Unit

        override fun onInputDeviceChanged(deviceId: Int) = Unit

        override fun onInputDeviceRemoved(deviceId: Int) {
            mapper?.let {
                it.onDeviceRemoved(deviceId)
                // Keys aren't tracked per device: a pad unplugged mid-press would leave its buttons held.
                it.releaseAll()
            }
        }
    }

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
            val why = if (sessions.heldByAnother(token)) ANOTHER_GAME_RUNNING else GAME_CLOSED
            Toast.makeText(applicationContext, why, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        sessionToken = token
        crc32 = intent.getLongExtra(EXTRA_CRC, 0L)
        slots = StateSlots(SaveFolders.statesDir(File(saveDir)))
        refreshSlots()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildViews())
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onBackPressedDispatcher.addCallback(this) { onBack() }
        getSystemService(InputManager::class.java)?.registerInputDeviceListener(devices, null)

        lifecycleScope.launch {
            // A stuck read mustn't keep the game from starting: fall back to defaults.
            val global = runCatching {
                withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { graph.settings.current() }
            }.getOrNull() ?: GlobalSettings()
            val perGame = runCatching {
                withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { graph.gameSettings.get(crc32) }
            }.getOrNull()
            val game = runCatching {
                withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { graph.database.library().game(crc32) }
            }.getOrNull()
            // Null when not logged in, and then nothing goes online. Reads the encrypted login: off the main thread.
            // A session that never starts holds nothing, so a cancellation below leaks nothing.
            val achievements = runCatching {
                withContext(Dispatchers.IO) { graph.achievements.openSession() }
            }.getOrNull()
            ensureActive() // runCatching would swallow a cancellation: never start a game after onDestroy
            if (!isFinishing) {
                val companionGame = CompanionGame.of(crc32, game, perGame?.packId)
                val video = VideoSettings.resolve(global, perGame)
                libraryGame = game
                startGame(romPath, File(saveDir), global, video, token, companionGame, achievements)
            }
        }
    }

    private fun buildViews(): FrameLayout {
        val view = GameView(this, frames).also { gameView = it }
        val overlay = ComposeView(this).apply {
            setContent {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    ra?.let { session -> AchievementOverlay(session.overlay, graph.raImages) }
                    menuState?.let { state ->
                        val note = MenuLabels.note(state, hotkeyHint, raMenu)
                        QuickMenuOverlay(state, ::menuLabel, ::onMenuTap, note, raMenu, graph.raImages)
                    }
                    consentRequest?.let { request -> key(request) { ConsentDialog(request) } }
                    shownNotice?.let { shown ->
                        PlayerNoticeView(shown) { if (shownNotice == it) shownNotice = null }
                    }
                }
            }
        }
        return FrameLayout(this).apply {
            addView(view)
            addView(overlay)
        }
    }

    @Suppress("LongParameterList")
    private fun startGame(
        romPath: String,
        saveDir: File,
        global: GlobalSettings,
        video: VideoSettings,
        token: Long,
        companionGame: CompanionGame,
        achievements: RaSession?
    ) {
        ra = achievements
        raMenu = achievements?.let { RaSession.LOADING_MENU } // the Achievements row is there from the start
        settings = PlayerSettings(global.ffSpeed, video)
        applyVideo()
        val input = InputMapper(global.controls).also { mapper = it }
        hotkeyHint = MenuLabels.hotkeyHint(global.controls)
        val events = Events(graph.sessions, token)
        val consent = ConsentSources(
            settingOn = graph.settings.settings.map { it.packsCanWrite },
            store = graph.consents,
            ask = ::askConsent
        )
        val session = CompanionSession(
            this,
            lifecycleScope,
            graph.packs,
            graph.writes,
            companionInput,
            NativeCore::fps,
            consent
        )
        companion = session
        libraryGame?.let { game -> session.noPackScreen = { NoPackShelf(game) { shelfDetails(game) } } }
        emu = EmuThread(
            romPath,
            saveDir,
            input,
            frames,
            events,
            rewindBufferMb = global.rewindBudgetMb,
            companion = session.runtime,
            achievements = achievements,
            romName = libraryGame?.fileName ?: File(romPath).name
        ).also {
            it.ffSpeed = global.ffSpeed
            it.paused = GamePause.paused(isStarted(), menu != null, consentRequest != null)
            it.start()
        }
        session.start(companionGame, started = isStarted()) // settings may finish loading in the background
    }

    /** The save times the no-pack companion screen shows; null if they can't be read. */
    private suspend fun shelfDetails(game: GameEntity): ShelfDetails? = withContext(Dispatchers.IO) {
        runCatching { ShelfDetailsLoader(graph.savesRoot, graph.packs).load(game, PACK_NONE) }
            .onFailure { Log.w(TAG, "Couldn't read the save times", it) }
            .getOrNull()
    }

    private fun isStarted() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private inner class Events(private val sessions: PlayerSessions, private val token: Long) : EmuEvents {
        override fun onFrame() {
            gameView?.requestRender()
        }

        override fun onError(message: String) = runOnUiThread {
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }

        override fun onNotice(message: String) = notice(message)

        override fun onAchievementsStopped(message: String) {
            notice(message)
            runOnUiThread(::dropAchievements)
        }

        override fun onExit() = sessions.end(token)
    }

    private inner class HotkeyHost : HotkeyActions.Host {
        override fun saveState(slot: Int) = saveStateTo(slot) {}

        override fun loadState(slot: Int) = loadStateFrom(slot) {}

        override fun hasState(slot: Int): Boolean = slotInfo.any { it.slot == slot && it.savedAt != null }

        override fun notice(text: String) = this@PlayerActivity.notice(text)

        // Asks first, like the menu's Quit: a hotkey is easy to hit by accident.
        override fun exit() {
            if (menu == null) openMenu()
            menu?.let {
                it.confirmQuit()
                menuState = it.state
            }
        }
    }

    // onStart/onStop rather than onResume/onPause: with two screens, focus moving to the other
    // display must not pause the game.
    override fun onStart() {
        super.onStart()
        emu?.paused = GamePause.paused(started = true, menuOpen = menu != null, asking = consentRequest != null)
        gameView?.onResume()
        companion?.onStart()
    }

    override fun onStop() {
        mapper?.releaseAll()
        emu?.paused = true // the emulation thread writes the battery save when it pauses
        gameView?.onPause()
        companion?.onStop()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) mapper?.releaseAll()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        topResumed = isTopResumedActivity
    }

    /**
     * Android sends controller input to the focused window, and focus can follow the "top" activity to the other
     * screen when CompanionActivity opens or is raised there. A moment later, if the game isn't top any more, restart
     * this same instance on its own display (an activity start makes that display the focused one). From gba-duo.
     */
    private fun keepFocusOnGame() {
        window.decorView.removeCallbacks(reclaimFocus)
        window.decorView.postDelayed(reclaimFocus, FOCUS_CHECK_DELAY_MS)
    }

    private val reclaimFocus = Runnable {
        val editing = companion?.controller?.isEditingText == true
        if (FocusReclaim.shouldReclaim(isStarted(), isFinishing, topResumed, menu != null, editing)) {
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(display?.displayId ?: Display.DEFAULT_DISPLAY)
            startActivity(bringForward(this), options.toBundle())
        }
    }

    override fun onDestroy() {
        getSystemService(InputManager::class.java)?.unregisterInputDeviceListener(devices)
        sessionToken?.let { token ->
            if (emu == null) {
                graph.sessions.end(token) // settings never finished loading: no thread will end the session
            } else {
                // From here on there's no activity to bring forward; the library waits for the thread to end instead.
                graph.sessions.detach(token)
            }
        }
        gameView = null // the emulation thread may outlive us for a moment; stop it requesting renders
        window.decorView.removeCallbacks(reclaimFocus)
        // Required: a companion activity's session statically holds the controller, which reaches this activity.
        companion?.close()
        companion = null
        emu?.quit() // doesn't wait: the session's end, not this activity, tells the library the save is written
        emu = null
        super.onDestroy()
    }

    // Keys

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    // Gamepad buttons nothing handled are swallowed: Android's default key map would turn them into BACK, DPAD_CENTER
    // or MENU.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        onControllerKey(event) || super.dispatchKeyEvent(event) || KeyEvent.isGamepadButton(event.keyCode)

    /** The game's key handling; the companion windows forward every key here too. */
    private fun onControllerKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        return when {
            !down && event.action != KeyEvent.ACTION_UP -> false
            // The consent dialog's window takes the keys; any that reach the game meanwhile are dropped.
            consentRequest != null -> event.keyCode == KeyEvent.KEYCODE_BACK || KeyEvent.isGamepadButton(event.keyCode)
            // BACK can't be mapped: it always opens the menu or goes back one level.
            event.keyCode == KeyEvent.KEYCODE_BACK -> {
                if (down && event.repeatCount == 0) onBack()
                true
            }
            menu != null -> joystick.dropInMenu(event.keyCode, isSynthesized(event), event.repeatCount) ||
                onMenuKey(event, down)
            else -> joystick.dropInGame(event.keyCode, isSynthesized(event)) || onGameKey(event, down)
        }
    }

    /**
     * D-pad keys Android made from joystick motion (see [JoystickKeyGuard]). Those always carry
     * FLAG_FALLBACK; checking the source too could misclassify a pad whose real d-pad reports SOURCE_JOYSTICK.
     */
    private fun isSynthesized(event: KeyEvent) = event.flags and KeyEvent.FLAG_FALLBACK != 0

    /** Gamepad A/Start confirm and B goes back; the d-pad moves. Other keys (volume) stay with the system. */
    private fun onMenuKey(event: KeyEvent, down: Boolean): Boolean {
        val code = ControllerNav.navigationKeyFor(event.keyCode) ?: event.keyCode
        if (code !in MENU_KEYS && !KeyEvent.isGamepadButton(event.keyCode)) return false
        if (down && !commandPending) menu?.let { apply(it.onKey(code, event.repeatCount)) }
        return true
    }

    private fun onGameKey(event: KeyEvent, down: Boolean): Boolean {
        val input = mapper ?: return false
        return when (val result = input.onKey(event.keyCode, down, event.repeatCount)) {
            KeyResult.Ignored -> false
            KeyResult.Consumed -> true
            is KeyResult.Action -> {
                hotkeys.perform(result.action)
                true
            }
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        onControllerMotion(event) || super.dispatchGenericMotionEvent(event)

    /**
     * Joystick motion for the game (also forwarded from the companion windows). False when Android should see it:
     * not a joystick move, the menu is open (Android makes D-pad keys from it), or the stick must be seen centring.
     */
    private fun onControllerMotion(event: MotionEvent): Boolean {
        if (!isJoystickMove(event)) return false
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val stickX = event.getAxisValue(MotionEvent.AXIS_X)
        val stickY = event.getAxisValue(MotionEvent.AXIS_Y)
        val handOff = joystick.onMotion(hatX, hatY, stickX, stickY)
        val input = mapper
        // With the menu open, leave joystick motion to Android so it synthesises D-pad keys for the menu.
        if (menu != null || consentRequest != null || input == null) return false
        input.onAxes(hatX, hatY, stickX, stickY, event.deviceId)
        val left = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val right = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        input.onTriggers(left, right, event.deviceId).forEach(hotkeys::perform)
        // Right after the menu closed with the stick pushed, Android must also see it centre (JoystickKeyGuard): an
        // unhandled event is what reaches its D-pad synthesis.
        return !handOff
    }

    private fun isJoystickMove(event: MotionEvent) =
        event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.action == MotionEvent.ACTION_MOVE

    // Quick menu

    private fun onBack() {
        if (consentRequest != null) return // the dialog handles its own BACK
        val model = menu
        when {
            model == null && emu == null -> finish() // still loading settings: nothing to pause yet
            model == null -> openMenu()
            !commandPending -> apply(model.onKey(KeyEvent.KEYCODE_BACK))
        }
    }

    private fun openMenu() {
        val thread = emu ?: return // still loading settings
        mapper?.releaseAll()
        thread.paused = true
        val model = QuickMenuModel(settings.menuValues(slotInfo, safetyInfo, raMenu))
        menu = model
        menuState = model.state
        refreshSlots() // a safety state may have been saved since the last read
        refreshAchievements()
    }

    private fun closeMenu() {
        menu = null
        menuState = null
        commandPending = false
        joystick.onMenuClosed()
        emu?.paused = GamePause.paused(isStarted(), menuOpen = false, asking = consentRequest != null)
    }

    private fun refreshMenu() {
        menu?.let {
            it.values = settings.menuValues(slotInfo, safetyInfo, raMenu)
            menuState = it.state
        }
    }

    private fun menuLabel(item: MenuItem): String = MenuLabels.label(item) { dateFormat.format(Date(it)) }

    private fun onMenuTap(index: Int) {
        if (!commandPending) menu?.let { apply(it.select(index)) }
    }

    private fun apply(effect: MenuEffect) {
        menu?.let { menuState = it.state }
        when (effect) {
            MenuEffect.None -> Unit
            MenuEffect.Close -> closeMenu()
            // Saving stays on the slot page so the new time shows; loading resumes the game once it worked.
            is MenuEffect.SaveState -> menuCommand { done -> saveStateTo(effect.slot, done) }
            is MenuEffect.LoadState -> menuCommand { done ->
                loadStateFrom(effect.slot) { ok -> if (ok) closeMenu() else done(false) }
            }
            MenuEffect.CycleFastForward, MenuEffect.CycleAspect, MenuEffect.ToggleIntegerScale ->
                MenuSettings.change(settings, effect)?.let(::changeSetting)
            MenuEffect.Reset -> {
                emu?.post(EmuCommand.Reset)
                closeMenu()
            }
            MenuEffect.Quit -> finish()
        }
    }

    /** Runs a save/load for the menu, ignoring menu input until it answers. */
    private fun menuCommand(start: (done: (Boolean) -> Unit) -> Unit) {
        commandPending = true
        start { commandPending = false }
    }

    // RetroAchievements

    /** Re-reads this game's achievements off the main thread, then updates an open menu. */
    private fun refreshAchievements() {
        val session = ra ?: return
        lifecycleScope.launch {
            // A failed read counts as "no achievements": the row goes rather than the player crashing.
            val menu = withContext(Dispatchers.IO) { runCatching { session.menu() }.getOrNull() }
            if (ra === session) {
                raMenu = menu
                refreshMenu()
            }
        }
    }

    /** GameSession stopped this game's achievements: the overlay and the Achievements row go (main thread). */
    private fun dropAchievements() {
        ra = null
        raMenu = null
        refreshMenu()
    }

    // Companion pack consent

    /**
     * Asks whether a pack may change the game ([ConsentPrompt]): the game pauses and [request] shows over it until
     * the player answers. The tap that needs the answer waits meanwhile and runs once it's stored.
     */
    private fun askConsent(request: ConsentRequest) = consentPrompt.ask(request)

    private inner class ConsentHost : ConsentPrompt.Host {
        override val finishing: Boolean get() = isFinishing || isDestroyed

        override fun showing(request: ConsentRequest?) {
            consentRequest = request
            if (request != null) {
                mapper?.releaseAll()
                emu?.paused = true
                // With the companion activity on top (Thor, game on the bottom screen), controller focus must come
                // back to this window, or nothing can answer the dialog.
                keepFocusOnGame()
            } else {
                emu?.paused = GamePause.paused(isStarted(), menu != null, asking = false)
            }
        }
    }

    // Actions

    /** Saves to [slot]; [then] runs on the main thread with the result (false on failure or timeout). */
    private fun saveStateTo(slot: Int, then: (Boolean) -> Unit) {
        hotkeys.select(slot)
        lifecycleScope.launch {
            val ok = runCommand { EmuCommand.SaveState(slot, it) }
            notice(
                when (ok) {
                    true -> "Saved to slot $slot"
                    false -> "Couldn't save state"
                    null -> "Saving is taking too long"
                }
            )
            if (ok == true) {
                // Show the new time at once (and let a quick load find it); the disk read confirms it.
                val now = System.currentTimeMillis()
                slotInfo = slotInfo.map { if (it.slot == slot) SlotInfo(slot, now) else it }
                refreshMenu()
            }
            refreshSlots()
            then(ok == true)
        }
    }

    /** Loads [slot]; [then] runs on the main thread with the result (false on failure or timeout). */
    private fun loadStateFrom(slot: Int, then: (Boolean) -> Unit) {
        if (slot in StateSlots.SLOTS) hotkeys.select(slot)
        val name = if (slot in StateSlots.SLOTS) "slot $slot" else "“${MenuLabels.slotName(slot)}”"
        lifecycleScope.launch {
            val ok = runCommand { EmuCommand.LoadState(slot, it) }
            notice(
                when (ok) {
                    true -> "Loaded $name"
                    false -> "Couldn't load $name"
                    null -> "Loading is taking too long"
                }
            )
            refreshSlots()
            then(ok == true)
        }
    }

    /**
     * Posts a command and waits for its answer: true/false from the command, null if the emulation thread didn't
     * answer in time. `done` may run on the emulation thread or, after the game ended, right away on this one.
     * A timeout only cancels a command that hasn't started; one already running (a load is milliseconds) still applies.
     */
    private suspend fun runCommand(command: ((Boolean) -> Unit) -> EmuCommand.Answered): Boolean? {
        val thread = emu ?: return false
        val answer = CompletableDeferred<Boolean>()
        val posted = command { answer.complete(it) }
        thread.post(posted)
        val result = withTimeoutOrNull(COMMAND_TIMEOUT_MS) { answer.await() }
        // Given up on: it must not run later (a load out of nowhere, a save the user was told failed).
        if (result == null) posted.cancelled = true
        return result
    }

    /** Re-reads the slots' save times off the main thread, then updates an open menu. */
    private fun refreshSlots() {
        val dir = slots ?: return
        val read = ++slotReads
        lifecycleScope.launch {
            val (list, safety) = withContext(Dispatchers.IO) { dir.list() to dir.safetyStates() }
            if (read != slotReads) return@launch // a newer read is under way
            slotInfo = list
            safetyInfo = safety
            refreshMenu()
        }
    }

    private fun changeSetting(change: SettingChange) {
        settings = change.settings
        val crc = crc32
        val app = graph
        when (change) {
            is SettingChange.FastForward -> {
                emu?.ffSpeed = change.speed
                persist { app.settings.setFfSpeed(change.speed) }
            }
            is SettingChange.Aspect -> {
                applyVideo()
                persist { app.gameSettings.setAspect(crc, change.mode) }
            }
            is SettingChange.IntegerScale -> {
                applyVideo()
                persist { app.gameSettings.setIntegerScale(crc, change.on) }
            }
        }
        refreshMenu()
    }

    /** Stores a setting even if the player closes right after; a failed write only loses the setting. */
    private fun persist(write: suspend () -> Unit) {
        graph.writes.launch {
            runCatching { write() }.onFailure { Log.w(TAG, "Couldn't store a setting", it) }
        }
    }

    private fun applyVideo() {
        gameView?.renderer?.let {
            it.aspect = settings.video.aspect
            it.integerScale = settings.video.integerScale
        }
        gameView?.requestRender()
    }

    /**
     * Shows [text] over the game, on its own screen. Notices can arrive while (or after) the activity finishes: those
     * become a toast on the app context instead.
     */
    private fun notice(text: String) = runOnUiThread {
        if (isFinishing || isDestroyed) {
            Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
        } else {
            shownNotice = PlayerNotice(++notices, text)
        }
    }

    companion object {
        private const val TAG = "Player"
        private const val EXTRA_ROM_PATH = "rom_path"
        private const val EXTRA_SAVE_DIR = "save_dir"
        private const val EXTRA_CRC = "crc32"
        private const val EXTRA_TOKEN = "session_token"
        private const val NO_TOKEN = -1L
        private const val COMMAND_TIMEOUT_MS = 3_000L
        private const val SETTINGS_TIMEOUT_MS = 2_000L
        private const val FOCUS_CHECK_DELAY_MS = 400L
        private const val ANOTHER_GAME_RUNNING = "Another game is already running"
        private const val GAME_CLOSED = "The game was closed. Start it again from the library."

        private val MENU_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER
        )

        /** Starts [target]'s player; [token] is the session reserved for it with [PlayerSessions.reserve]. */
        fun intent(context: Context, target: LaunchTarget, token: Long): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_ROM_PATH, target.romFile.absolutePath)
                .putExtra(EXTRA_SAVE_DIR, target.saveDir.absolutePath)
                .putExtra(EXTRA_CRC, target.crc32)
                .putExtra(EXTRA_TOKEN, token)

        /** Brings the running player to the front without restarting it. */
        fun bringForward(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}
