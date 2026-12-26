package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.security.MessageDigest

/** Sends screenshots of tracked games to Museum, if this device's owner has turned that on. */
class MuseumScreenshots(private val context: Context, private val museum: MuseumSync) {

    val isOn: Boolean
        get() = museum.isConnected && museum.sendsScreenshots

    /**
     * With [onlyIfChanged], does nothing if the device has the same screenshots as last time and
     * Museum has dealt with them all, as reading every file is slow.
     */
    fun send(store: PreferencesStore, onlyIfChanged: Boolean = false): MuseumSync.Result = synchronized(lock) {
        if (!ScreenshotSyncer.hasMediaPermission(context)) {
            return MuseumSync.Result("Museum screenshots need Photos access")
        }
        try {
            val found = ScreenshotSyncer.findRecentGameScreenshots(context, ScreenshotSyncer.trackedApps(context, store), DAYS_BACK)
                .filter { it.mimeType in SUPPORTED }
            val names = found.map { "${it.mediaUri} ${it.uploadName}" }.toSet()
            if (onlyIfChanged && museum.settledScreenshots.containsAll(names)) {
                return MuseumSync.Result("Museum: no new screenshots")
            }
            val files = found.mapNotNull { shot ->
                val date = ScreenshotSyncer.captureDate(shot.displayName) ?: return@mapNotNull null
                // It may have been deleted since it was listed.
                val hash = runCatching { context.contentResolver.openInputStream(shot.mediaUri)?.use(::sha256) }.getOrNull()
                    ?: return@mapNotNull null
                ScreenshotUploader.Shot(hash, shot.matchedPackage, date.toString(), shot.mimeType) {
                    context.contentResolver.openInputStream(shot.mediaUri)?.use { it.readBytes() }
                }
            }
            val uploader = ScreenshotUploader(museum::wantedScreenshots, museum::sendScreenshot) { isOn }
            val outcome = uploader.send(files)
            if (outcome.settled && files.size == found.size && isOn) museum.settledScreenshots = names
            MuseumSync.Result(outcome.message)
        } catch (e: MuseumDisconnectedException) {
            MuseumSync.Result("Museum disconnected this device. Connect it again to keep syncing")
        } catch (e: MuseumRefusedException) {
            // Such as having no space left. Trying again straight away won't help.
            MuseumSync.Result("Museum screenshots stopped: ${e.message}")
        } catch (e: Exception) {
            MuseumSync.Result("Museum screenshots failed: ${e.message ?: "no connection"}", retry = true)
        }
    }

    private companion object {
        val lock = Any()
        const val DAYS_BACK = 14
        val SUPPORTED = setOf("image/png", "image/jpeg", "image/webp")
    }
}

internal fun sha256(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(1 shl 16)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        digest.update(buffer, 0, n)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Asks which screenshots Museum wants and sends those. Has no Android dependencies, for unit tests. */
internal class ScreenshotUploader(
    private val wanted: (List<MuseumApi.ScreenshotInfo>) -> MuseumApi.ScreenshotsWanted,
    private val send: (MuseumApi.ScreenshotInfo, String, ByteArray) -> Unit,
    private val pause: () -> Unit = { Thread.sleep(MATCHING_MS) },
    private val stillOn: () -> Boolean,
) {
    class Shot(hash: String, packageName: String, date: String, val mimeType: String, val read: () -> ByteArray?) {
        val info = MuseumApi.ScreenshotInfo(hash, packageName, date)
    }

    /** Unread counts files that couldn't be opened, or weren't reached before this was turned off. */
    data class Outcome(val sent: Int, val refused: Int, val waiting: Int, val left: Int, val unread: Int = 0) {
        /** Whether there's nothing more to do for these screenshots. */
        val settled: Boolean
            get() = waiting == 0 && left == 0 && unread == 0

        val message: String
            get() = buildString {
                append(if (sent == 0) "Museum: no new screenshots" else "Museum: sent $sent screenshot(s)")
                if (left > 0) append(", $left left for next time")
                if (waiting > 0) append(", $waiting waiting for their game to appear in your log")
                if (refused > 0) append(", $refused couldn't be used")
            }
    }

    fun send(all: List<Shot>): Outcome {
        if (all.isEmpty()) return Outcome(0, 0, 0, 0)
        // Museum takes a list of up to 1,000, and these are newest first.
        val shots = all.take(MAX_LISTED)
        var reply = wanted(shots.map { it.info })
        if (reply.waiting > 0) {
            // Museum has only just been told about a new game, and needs a moment to look it up.
            pause()
            reply = wanted(shots.map { it.info })
        }
        val byHash = shots.associateBy { it.info.hash }
        val queue = reply.wanted.mapNotNull(byHash::get)
        var sent = 0
        var refused = 0
        var had = 0
        for (shot in queue.take(MAX_SENT)) {
            if (!stillOn()) break // turned off part way through
            val bytes = runCatching { shot.read() }.getOrNull() ?: continue
            try {
                send(shot.info, shot.mimeType, bytes)
                sent++
            } catch (e: MuseumRefusedException) {
                when (e.status) {
                    HttpURLConnection.HTTP_CONFLICT -> had++ // it got there another way
                    HttpURLConnection.HTTP_BAD_REQUEST,
                    HttpURLConnection.HTTP_ENTITY_TOO_LARGE,
                    HttpURLConnection.HTTP_UNSUPPORTED_TYPE -> refused++
                    else -> throw e
                }
            }
        }
        val left = (queue.size - MAX_SENT).coerceAtLeast(0)
        return Outcome(sent, refused, reply.waiting, left, unread = queue.size - left - sent - refused - had)
    }

    companion object {
        const val MAX_LISTED = 1000
        const val MAX_SENT = 60 // Android stops background work that takes over 10 minutes
        private const val MATCHING_MS = 20_000L
    }
}
