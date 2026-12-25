package uk.co.developmentanddinosaurs.paleoplay.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Base64

/** Microsoft no longer accepts the sign-in, so its owner has to sign in again. */
class XboxSignedOutException : IOException("Microsoft ended the sign-in")

/** What Museum is sent. It has nothing that says whose Xbox account it is. */
@Serializable
data class XboxReport(val account: String, val titles: List<Title>) {
    @Serializable
    data class Title(
        val titleId: String,
        val name: String,
        /** What the game runs on. Xbox doesn't say which of them it was played on. */
        val devices: List<String>,
        val minutes: Int,
        val lastPlayed: String,
        val earned: Int,
        val gamerscore: Int,
        val total: Int,
        /** Only sent if Museum asks for them. */
        val unlocked: List<Achievement>? = null,
    )

    @Serializable
    data class Achievement(
        val id: String,
        val name: String,
        val description: String,
        val icon: String,
        val gamerscore: Int,
        val rarity: Double,
        val unlockTime: Long,
    )
}

/**
 * Reads a player's own games and achievements from Xbox's service.
 *
 * Microsoft has no open way to do this. It signs in with the registration that OpenXbox shares in
 * its xbox-webapi library, which Microsoft can change or block at any time.
 *
 * Has no Android dependencies, so unit tests can run it against a stand-in server.
 */
class XboxApi(private val standIn: String? = null, private val pauseMillis: Long = 200) {
    /** Microsoft replaces the refresh token as it's used, so the newest one has to be kept. */
    @Serializable
    data class Tokens(
        @SerialName("access_token") val access: String = "",
        @SerialName("refresh_token") val refresh: String = "",
    )

    /** Lets the app read one player's games for a few hours. */
    class Session internal constructor(internal val xuid: String, internal val authorization: String) {
        /** A hash, so Museum can tell two accounts apart without learning either's Xbox ID. */
        val account: String
            get() = encode(sha256("museum-xbox:$xuid"))
    }

    @Serializable
    private data class UserRequest(
        @SerialName("Properties") val properties: UserProperties,
        @SerialName("RelyingParty") val relyingParty: String = "http://auth.xboxlive.com",
        @SerialName("TokenType") val tokenType: String = "JWT",
    )

    @Serializable
    private data class UserProperties(
        @SerialName("RpsTicket") val ticket: String,
        @SerialName("AuthMethod") val method: String = "RPS",
        @SerialName("SiteName") val site: String = "user.auth.xboxlive.com",
    )

    @Serializable
    private data class XstsRequest(
        @SerialName("Properties") val properties: XstsProperties,
        @SerialName("RelyingParty") val relyingParty: String = "http://xboxlive.com",
        @SerialName("TokenType") val tokenType: String = "JWT",
    )

    @Serializable
    private data class XstsProperties(
        @SerialName("UserTokens") val tokens: List<String>,
        @SerialName("SandboxId") val sandbox: String = "RETAIL",
    )

    @Serializable
    private data class XboxToken(
        @SerialName("Token") val token: String = "",
        @SerialName("DisplayClaims") val claims: Claims = Claims(),
    )

    @Serializable
    private data class Claims(val xui: List<Map<String, String>> = emptyList())

    @Serializable
    private data class Refusal(@SerialName("XErr") val code: Long = 0)

    @Serializable
    private data class TitlePage(val titles: List<Played>? = null)

    @Serializable
    private data class Played(
        val titleId: String = "",
        val name: String = "",
        val type: String = "",
        val devices: List<String> = emptyList(),
        val achievement: Progress? = null,
        val titleHistory: History? = null,
    )

    @Serializable
    private data class Progress(
        val currentAchievements: Int = 0,
        val totalAchievements: Int = 0,
        val currentGamerscore: Int = 0,
    )

    @Serializable
    private data class History(val lastTimePlayed: String = "")

    @Serializable
    private data class StatsRequest(val xuids: List<String>, val stats: List<StatName>, val arrangebyfield: String = "xuid")

    @Serializable
    private data class StatName(val titleId: String, val name: String = "MinutesPlayed")

    @Serializable
    private data class StatsReply(val statlistscollection: List<StatList>? = null)

    @Serializable
    private data class StatList(val stats: List<Stat> = emptyList())

    @Serializable
    private data class Stat(val titleid: String = "", val name: String = "", val value: String = "")

    @Serializable
    private data class AchievementPage(val achievements: List<Listed>? = null, val pagingInfo: Paging? = null)

    @Serializable
    private data class Paging(val continuationToken: String? = null)

    /** Covers both kinds: the Xbox 360's have the time, points and picture in other places. */
    @Serializable
    private data class Listed(
        val id: String = "",
        val name: String = "",
        val description: String = "",
        val lockedDescription: String = "",
        val progressState: String = "",
        val progression: Progression? = null,
        val rewards: List<Reward> = emptyList(),
        val mediaAssets: List<Media> = emptyList(),
        val rarity: Rarity? = null,
        val unlocked: Boolean = false,
        val unlockedOnline: Boolean = false,
        val timeUnlocked: String = "",
        val gamerscore: Int = 0,
        val imageId: Long = 0,
    )

    @Serializable
    private data class Progression(val timeUnlocked: String = "")

    @Serializable
    private data class Reward(val type: String = "", val value: String = "")

    @Serializable
    private data class Media(val url: String = "")

    @Serializable
    private data class Rarity(val currentPercentage: Double = 0.0)

    private class NotFoundException : IOException("Xbox returned an error (404)")

    /** Microsoft's sign-in page. The password is only ever typed there, in the browser. */
    fun signInUrl(attempt: MuseumApi.Attempt): String = "${at("login.live.com")}/oauth20_authorize.srf?" + form(
        "client_id" to CLIENT_ID,
        "response_type" to "code",
        "approval_prompt" to "auto",
        "scope" to SCOPE,
        "redirect_uri" to REDIRECT,
        "state" to attempt.state,
        "code_challenge" to attempt.challenge,
        "code_challenge_method" to "S256",
        "prompt" to "select_account",
    )

    /** Swaps the one-use code from the sign-in page for a key that lasts about three months. */
    fun signIn(code: String, attempt: MuseumApi.Attempt): Tokens = tokens(
        "grant_type" to "authorization_code",
        "code" to code,
        "code_verifier" to attempt.verifier,
        "redirect_uri" to REDIRECT,
    )

    fun refresh(key: String): Tokens = tokens("grant_type" to "refresh_token", "refresh_token" to key)

    fun open(tokens: Tokens): Session {
        val user = json.decodeFromString<XboxToken>(
            send("${at("user.auth.xboxlive.com")}/user/authenticate", body = json.encodeToString(UserRequest(UserProperties("d=${tokens.access}")))),
        )
        val reply = json.decodeFromString<XboxToken>(
            send("${at("xsts.auth.xboxlive.com")}/xsts/authorize", body = json.encodeToString(XstsRequest(XstsProperties(listOf(user.token))))),
        )
        val claims = reply.claims.xui.firstOrNull().orEmpty()
        val xuid = claims["xid"]
        val hash = claims["uhs"]
        if (reply.token.isEmpty() || xuid.isNullOrEmpty() || hash == null) throw IOException(UNEXPECTED)
        return Session(xuid, "XBL3.0 x=$hash;${reply.token}")
    }

    /** Every game but those Xbox only noticed on a PC, which are other stores' and have no details. */
    fun games(session: Session, zone: ZoneId = ZoneId.systemDefault()): XboxReport {
        val url = "${at("titlehub.xboxlive.com")}/users/xuid(${session.xuid})/titles/titlehistory/decoration/achievement,scid?maxItems=$MAX_TITLES"
        val played = json.decodeFromString<TitlePage>(send(url, session, version = 2)).titles ?: throw IOException(UNEXPECTED)
        val games = played.filter { it.type == "Game" && it.titleId.isNotEmpty() && it.devices.any { d -> d != "Win32" } }.distinctBy { it.titleId }
        val minutes = minutes(session, games.filter { "Xbox360" !in it.devices }.map { it.titleId })
        return XboxReport(
            session.account,
            games.map {
                XboxReport.Title(
                    titleId = it.titleId,
                    name = it.name,
                    devices = it.devices,
                    minutes = minutes[it.titleId] ?: 0,
                    lastPlayed = localDate(it.titleHistory?.lastTimePlayed.orEmpty(), zone),
                    earned = it.achievement?.currentAchievements ?: 0,
                    gamerscore = it.achievement?.currentGamerscore ?: 0,
                    total = it.achievement?.totalAchievements ?: 0,
                )
            },
        )
    }

    private fun minutes(session: Session, titleIds: List<String>): Map<String, Int> {
        val all = mutableMapOf<String, Int>()
        for (some in titleIds.chunked(STATS_AT_ONCE)) {
            val body = json.encodeToString(StatsRequest(listOf(session.xuid), some.map { StatName(it) }))
            val lists = json.decodeFromString<StatsReply>(send("${at("userstats.xboxlive.com")}/batch", session, 2, body)).statlistscollection
                ?: throw IOException(UNEXPECTED)
            for (stat in lists.flatMap { it.stats }) {
                val minutes = stat.value.toDoubleOrNull()?.toInt() ?: continue
                if (stat.name == "MinutesPlayed" && minutes > 0) all[stat.titleid] = minutes
            }
            Thread.sleep(pauseMillis)
        }
        return all
    }

    /** The same game with the achievements a player has earned in it. */
    fun withAchievements(session: Session, title: XboxReport.Title): XboxReport.Title {
        val old = "Xbox360" in title.devices
        val listed = mutableListOf<Listed>()
        val base = "${at("achievements.xboxlive.com")}/users/xuid(${session.xuid})/achievements?titleId=${title.titleId}&maxItems=$PAGE_SIZE"
        var next: String? = null
        var pages = 0
        do {
            if (pages++ == MAX_PAGES) throw IOException("Xbox listed more than the app expected")
            val url = base + next?.let { "&" + form("continuationToken" to it) }.orEmpty()
            val page = try {
                json.decodeFromString<AchievementPage>(send(url, session, version = if (old) 1 else 2))
            } catch (e: NotFoundException) {
                break // the game has none any more
            }
            Thread.sleep(pauseMillis)
            listed += page.achievements ?: throw IOException(UNEXPECTED)
            next = page.pagingInfo?.continuationToken?.ifEmpty { null }
        } while (next != null)
        val earned = listed.filter { if (old) it.unlocked || it.unlockedOnline else it.progressState == "Achieved" }
        return title.copy(
            total = maxOf(title.total, listed.size),
            unlocked = earned.map {
                XboxReport.Achievement(
                    id = it.id,
                    name = it.name.trim(),
                    description = it.description.ifEmpty { it.lockedDescription }.trim(),
                    icon = if (old) oldIcon(title.titleId, it.imageId) else it.mediaAssets.firstOrNull()?.url.orEmpty(),
                    gamerscore = if (old) it.gamerscore else it.rewards.firstOrNull { r -> r.type == "Gamerscore" }?.value?.toIntOrNull() ?: 0,
                    rarity = it.rarity?.currentPercentage ?: 0.0,
                    unlockTime = unlockTime(if (old) it.timeUnlocked else it.progression?.timeUnlocked.orEmpty()),
                )
            },
        )
    }

    private fun tokens(vararg values: Pair<String, String>): Tokens {
        val body = form("client_id" to CLIENT_ID, "scope" to SCOPE, *values)
        val tokens = json.decodeFromString<Tokens>(send("${at("login.live.com")}/oauth20_token.srf", body = body, signingIn = true))
        if (tokens.access.isEmpty() || tokens.refresh.isEmpty()) throw IOException(UNEXPECTED)
        return tokens
    }

    private fun at(host: String): String = standIn?.let { "$it/$host" } ?: "https://$host"

    private fun send(url: String, session: Session? = null, version: Int = 1, body: String? = null, signingIn: Boolean = false): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Language", "en-US") // decides the language of the names
            conn.setRequestProperty("User-Agent", "play-history-sync")
            if (!signingIn) conn.setRequestProperty("x-xbl-contract-version", "$version")
            session?.let { conn.setRequestProperty("Authorization", it.authorization) }
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", if (signingIn) "application/x-www-form-urlencoded" else "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            if (status in 200..299) return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val text = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            when (runCatching { json.decodeFromString<Refusal>(text).code }.getOrDefault(0)) {
                2148916233 -> throw IOException("that Microsoft account has no Xbox profile")
                2148916235 -> throw IOException("Xbox isn't available in that account's country")
                2148916238 -> throw IOException("that's a child account, so an adult has to add it to a Microsoft family first")
            }
            throw when {
                status == 401 || signingIn && status == 400 -> XboxSignedOutException()
                status == 404 -> NotFoundException()
                status == 429 -> IOException("Xbox is busy, so it'll be tried again later")
                else -> IOException("Xbox returned an error ($status)")
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        // OpenXbox's registration, from its xbox-webapi library. It's a desktop app's, so it has no
        // secret, and Microsoft sends the sign-in to this address on the device itself.
        private const val CLIENT_ID = "388ea51c-0b25-4029-aae2-17df49d23905"
        private const val SCOPE = "Xboxlive.signin Xboxlive.offline_access"
        const val REDIRECT_PORT = 8080
        const val REDIRECT_PATH = "/auth/callback"
        private const val REDIRECT = "http://localhost:$REDIRECT_PORT$REDIRECT_PATH"

        private const val UNEXPECTED = "Xbox's reply wasn't what the app expected"
        private const val MAX_TITLES = 5000
        private const val STATS_AT_ONCE = 25
        private const val PAGE_SIZE = 1000
        private const val MAX_PAGES = 50

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
            isLenient = true // some IDs come as numbers
        }

        private fun time(text: String): OffsetDateTime? =
            runCatching { OffsetDateTime.parse(text) }.getOrNull()?.takeIf { it.year >= 2005 } // before that means never

        private fun localDate(text: String, zone: ZoneId): String = time(text)?.atZoneSameInstant(zone)?.toLocalDate()?.toString().orEmpty()

        private fun unlockTime(text: String): Long = time(text)?.toEpochSecond() ?: 0

        private fun oldIcon(titleId: String, imageId: Long): String {
            val title = titleId.toLongOrNull()
            if (title == null || imageId <= 0) return ""
            return "https://image-ssl.xboxlive.com/global/t.${title.toString(16).padStart(8, '0')}/ach/0/${imageId.toString(16)}"
        }

        private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

        private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        private fun form(vararg values: Pair<String, String>): String =
            values.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }
}
