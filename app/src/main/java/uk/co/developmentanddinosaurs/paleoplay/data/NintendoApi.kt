package uk.co.developmentanddinosaurs.paleoplay.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Base64

/** Nintendo no longer accepts the sign-in, so its owner has to sign in again. */
class NintendoSignedOutException : IOException("Nintendo ended the sign-in")

/** What Museum is sent. It has nothing that says whose Nintendo account it is. */
@Serializable
data class NintendoReport(val account: String, val titles: List<Title>, val days: List<Day>) {
    @Serializable
    data class Title(
        val titleId: String,
        val name: String,
        val platform: String,
        val minutes: Int,
        val firstPlayed: String,
        val lastPlayed: String,
    )

    @Serializable
    data class Day(val date: String, val titles: List<DayTitle>)

    @Serializable
    data class DayTitle(val titleId: String, val minutes: Int)
}

/**
 * Reads a player's own play history from the service behind the Nintendo Store app.
 *
 * Nintendo has no public way to do this, so it signs in as that app does, and Nintendo can change
 * or block it. How the service works was learnt from Vestigo (MIT, github.com/cmgfender/playtracker).
 *
 * Has no Android dependencies, so unit tests can run it against a stand-in server.
 */
class NintendoApi(
    private val accountsUrl: String = "https://accounts.nintendo.com",
    private val historyUrl: String = "https://app-api.znej.nintendo.com",
) {
    @Serializable
    private data class SessionReply(@SerialName("session_token") val sessionToken: String = "")

    @Serializable
    private data class TokenRequest(
        @SerialName("client_id") val clientId: String,
        @SerialName("session_token") val sessionToken: String,
        @SerialName("grant_type") val grantType: String,
    )

    @Serializable
    private data class TokenReply(
        @SerialName("access_token") val accessToken: String = "",
        @SerialName("id_token") val idToken: String = "",
    )

    @Serializable
    private data class History(
        val playHistories: List<Played>? = null,
        val recentPlayHistories: List<RecentDay> = emptyList(),
        val hiddenTitleList: JsonArray = JsonArray(emptyList()),
    )

    @Serializable
    private data class Played(
        val titleId: String = "",
        val titleName: String = "",
        val platform: String = "",
        val totalPlayedMinutes: Int = 0,
        val firstPlayedAt: String = "",
        val lastPlayedAt: String = "",
    )

    @Serializable
    private data class RecentDay(val playedDate: String = "", val dailyPlayHistories: List<Played> = emptyList())

    /** Nintendo's sign-in page. The password is only ever typed there, in the browser. */
    fun signInUrl(attempt: MuseumApi.Attempt): String = "$accountsUrl/connect/1.0.0/authorize?" + form(
        "state" to attempt.state,
        "redirect_uri" to "$REDIRECT_SCHEME://auth",
        "client_id" to CLIENT_ID,
        // The service turns away a sign-in that asks for less, though this only reads play history.
        "scope" to "openid user user.mii user.email user.links[].id",
        "response_type" to "session_token_code",
        "session_token_code_challenge" to attempt.challenge,
        "session_token_code_challenge_method" to "S256",
        "theme" to "login_form",
    )

    /** Swaps the one-use code from the sign-in page for a key that lasts about two years. */
    fun session(code: String, attempt: MuseumApi.Attempt): String {
        val body = form(
            "client_id" to CLIENT_ID,
            "session_token_code" to code,
            "session_token_code_verifier" to attempt.verifier,
        )
        val reply = send("$accountsUrl/connect/1.0.0/api/session_token", "application/x-www-form-urlencoded", body)
        return json.decodeFromString<SessionReply>(reply).sessionToken.ifEmpty { throw NintendoSignedOutException() }
    }

    fun playHistory(session: String, zone: ZoneId = ZoneId.systemDefault()): NintendoReport {
        val request = TokenRequest(CLIENT_ID, session, "urn:ietf:params:oauth:grant-type:jwt-bearer-session-token")
        val tokens = json.decodeFromString<TokenReply>(
            send("$accountsUrl/connect/1.0.0/api/token", "application/json", json.encodeToString(request)),
        )
        val account = accountOf(tokens.idToken) ?: accountOf(tokens.accessToken)
            ?: throw IOException("Nintendo's reply wasn't what the app expected")
        val url = "$historyUrl/api/v2.0/users/me/play_histories"
        val reply = try {
            send(url, bearer = tokens.accessToken)
        } catch (e: NintendoSignedOutException) {
            if (tokens.idToken.isEmpty()) throw e
            send(url, bearer = tokens.idToken) // it has taken either
        }
        return parse(reply, account, zone)
    }

    private fun send(url: String, type: String? = null, body: String? = null, bearer: String? = null): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "play-history-sync") // it doesn't pretend to be Nintendo's app
            if (bearer != null) {
                conn.setRequestProperty("Authorization", "Bearer $bearer")
                conn.setRequestProperty("gentry-locale", "en-US") // also decides the language of the names
            }
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", type)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            return when (val status = conn.responseCode) {
                in 200..299 -> conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                400, 401, 403 -> throw NintendoSignedOutException()
                590 -> throw IOException("Nintendo is down for maintenance")
                else -> throw IOException("Nintendo returned an error ($status)")
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val CLIENT_ID = "5c38e31cd085304b"
        const val REDIRECT_SCHEME = "npf$CLIENT_ID"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        /** The values after the # in the link the sign-in page sends back. */
        fun linkValues(fragment: String?): Map<String, String> = fragment.orEmpty().split('&').mapNotNull {
            val (key, value) = it.split('=', limit = 2).takeIf { pair -> pair.size == 2 } ?: return@mapNotNull null
            key to URLDecoder.decode(value, "UTF-8")
        }.toMap()

        fun parse(reply: String, account: String, zone: ZoneId): NintendoReport {
            val history = json.decodeFromString<History>(reply)
            val played = history.playHistories ?: throw IOException("Nintendo's reply wasn't what the app expected")
            val hidden = history.hiddenTitleList.mapNotNull { idIn(it) }.toSet()
            // A game played on both consoles is listed once for each.
            val titles = played
                .filter { it.titleId.isNotEmpty() && it.totalPlayedMinutes > 0 && it.titleId.lowercase() !in hidden }
                .map {
                    NintendoReport.Title(
                        titleId = it.titleId.lowercase(),
                        name = it.titleName,
                        platform = if (it.platform == "BEE") "Nintendo Switch 2" else "Nintendo Switch",
                        minutes = it.totalPlayedMinutes,
                        firstPlayed = localDate(it.firstPlayedAt, zone),
                        lastPlayed = localDate(it.lastPlayedAt, zone),
                    )
                }
            val sent = titles.map { it.titleId }.toSet()
            val days = history.recentPlayHistories
                .filter { it.playedDate.length >= 10 }
                .groupBy { it.playedDate.take(10) } // already the player's own date
                .map { (date, parts) ->
                    val minutes = parts.flatMap { it.dailyPlayHistories }
                        .groupBy({ it.titleId.lowercase() }, { it.totalPlayedMinutes })
                        .mapValues { it.value.sum() }
                        .filter { it.key in sent && it.value > 0 }
                    NintendoReport.Day(date, minutes.map { NintendoReport.DayTitle(it.key, it.value) })
                }
                .filter { it.titles.isNotEmpty() }
            return NintendoReport(account, titles, days)
        }

        private fun idIn(hidden: JsonElement): String? = when (hidden) {
            is JsonPrimitive -> hidden.contentOrNull
            is JsonObject -> (hidden["titleId"] as? JsonPrimitive)?.contentOrNull
            else -> null
        }?.lowercase()

        private fun localDate(time: String, zone: ZoneId): String = runCatching {
            OffsetDateTime.parse(time).atZoneSameInstant(zone).toLocalDate()
        }.recoverCatching { LocalDate.parse(time.take(10)) }.map { it.toString() }.getOrDefault("")

        /** A hash, so Museum can tell two accounts apart without learning either's Nintendo ID. */
        private fun accountOf(token: String): String? = runCatching {
            val payload = String(Base64.getUrlDecoder().decode(token.split('.')[1]), Charsets.UTF_8)
            val id = (json.parseToJsonElement(payload).jsonObject["sub"] as JsonPrimitive).content
            val hash = MessageDigest.getInstance("SHA-256").digest("museum-nintendo:$id".toByteArray(Charsets.UTF_8))
            Base64.getUrlEncoder().withoutPadding().encodeToString(hash)
        }.getOrNull()

        private fun form(vararg values: Pair<String, String>): String =
            values.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }
}
