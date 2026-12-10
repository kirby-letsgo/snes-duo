package com.kirbyletsgo.snesduo

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import com.kirbyletsgo.snesduo.achievements.NativeRaAdapter
import com.kirbyletsgo.snesduo.achievements.OkHttpRaTransport
import com.kirbyletsgo.snesduo.achievements.RaClient
import com.kirbyletsgo.snesduo.achievements.RaHttp
import com.kirbyletsgo.snesduo.achievements.RaImages
import com.kirbyletsgo.snesduo.achievements.RaUserAgent
import com.kirbyletsgo.snesduo.artwork.CoverFinder
import com.kirbyletsgo.snesduo.artwork.Covers
import com.kirbyletsgo.snesduo.artwork.LibraryScrape
import com.kirbyletsgo.snesduo.launch.GameLauncher
import com.kirbyletsgo.snesduo.library.artwork.CoverDir
import com.kirbyletsgo.snesduo.library.artwork.OkHttpScraperHttp
import com.kirbyletsgo.snesduo.library.artwork.SafArtworkSource
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperClient
import com.kirbyletsgo.snesduo.library.artwork.SsDevCredentials
import com.kirbyletsgo.snesduo.library.db.LibraryDatabase
import com.kirbyletsgo.snesduo.library.scan.LibraryScanner
import com.kirbyletsgo.snesduo.library.scan.RomFolders
import com.kirbyletsgo.snesduo.library.scan.SafRomSource
import com.kirbyletsgo.snesduo.packs.BundledPacks
import com.kirbyletsgo.snesduo.packs.PackLibrary
import com.kirbyletsgo.snesduo.player.PlayerSessions
import com.kirbyletsgo.snesduo.settings.ConsentStore
import com.kirbyletsgo.snesduo.settings.GameSettingsStore
import com.kirbyletsgo.snesduo.settings.KeystoreCipher
import com.kirbyletsgo.snesduo.settings.RaLoginStore
import com.kirbyletsgo.snesduo.settings.ScraperLoginStore
import com.kirbyletsgo.snesduo.settings.SettingsRepository
import com.kirbyletsgo.snesduo.ui.companion.CompanionPackActivity
import com.kirbyletsgo.snesduo.ui.library.shelf.AppShelfData
import com.kirbyletsgo.snesduo.ui.library.shelf.LibraryShelf
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

class SnesDuoApp : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // As early as possible: PackLibrary's reads of the packs folder wait for it (the sweep below doesn't, it only
        // removes old run copies).
        graph.installBundledPacks()
        // Pack copies left by the last run (no session exists yet). Off the main thread; a failure is only clutter.
        graph.writes.launch(Dispatchers.IO) { runCatching { graph.packs.sweep() } }
        // The second screen over our non-player screens; closed while a game runs or is starting.
        registerActivityLifecycleCallbacks(graph.shelf)
        graph.mainScope.launch { graph.sessions.running.collect { graph.shelf.setGameRunning(it != null) } }
    }
}

/** The app's long-lived objects, each created on first use. */
class AppGraph(private val app: Application) {
    val database: LibraryDatabase by lazy { LibraryDatabase.create(app) }
    val romSource: SafRomSource by lazy { SafRomSource(app.contentResolver) }

    /** The cover cache; its lock is shared by [covers] and [scanner]. */
    private val coverDir: CoverDir by lazy { CoverDir(File(app.filesDir, "covers")) }
    val scanner: LibraryScanner by lazy { LibraryScanner(database.library(), romSource, coverDir) }
    val folders: RomFolders by lazy {
        RomFolders(app.contentResolver, database.library(), scanner, romSource, otherGrants = {
            listOfNotNull(settings.current().artworkFolder)
        })
    }
    val sessions = PlayerSessions()

    /**
     * For writes that must outlive the screen that started them (a setting changed just before quitting). Starts on
     * the main thread, so writes launched in order reach their store in order. A failed write (disk full) is logged,
     * never allowed to crash the process — a game may be running on the other screen.
     */
    val writes = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.w("Settings", "Couldn't store a setting", e) }
    )
    val settings: SettingsRepository by lazy { SettingsRepository.create(app) }
    val gameSettings: GameSettingsStore by lazy { GameSettingsStore(database.gameSettings()) }

    /** Answers to "may this pack change this game?". */
    val consents: ConsentStore by lazy { ConsentStore(database.packConsent()) }

    /** Every game's save folder lives here ([com.kirbyletsgo.snesduo.saves.SaveFolders]). */
    val savesRoot: File get() = File(app.filesDir, "saves")

    val launcher: GameLauncher by lazy {
        GameLauncher(romSource, File(app.cacheDir, "staged"), savesRoot) {
            sessions.running.value?.crc32
        }
    }

    private val packsDir: File get() = File(app.filesDir, "packs")

    /** The APK's packs (Decision 7). One instance, so the startup install and a reinstall share its lock. */
    private val bundledPacks: BundledPacks by lazy {
        BundledPacks.fromAssets(
            app,
            packsDir,
            File(app.cacheDir, "pack-bundled"),
            File(app.filesDir, "bundled-packs.json")
        )
    }

    /** The bundled-pack install, started once per process; [packs] waits for it. Never fails. */
    private val bundledInstall: Deferred<BundledPacks.Result> by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).async {
            runCatching {
                bundledPacks.installNewer().also { r ->
                    // One line per start, for the device check: `adb logcat -s BundledPacks`.
                    Log.i(
                        "BundledPacks",
                        if (r.skipped) "unchanged, skipped" else "installed ${r.installed}, failed ${r.failed.keys}"
                    )
                }
            }.getOrElse { e ->
                Log.w("BundledPacks", "Bundled pack install failed", e)
                BundledPacks.Result(emptyList(), mapOf("all" to (e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    /** Installed companion packs and their per-game data. Does file IO: call off the main thread. */
    val packs: PackLibrary by lazy {
        PackLibrary(
            packsDir = packsDir,
            dataDir = File(app.filesDir, "pack-data"),
            cacheDir = File(app.cacheDir, "pack-import"),
            // Not in the cache: Android may clear that while a game runs from it.
            runDir = File(app.noBackupFilesDir, "pack-run"),
            awaitBundled = { runBlocking { bundledInstall.await() } },
            bundledReinstall = { id -> bundledPacks.reinstall(id) }
        )
    }

    /** Starts the bundled-pack install in the background (from [SnesDuoApp.onCreate]). */
    fun installBundledPacks() {
        bundledInstall.start()
    }

    /** Main-thread scope for app-scoped UI work (the shelf); lives as long as the process. */
    val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The second screen over the library and the screens it opens ([LibraryShelf]); SnesDuoApp registers it. */
    val shelf: LibraryShelf by lazy {
        LibraryShelf(AppShelfData(this), mainScope, openPackScreen = { host, game, startImport ->
            host.startActivity(CompanionPackActivity.intent(host, game.crc32, game.title, startImport))
        })
    }

    /** HTTPS for RetroAchievements and its badges; follows no redirects. */
    val raHttp: OkHttpClient by lazy { RaHttp.client() }

    /**
     * RetroAchievements (spec §7): the login, server calls and each game's session. Online only while logged in. The
     * User-Agent is built here, before any request exists, so no native call ever runs inside a native callback.
     */
    val achievements: RaClient by lazy {
        val logins = RaLoginStore(File(app.noBackupFilesDir, "secrets/retroachievements.bin"), KeystoreCipher(RA_KEY))
        // Main thread (Settings' onCreate): a missing native library mustn't crash it; RaClient then reports
        // RetroAchievements as unavailable on its own thread.
        val rcheevos = RaUserAgent.rcheevosClause(NativeRaAdapter::userAgentClause)
        val userAgent = RaUserAgent.build(appVersion(), Build.VERSION.RELEASE, rcheevos)
        RaClient(NativeRaAdapter, OkHttpRaTransport(raHttp, userAgent), logins)
    }

    /** Achievement badges, kept in memory. */
    val raImages: RaImages by lazy { RaImages(raHttp) }

    @Suppress("DEPRECATION") // the PackageInfoFlags overload is API 33+; minSdk is 30
    private fun appVersion(): String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"

    /** The player's optional ScreenScraper login, encrypted (Settings › Cover art). */
    val scraperLogin: ScraperLoginStore by lazy {
        val file = File(app.noBackupFilesDir, "secrets/screenscraper.bin")
        ScraperLoginStore(file, KeystoreCipher("screenscraper-login"))
    }

    private val screenScraperDev: SsDevCredentials? by lazy {
        SsDevCredentials.of(BuildConfig.SS_DEV_ID, BuildConfig.SS_DEV_PASSWORD, BuildConfig.SS_SOFTNAME)
    }

    /** Whether this build has ScreenScraper (spec §8). Cheap: UI reads this, never [screenScraper]. */
    val hasScreenScraper: Boolean get() = screenScraperDev != null

    /** ScreenScraper, when this build has developer credentials; null hides it everywhere. Builds the HTTP client. */
    val screenScraper: ScreenScraperClient? by lazy {
        screenScraperDev?.let { dev ->
            ScreenScraperClient(OkHttpScraperHttp("SNESDuo/${BuildConfig.VERSION_NAME}"), dev, scraperLogin::load)
        }
    }

    val covers: Covers by lazy { Covers(coverDir, database.library()) }

    val coverFinder: CoverFinder by lazy {
        CoverFinder(
            romSource,
            SafArtworkSource(app.contentResolver),
            { settings.current().artworkFolder },
            screenScraper,
            covers
        )
    }

    /** Scrape library; its own scope, so leaving Settings doesn't stop it. A failure is logged, never a crash. */
    val libraryScrape: LibraryScrape by lazy {
        val failures = CoroutineExceptionHandler { _, e ->
            Log.w("Covers", "Scrape library stopped: ${e.javaClass.simpleName}")
        }
        LibraryScrape(database.library(), coverFinder, covers, CoroutineScope(SupervisorJob() + failures))
    }

    private companion object {
        /** The Android Keystore alias of the key that encrypts the RetroAchievements token. */
        const val RA_KEY = "retroachievements-login"
    }
}

val Context.graph: AppGraph get() = (applicationContext as SnesDuoApp).graph
