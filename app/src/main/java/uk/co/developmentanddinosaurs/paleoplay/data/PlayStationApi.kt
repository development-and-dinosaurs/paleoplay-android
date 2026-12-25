package uk.co.developmentanddinosaurs.paleoplay.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Base64

/** Sony no longer accepts the sign-in, so its owner has to sign in again. */
class PlayStationSignedOutException : IOException("PlayStation ended the sign-in")

/** What Museum is sent. It has nothing that says whose PlayStation account it is. */
@Serializable
data class PlayStationReport(val account: String, val titles: List<Title>) {
    @Serializable
    data class Title(
        val titleId: String,
        val name: String,
        val platform: String,
        val minutes: Int,
        val firstPlayed: String,
        val lastPlayed: String,
        /** Sony doesn't say it's a game. Some delisted games are like this, and so are apps such as Netflix. */
        val unlabelled: Boolean,
    )
}

/** Lists of trophies, one for each game. Museum is sent the trophies themselves only if it asks. */
@Serializable
data class TrophyReport(val account: String, val sets: List<Set>) {
    @Serializable
    data class Set(
        val id: String,
        val name: String,
        val platform: String,
        val total: Int,
        val earned: Int,
        val updated: String,
        /** The titles with only this list, and those that have others too, as collections do. */
        val titleIds: List<String> = emptyList(),
        val partOf: List<String> = emptyList(),
        val unlocked: List<Trophy>? = null,
    )

    @Serializable
    data class Trophy(
        val id: Int,
        val name: String,
        val description: String,
        val type: String,
        val icon: String,
        val rarity: Double,
        val unlockTime: Long,
    )
}

/**
 * Reads a player's own games and trophies from the service behind the PlayStation App.
 *
 * Sony has no public way to do this, so it signs in as that app does, and Sony can change or block
 * it. How the service works was learnt from psn-api and PSNAWP (both MIT).
 *
 * Has no Android dependencies, so unit tests can run it against a stand-in server.
 */
class PlayStationApi(
    private val accountsUrl: String = "https://ca.account.sony.com",
    private val gamesUrl: String = "https://m.np.playstation.com",
    private val pauseMillis: Long = 200, // between trophy requests, as there can be a lot
) {
    /** Sony replaces the refresh token as it's used, so the newest one has to be kept. */
    @Serializable
    data class Tokens(
        @SerialName("access_token") val access: String = "",
        @SerialName("refresh_token") val refresh: String = "",
        @SerialName("id_token") val id: String = "",
    )

    @Serializable
    private data class Page(val titles: List<Played>? = null, val nextOffset: Int? = null)

    @Serializable
    private data class Played(
        val titleId: String = "",
        val name: String = "",
        val category: String = "",
        val playDuration: String = "",
        val firstPlayedDateTime: String = "",
        val lastPlayedDateTime: String = "",
    )

    @Serializable
    private data class SetPage(val trophyTitles: List<TrophySet>? = null, val nextOffset: Int? = null)

    @Serializable
    private data class TrophySet(
        val npServiceName: String = "",
        val npCommunicationId: String = "",
        val trophyTitleName: String = "",
        val trophyTitlePlatform: String = "",
        val definedTrophies: Map<String, Int> = emptyMap(),
        val earnedTrophies: Map<String, Int> = emptyMap(),
        val hiddenFlag: Boolean = false,
        val lastUpdatedDateTime: String = "",
    )

    @Serializable
    private data class TrophyPage(val trophies: List<Trophy>? = null, val nextOffset: Int? = null)

    @Serializable
    private data class Trophy(
        val trophyId: Int = -1,
        val trophyType: String = "",
        val trophyName: String = "",
        val trophyDetail: String = "",
        val trophyIconUrl: String = "",
        val trophyEarnedRate: String = "",
        val earned: Boolean = false,
        val earnedDateTime: String = "",
    )

    @Serializable
    private data class LinkReply(val titles: List<LinkedTitle>? = null)

    @Serializable
    private data class LinkedTitle(val npTitleId: String = "", val trophyTitles: List<TrophySet> = emptyList())

    private class NotFoundException : IOException("PlayStation returned an error (404)")

    /** Sony's sign-in page. The password is only ever typed there, in the browser. */
    fun signInUrl(state: String): String = "$accountsUrl/api/authz/v3/oauth/authorize?" + form(
        "access_type" to "offline",
        "client_id" to CLIENT_ID,
        "redirect_uri" to REDIRECT,
        "response_type" to "code",
        "scope" to SCOPE,
        "state" to state,
    )

    /** Swaps the one-use code from the sign-in page for a key that lasts about two months. */
    fun signIn(code: String): Tokens = tokens(
        "code" to code,
        "redirect_uri" to REDIRECT,
        "grant_type" to "authorization_code",
        "token_format" to "jwt",
    )

    fun refresh(key: String): Tokens = tokens(
        "refresh_token" to key,
        "grant_type" to "refresh_token",
        "token_format" to "jwt",
        "scope" to SCOPE,
    )

    fun games(tokens: Tokens, zone: ZoneId = ZoneId.systemDefault()): PlayStationReport {
        val account = accountOf(tokens.id) ?: accountOf(tokens.access)
            ?: throw IOException("PlayStation's reply wasn't what the app expected")
        val played = pages(tokens, "/api/gamelist/v2/users/me/titles") {
            val page = json.decodeFromString<Page>(it)
            page.titles to page.nextOffset
        }
        return PlayStationReport(account, played.mapNotNull { titleOf(it, zone) }.distinctBy { it.titleId to it.platform })
    }

    /** Every list of trophies but those the player has hidden, the latest first, without the trophies. */
    fun trophySets(tokens: Tokens): List<TrophyReport.Set> =
        pages(tokens, "/api/trophy/v1/users/me/trophyTitles") {
            val page = json.decodeFromString<SetPage>(it)
            page.trophyTitles to page.nextOffset
        }.filter { !it.hiddenFlag }.map {
            TrophyReport.Set(
                id = it.npCommunicationId,
                name = it.trophyTitleName,
                platform = it.trophyTitlePlatform,
                total = it.definedTrophies.values.sum(),
                earned = it.earnedTrophies.values.sum(),
                updated = it.lastUpdatedDateTime,
            )
        }.sortedByDescending { it.updated }

    /** The trophies a player has earned in one list. */
    fun trophies(tokens: Tokens, set: TrophyReport.Set): List<TrophyReport.Trophy> {
        val service = if ("PS5" in set.platform) "trophy2" else "trophy"
        val path = "npCommunicationIds/${set.id}/trophyGroups/all/trophies"
        fun read(from: String) = pages(tokens, "/api/trophy/v1/$from$path", "npServiceName" to service) {
            val page = json.decodeFromString<TrophyPage>(it)
            page.trophies to page.nextOffset
        }.also { Thread.sleep(pauseMillis) }
        val earned = read("users/me/").filter { it.earned }
        if (earned.isEmpty()) return emptyList()
        val about = read("").associateBy { it.trophyId }
        return earned.mapNotNull {
            val trophy = about[it.trophyId] ?: return@mapNotNull null
            TrophyReport.Trophy(
                id = it.trophyId,
                name = trophy.trophyName.ifEmpty { "Trophy ${it.trophyId}" },
                description = trophy.trophyDetail,
                type = it.trophyType.ifEmpty { trophy.trophyType },
                icon = trophy.trophyIconUrl,
                rarity = it.trophyEarnedRate.toDoubleOrNull() ?: 0.0,
                unlockTime = runCatching { OffsetDateTime.parse(it.earnedDateTime).toEpochSecond() }.getOrDefault(0),
            )
        }
    }

    /** Says which lists of trophies each title has. */
    fun trophyLinks(tokens: Tokens, titleIds: List<String>): Map<String, List<String>> =
        titleIds.chunked(LINKS_AT_ONCE).map { links(tokens, it) }.fold(emptyMap()) { all, some -> all + some }

    private fun links(tokens: Tokens, titleIds: List<String>): Map<String, List<String>> {
        val url = "$gamesUrl/api/trophy/v1/users/me/titles/trophyTitles?" + form("npTitleIds" to titleIds.joinToString(","))
        return try {
            Thread.sleep(pauseMillis)
            val reply = json.decodeFromString<LinkReply>(send(url, "Bearer ${tokens.access}"))
            val titles = reply.titles ?: throw IOException("PlayStation's reply wasn't what the app expected")
            titles.associate { title -> title.npTitleId to title.trophyTitles.map { it.npCommunicationId } }
        } catch (e: NotFoundException) {
            // One it doesn't know spoils the rest, so they're asked about one by one.
            if (titleIds.size == 1) emptyMap() else trophyLinksOneByOne(tokens, titleIds)
        }
    }

    private fun trophyLinksOneByOne(tokens: Tokens, titleIds: List<String>): Map<String, List<String>> =
        titleIds.map { links(tokens, listOf(it)) }.fold(emptyMap()) { all, some -> all + some }

    private fun <T> pages(tokens: Tokens, path: String, vararg query: Pair<String, String>, read: (String) -> Pair<List<T>?, Int?>): List<T> {
        val all = mutableListOf<T>()
        var offset = 0
        repeat(MAX_PAGES) {
            val url = "$gamesUrl$path?" + form(*query, "limit" to "$PAGE_SIZE", "offset" to "$offset")
            val (items, nextOffset) = read(send(url, "Bearer ${tokens.access}"))
            all += items ?: throw IOException("PlayStation's reply wasn't what the app expected")
            val next = nextOffset ?: 0
            if (next <= offset || items.isEmpty()) return all
            offset = next
        }
        throw IOException("PlayStation listed more than the app expected")
    }

    private fun tokens(vararg values: Pair<String, String>): Tokens {
        val reply = send("$accountsUrl/api/authz/v3/oauth/token", CLIENT_AUTH, form(*values), signingIn = true)
        val tokens = json.decodeFromString<Tokens>(reply)
        if (tokens.access.isEmpty() || tokens.refresh.isEmpty()) throw IOException("PlayStation's reply wasn't what the app expected")
        return tokens
    }

    private fun send(url: String, authorization: String, body: String? = null, signingIn: Boolean = false): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Language", "en-US") // decides the language of the names
            conn.setRequestProperty("User-Agent", "play-history-sync")
            conn.setRequestProperty("Authorization", authorization)
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            return when {
                status in 200..299 -> conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                status == 401 || signingIn && status == 400 -> throw PlayStationSignedOutException()
                status == 404 -> throw NotFoundException()
                status == 429 -> throw IOException("PlayStation is busy, so it'll be tried again later")
                else -> throw IOException("PlayStation returned an error ($status)")
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        // The PlayStation App's own details, as published by the projects above. Sony only answers that app.
        private const val CLIENT_ID = "09515159-7237-4370-9b40-3806e67c0891"
        private const val CLIENT_AUTH = "Basic MDk1MTUxNTktNzIzNy00MzcwLTliNDAtMzgwNmU2N2MwODkxOnVjUGprYTV0bnRCMktxc1A="
        private const val SCOPE = "psn:mobile.v2.core psn:clientapp"
        const val REDIRECT_SCHEME = "com.scee.psxandroid.scecompcall"
        private const val REDIRECT = "$REDIRECT_SCHEME://redirect"

        private const val PAGE_SIZE = 200
        private const val MAX_PAGES = 50
        private const val LINKS_AT_ONCE = 5 // Sony's limit
        private val CONSOLES = mapOf("ps4_game" to "PS4", "ps5_native_game" to "PS5")

        private const val PC_GAME = "pspc_game"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        private fun titleOf(played: Played, zone: ZoneId): PlayStationReport.Title? {
            if (played.category == PC_GAME) return null
            val console = CONSOLES[played.category]
            val minutes = runCatching { Duration.parse(played.playDuration).toMinutes() }.getOrDefault(0)
            if (played.titleId.isEmpty() || minutes !in 1..Int.MAX_VALUE) return null
            return PlayStationReport.Title(
                titleId = played.titleId,
                name = played.name,
                platform = console ?: if (played.titleId.startsWith("PPSA")) "PS5" else "PS4",
                minutes = minutes.toInt(),
                firstPlayed = localDate(played.firstPlayedDateTime, zone),
                lastPlayed = localDate(played.lastPlayedDateTime, zone),
                unlabelled = console == null,
            )
        }

        private fun localDate(time: String, zone: ZoneId): String = runCatching {
            OffsetDateTime.parse(time).atZoneSameInstant(zone).toLocalDate().toString()
        }.getOrDefault("")

        /** A hash, so Museum can tell two accounts apart without learning either's PlayStation ID. */
        private fun accountOf(token: String): String? = runCatching {
            val payload = json.parseToJsonElement(String(Base64.getUrlDecoder().decode(token.split('.')[1]), Charsets.UTF_8)).jsonObject
            val id = listOf("account_id", "sub").firstNotNullOf { (payload[it] as? JsonPrimitive)?.contentOrNull?.ifEmpty { null } }
            val hash = MessageDigest.getInstance("SHA-256").digest("museum-playstation:$id".toByteArray(Charsets.UTF_8))
            Base64.getUrlEncoder().withoutPadding().encodeToString(hash)
        }.getOrNull()

        private fun form(vararg values: Pair<String, String>): String =
            values.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }
}
