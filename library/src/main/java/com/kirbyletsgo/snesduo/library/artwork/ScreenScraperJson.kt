package com.kirbyletsgo.snesduo.library.artwork

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A ScreenScraper image. [url] carries the credentials, so toString leaves it out: never log it. */
class SsMedia(val type: String, val region: String, val url: String, val format: String) {
    override fun toString(): String = "SsMedia($type, $region, $format)"
}

/** A ScreenScraper game: its id, its names by region and its images. */
data class SsGame(val id: String, val names: Map<String, String>, val medias: List<SsMedia>)

/** The quota in `response.ssuser`; a field ScreenScraper left out is null. */
data class SsQuota(
    val requestsToday: Int?,
    val maxRequestsPerDay: Int?,
    val maxRequestsPerMin: Int?,
    val koToday: Int?,
    val maxKoPerDay: Int?
) {
    /** No more requests today: the daily quota, or the daily allowance of unknown ROMs, is used up. */
    val exhausted: Boolean get() = reached(requestsToday, maxRequestsPerDay) || reached(koToday, maxKoPerDay)

    private fun reached(count: Int?, max: Int?): Boolean {
        val limit = max?.takeIf { it > 0 } ?: return false
        return (count ?: 0) >= limit
    }
}

/**
 * Parses ScreenScraper's JSON replies (`output=json`). Anything unexpected gives null or empty. Android's org.json
 * returns "null" from optString for a JSON null, so text fields go through [text].
 */
object ScreenScraperJson {
    fun game(body: ByteArray): SsGame? = response(body)?.optJSONObject("jeu")?.let(::parseGame)

    fun search(body: ByteArray): List<SsGame> =
        objects(response(body)?.optJSONArray("jeux")).mapNotNull(::parseGame).distinctBy { it.id }

    fun quota(body: ByteArray): SsQuota? = response(body)?.optJSONObject("ssuser")?.let { u ->
        SsQuota(
            requestsToday = u.intOrNull("requeststoday"),
            maxRequestsPerDay = u.intOrNull("maxrequestsperday"),
            maxRequestsPerMin = u.intOrNull("maxrequestspermin"),
            koToday = u.intOrNull("requestskotoday"),
            maxKoPerDay = u.intOrNull("maxrequestskoperday")
        )
    }

    fun userId(body: ByteArray): String? =
        response(body)?.optJSONObject("ssuser")?.text("id")?.takeIf { it.isNotEmpty() }

    private fun response(body: ByteArray): JSONObject? = try {
        JSONObject(String(body, Charsets.UTF_8)).optJSONObject("response")
    } catch (ignored: JSONException) {
        null
    }

    private fun parseGame(o: JSONObject): SsGame? {
        val id = o.text("id").takeIf { it.isNotEmpty() } ?: return null
        val names = objects(o.optJSONArray("noms"))
            .mapNotNull { n -> n.text("text").takeIf { it.isNotBlank() }?.let { n.text("region") to it } }
            .toMap()
        val medias = objects(o.optJSONArray("medias")).mapNotNull { m ->
            m.text("url").takeIf { it.isNotEmpty() }
                ?.let { SsMedia(m.text("type"), m.text("region"), it, m.text("format")) }
        }
        return SsGame(id, names, medias)
    }

    private fun objects(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    /** A text field; "" when it's missing or JSON null. */
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    private fun JSONObject.intOrNull(key: String): Int? = if (isNull(key)) null else optInt(key, -1).takeIf { it >= 0 }
}

/** ScreenScraper region codes for a ROM header's country, and the box-2D to use (spec §8). */
object ScreenScraperRegions {
    const val BOX_2D = "box-2D"
    private val FALLBACK = listOf("us", "eu", "jp", "wor", "ss")
    private val BY_COUNTRY = mapOf(
        "USA" to listOf("us"), "CAN" to listOf("us"), "JPN" to listOf("jp"), "EUR" to listOf("eu"),
        "SCN" to listOf("eu"), "HOL" to listOf("nl", "eu"), "FRA" to listOf("fr", "eu"), "NOE" to listOf("de", "eu"),
        "ESP" to listOf("sp", "eu"), "ITA" to listOf("it", "eu"), "AUS" to listOf("au", "eu"),
        "BRA" to listOf("br", "us"), "KOR" to listOf("kr", "jp"), "ROC" to listOf("tw", "jp")
    )

    /** The header country's regions, then world, then the other big regions, then ScreenScraper's own. */
    fun chain(country: String): List<String> {
        val own = BY_COUNTRY[country] ?: return FALLBACK
        return (own + "wor" + FALLBACK).distinct()
    }

    /** The first box-2D in [chain] order, else any box-2D, else null. */
    fun pickBox(medias: List<SsMedia>, chain: List<String>): SsMedia? {
        val boxes = medias.filter { it.type == BOX_2D }
        return chain.firstNotNullOfOrNull { region -> boxes.firstOrNull { it.region == region } }
            ?: boxes.minByOrNull { it.region }
    }

    fun name(game: SsGame, chain: List<String>): String =
        chain.firstNotNullOfOrNull { game.names[it] } ?: game.names.values.firstOrNull() ?: game.id
}
