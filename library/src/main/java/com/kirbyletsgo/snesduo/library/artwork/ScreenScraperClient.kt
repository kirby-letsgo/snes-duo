package com.kirbyletsgo.snesduo.library.artwork

import com.kirbyletsgo.snesduo.library.rom.RomIdentity
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One blocking HTTP GET (call on Dispatchers.IO). The app uses [OkHttpScraperHttp]; tests a fake. */
fun interface ScraperHttp {
    /** Reads at most [maxBytes] of the body; [HttpReply.tooBig] when there was more. Throws IOException offline. */
    fun get(url: String, maxBytes: Int): HttpReply
}

/** A status code and body (empty unless 2xx). */
class HttpReply(val code: Int, val body: ByteArray, val tooBig: Boolean = false)

/** The build's developer credentials (spec §8). toString hides them. */
class SsDevCredentials private constructor(val devId: String, val devPassword: String, val softname: String) {
    override fun toString(): String = "SsDevCredentials(softname=$softname)"

    companion object {
        /** Null (ScreenScraper hidden) when the build has no credentials. */
        fun of(devId: String, devPassword: String, softname: String): SsDevCredentials? {
            if (devId.isBlank() || devPassword.isBlank()) return null
            return SsDevCredentials(devId.trim(), devPassword.trim(), softname)
        }
    }
}

/** The player's optional ScreenScraper login. toString hides the password. */
class SsUser(val ssid: String, val password: String) {
    override fun toString(): String = "SsUser($ssid)"
}

sealed interface SsResult<out T> {
    data class Ok<T>(val value: T) : SsResult<T>

    data object NotFound : SsResult<Nothing>

    data class Failed(val reason: SsFailure) : SsResult<Nothing>
}

/**
 * Why ScreenScraper gave nothing, worded from its API page (webapi2.php). [stopsRun]: it would happen for every game,
 * so Scrape library stops.
 */
enum class SsFailure(val message: String, val stopsRun: Boolean) {
    OFFLINE("Couldn't reach ScreenScraper", false),
    BAD_REPLY("ScreenScraper sent something unusable", false),
    SLOW_DOWN("ScreenScraper is busy. Try again later", true),
    QUOTA("Today's ScreenScraper quota is used up. Try again tomorrow", true),
    MEMBERS_ONLY("ScreenScraper is open to members only right now. Log in, or try again later", true),
    CLOSED("ScreenScraper's API is closed for now. Try again later", true),
    DEV_REFUSED("ScreenScraper refused this build's developer credentials", true),
    LOGIN("ScreenScraper didn't accept that user name and password", true),
    APP_REFUSED("ScreenScraper doesn't accept this version of SNES Duo", true)
}

/**
 * ScreenScraper API v2 (spec §8). One request at a time (a lock across all callers, so `maxthreads` ≥ 1 holds),
 * at least a second apart or slower if `maxrequestspermin` asks; HTTP 429 waits 2, 4 and 8 s and retries; HTTP
 * 430/431 or a used-up quota in a reply stops requests for an hour. Only https URLs on screenscraper.fr are fetched.
 * Never logs: URLs carry credentials. The waits suspend (a cancelled caller stops at once, also while queued behind
 * another request); the HTTP call itself blocks: call on Dispatchers.IO.
 */
class ScreenScraperClient(
    private val http: ScraperHttp,
    private val dev: SsDevCredentials,
    private val user: () -> SsUser?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    private val lock = Mutex()
    private var lastRequestAt: Long? = null

    @Volatile private var pausedUntil = Long.MIN_VALUE

    /** The quota ScreenScraper last reported, if any: sets the pace. */
    @Volatile private var quota: SsQuota? = null

    /** `jeuInfos`: the game for this ROM, by its checksums, name and size. */
    suspend fun gameInfo(rom: RomIdentity): SsResult<SsGame> = json("jeuInfos.php", infoParams(rom), user()) {
        ScreenScraperJson.game(it)
    }

    /** `jeuRecherche`: up to 30 SNES games for a name. */
    suspend fun search(query: String): SsResult<List<SsGame>> =
        json("jeuRecherche.php", listOf("systemeid" to SNES, "recherche" to query), user()) {
            ScreenScraperJson.search(it)
        }

    /** `ssuserInfos`: Ok when ScreenScraper answers for exactly this user, before the login is stored. */
    suspend fun checkLogin(candidate: SsUser): SsResult<SsQuota> {
        val reply = json("ssuserInfos.php", emptyList(), candidate) { body ->
            ScreenScraperJson.quota(body)?.takeIf { ScreenScraperJson.userId(body).equals(candidate.ssid, true) }
        }
        val badReply = reply is SsResult.Failed && reply.reason == SsFailure.BAD_REPLY
        return if (reply is SsResult.NotFound || badReply) SsResult.Failed(SsFailure.LOGIN) else reply
    }

    /** Downloads an image, at most [CoverImages.MAX_INPUT_BYTES]. */
    suspend fun download(media: SsMedia): SsResult<ByteArray> = if (isScreenScraperHttps(media.url)) {
        exchange(media.url, CoverImages.MAX_INPUT_BYTES)
    } else {
        SsResult.Failed(SsFailure.BAD_REPLY)
    }

    private suspend fun <T : Any> json(
        endpoint: String,
        params: List<Pair<String, String>>,
        login: SsUser?,
        parse: (ByteArray) -> T?
    ): SsResult<T> = when (val reply = exchange(url(endpoint, params, login), MAX_JSON_BYTES)) {
        is SsResult.Ok -> {
            ScreenScraperJson.quota(reply.value)?.let(::noteQuota)
            parse(reply.value)?.let { SsResult.Ok(it) } ?: SsResult.Failed(SsFailure.BAD_REPLY)
        }
        is SsResult.Failed -> reply
        SsResult.NotFound -> SsResult.NotFound
    }

    private fun noteQuota(q: SsQuota) {
        quota = q
        if (q.exhausted) pausedUntil = clock() + QUOTA_PAUSE_MS
    }

    private suspend fun exchange(url: String, maxBytes: Int): SsResult<ByteArray> = lock.withLock {
        if (clock() < pausedUntil) return SsResult.Failed(SsFailure.QUOTA)
        val reply = send(url, maxBytes) ?: return SsResult.Failed(SsFailure.OFFLINE)
        val failure = failureFor(reply.code)
        if (failure == SsFailure.QUOTA) pausedUntil = clock() + QUOTA_PAUSE_MS
        when {
            failure != null -> SsResult.Failed(failure)
            reply.code == HTTP_NOT_FOUND -> SsResult.NotFound
            reply.code != HTTP_OK || reply.tooBig -> SsResult.Failed(SsFailure.BAD_REPLY) // 3xx included
            else -> SsResult.Ok(reply.body)
        }
    }

    /** A paced request, retried after HTTP 429 with growing waits; null when the network failed. */
    private suspend fun send(url: String, maxBytes: Int): HttpReply? {
        var wait = FIRST_BACKOFF_MS
        var retries = 0
        var reply = paced(url, maxBytes)
        while (reply != null && reply.code == HTTP_TOO_MANY && retries < RETRIES_AFTER_429) {
            sleep(wait)
            wait *= 2
            retries++
            reply = paced(url, maxBytes)
        }
        return reply
    }

    private suspend fun paced(url: String, maxBytes: Int): HttpReply? {
        lastRequestAt?.let { last ->
            val wait = last + minIntervalMs() - clock()
            if (wait > 0) sleep(wait)
        }
        lastRequestAt = clock()
        return try {
            http.get(url, maxBytes)
        } catch (ignored: IOException) {
            null
        }
    }

    private fun minIntervalMs(): Long {
        val perMinute = quota?.maxRequestsPerMin?.takeIf { it > 0 } ?: return MIN_INTERVAL_MS
        return maxOf(MIN_INTERVAL_MS, MINUTE_MS / perMinute)
    }

    private fun failureFor(code: Int): SsFailure? = when (code) {
        401 -> SsFailure.MEMBERS_ONLY
        403 -> SsFailure.DEV_REFUSED
        423 -> SsFailure.CLOSED
        426 -> SsFailure.APP_REFUSED
        HTTP_TOO_MANY -> SsFailure.SLOW_DOWN
        430, 431 -> SsFailure.QUOTA
        in 500..599 -> SsFailure.OFFLINE
        else -> null
    }

    private fun url(endpoint: String, params: List<Pair<String, String>>, login: SsUser?): String {
        val all = buildList {
            add("devid" to dev.devId)
            add("devpassword" to dev.devPassword)
            add("softname" to dev.softname)
            add("output" to "json")
            login?.let {
                add("ssid" to it.ssid)
                add("sspassword" to it.password)
            }
            addAll(params)
        }
        return BASE + endpoint + "?" + all.joinToString("&") { (k, v) -> k + "=" + encode(v) }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun infoParams(rom: RomIdentity) = listOf(
        "systemeid" to SNES,
        "romtype" to "rom",
        "crc" to rom.crcHex,
        "md5" to rom.md5,
        "romnom" to rom.romName.take(MAX_ROMNOM_CHARS),
        "romtaille" to rom.romSize.toString()
    )

    private fun isScreenScraperHttps(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (ignored: URISyntaxException) {
            return false
        }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return uri.scheme == "https" && (host == HOST || host.endsWith(".$HOST"))
    }

    companion object {
        /** ScreenScraper's id for the Super Nintendo. */
        const val SNES = "4"
        const val MAX_JSON_BYTES = 1024 * 1024

        /** A ROM file name longer than this is cut: no real name is, and the URL stays sane. */
        const val MAX_ROMNOM_CHARS = 200
        private const val BASE = "https://api.screenscraper.fr/api2/"
        private const val HOST = "screenscraper.fr"
        private const val HTTP_OK = 200
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY = 429
        private const val RETRIES_AFTER_429 = 3
        private const val FIRST_BACKOFF_MS = 2_000L
        private const val MIN_INTERVAL_MS = 1_000L
        private const val MINUTE_MS = 60_000L
        private const val QUOTA_PAUSE_MS = 60 * 60 * 1000L
    }
}
