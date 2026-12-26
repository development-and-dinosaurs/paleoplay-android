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
import java.security.SecureRandom
import java.util.Base64

/** Museum no longer accepts this device's key, because its owner disconnected it. */
class MuseumDisconnectedException : IOException("Disconnected from Museum")

/** Museum understood the request but won't do it. Asking again straight away won't help. */
class MuseumRefusedException(val status: Int, message: String) : IOException(message)

/** Talks to Museum. Has no Android dependencies, so unit tests can run it against a real server. */
class MuseumApi(private val baseUrl: String = "https://museum.rexremix.games") {

    /** Secrets for one attempt to connect. Museum only ever sees the verifier's hash until the end. */
    data class Attempt(val verifier: String, val state: String) {
        val challenge: String
            get() = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }

    @Serializable
    data class Connection(val token: String, val username: String)

    @Serializable
    private data class ConnectRequest(val code: String, val verifier: String, val deviceId: String, val name: String)

    @Serializable
    private data class PlaytimeRequest(val days: List<DailyUsageExport>)

    @Serializable
    private data class ErrorBody(val error: String = "")

    /** The page where the owner agrees to connect this device. */
    fun connectUrl(attempt: Attempt): String =
        "$baseUrl/connect-device?challenge=${attempt.challenge}&state=${URLEncoder.encode(attempt.state, "UTF-8")}"

    fun connect(code: String, attempt: Attempt, deviceId: String, name: String): Connection =
        json.decodeFromString(
            send("POST", "/api/device/connect", null, json.encodeToString(ConnectRequest(code, attempt.verifier, deviceId, name))),
        )

    fun sendPlaytime(token: String, days: List<DailyUsageExport>) {
        send("POST", "/api/device/playtime", token, json.encodeToString(PlaytimeRequest(days)))
    }

    fun sendNintendo(token: String, report: NintendoReport) {
        send("POST", "/api/device/nintendo", token, json.encodeToString(report))
    }

    fun sendPlayStation(token: String, report: PlayStationReport) {
        send("POST", "/api/device/playstation", token, json.encodeToString(report))
    }

    /** The lists Museum wants the trophies of, and the titles to look up if any of those are new to it. */
    @Serializable
    data class TrophiesWanted(val wanted: List<String> = emptyList(), val titles: List<String> = emptyList())

    fun sendTrophies(token: String, report: TrophyReport): TrophiesWanted =
        json.decodeFromString(send("POST", "/api/device/playstation/trophies", token, json.encodeToString(report)))

    /** The games Museum wants the achievements of. */
    @Serializable
    data class AchievementsWanted(val wanted: List<String> = emptyList())

    fun sendXbox(token: String, report: XboxReport): AchievementsWanted =
        json.decodeFromString(send("POST", "/api/device/xbox", token, json.encodeToString(report)))

    /** A screenshot this device has. The hash is the SHA-256 of its file. */
    @Serializable
    data class ScreenshotInfo(val hash: String, @SerialName("package") val packageName: String, val date: String)

    @Serializable
    private data class ScreenshotList(val screenshots: List<ScreenshotInfo>)

    /** The hashes of the screenshots to send, and how many are of games Museum hasn't looked up yet. */
    @Serializable
    data class ScreenshotsWanted(val wanted: List<String> = emptyList(), val waiting: Int = 0)

    fun wantedScreenshots(token: String, screenshots: List<ScreenshotInfo>): ScreenshotsWanted =
        json.decodeFromString(
            send("POST", "/api/device/screenshots/wanted", token, json.encodeToString(ScreenshotList(screenshots))),
        )

    fun sendScreenshot(token: String, info: ScreenshotInfo, mimeType: String, bytes: ByteArray) {
        val query = "package=${URLEncoder.encode(info.packageName, "UTF-8")}&date=${URLEncoder.encode(info.date, "UTF-8")}"
        send("POST", "/api/device/screenshots?$query", token, mimeType, bytes)
    }

    fun disconnect(token: String) {
        send("DELETE", "/api/device", token, null)
    }

    private fun send(method: String, path: String, token: String?, body: String?): String =
        send(method, path, token, "application/json", body?.toByteArray(Charsets.UTF_8))

    private fun send(method: String, path: String, token: String?, contentType: String, body: ByteArray?): String {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.setRequestProperty("Content-Type", contentType)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            if (status in 200..299) {
                return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            }
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED && token != null) throw MuseumDisconnectedException()
            val text = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val reason = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrDefault("")
            val message = reason.ifEmpty { "Museum returned an error ($status)" }
            if (status in 400..499 || status == HTTP_INSUFFICIENT_STORAGE) throw MuseumRefusedException(status, message)
            throw IOException(message)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val HTTP_INSUFFICIENT_STORAGE = 507

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun newAttempt(): Attempt = Attempt(randomToken(32), randomToken(16))

        private fun randomToken(bytes: Int): String = encode(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

        private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
