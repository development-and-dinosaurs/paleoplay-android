package uk.co.developmentanddinosaurs.paleoplay.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.time.LocalDate

/** Connects this device to its owner's Museum account and sends their playtime there. */
class MuseumSync(private val context: Context, private val api: MuseumApi = MuseumApi()) {
    // Kept apart from the other settings because backups leave this file out.
    private val prefs = context.getSharedPreferences("museum", Context.MODE_PRIVATE)

    data class Result(val message: String, val retry: Boolean = false)

    val username: String?
        get() = prefs.getString(KEY_USERNAME, null)

    val isConnected: Boolean
        get() = token != null

    /** Off until this device's owner turns it on, and again if they connect another account. */
    var sendsScreenshots: Boolean
        get() = prefs.getBoolean(KEY_SCREENSHOTS, false)
        set(on) = prefs.edit().putBoolean(KEY_SCREENSHOTS, on).apply()

    /** The screenshots Museum had dealt with, when they were last all sent. */
    var settledScreenshots: Set<String>
        get() = prefs.getStringSet(KEY_SETTLED, emptySet())?.toSet() ?: emptySet()
        set(names) = prefs.edit().putStringSet(KEY_SETTLED, names).apply()

    private val token: String?
        get() = prefs.getString(KEY_TOKEN, null)

    /** Starts connecting, and returns the page to open in the browser. */
    fun startConnecting(): Uri {
        val attempt = MuseumApi.newAttempt()
        // Saved because Android may close the app while the browser is open.
        prefs.edit().putString(KEY_VERIFIER, attempt.verifier).putString(KEY_STATE, attempt.state).apply()
        return Uri.parse(api.connectUrl(attempt))
    }

    /** Finishes connecting with the link Museum sent back. Throws if it can't. */
    fun finishConnecting(link: Uri) {
        val verifier = prefs.getString(KEY_VERIFIER, null)
        val state = prefs.getString(KEY_STATE, null)
        val code = link.getQueryParameter("code")
        // Any app or site can open this link, so only accept the reply to our own request.
        if (verifier == null || state == null || code == null || link.getQueryParameter("state") != state) {
            error("That link has expired, so connect again")
        }
        prefs.edit().remove(KEY_VERIFIER).remove(KEY_STATE).apply()
        val connection = api.connect(code, MuseumApi.Attempt(verifier, state), deviceId(), deviceName())
        prefs.edit()
            .putString(KEY_TOKEN, connection.token)
            .putString(KEY_USERNAME, connection.username)
            .remove(KEY_HISTORY_SENT)
            .remove(KEY_SCREENSHOTS)
            .remove(KEY_SETTLED)
            .apply()
    }

    /** Forgets the account here even if Museum can't be reached. Returns whether Museum was told. */
    fun disconnect(): Boolean {
        val old = token ?: return true
        forget()
        return try {
            api.disconnect(old)
            true
        } catch (_: MuseumDisconnectedException) {
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Sends recent days. The first sync after connecting goes back as far as Android remembers. */
    fun sendRecent(store: PreferencesStore, includeToday: Boolean): Result = synchronized(lock) {
        val key = token ?: return Result("Not connected to Museum")
        if (!UsageCollector.hasUsageAccessPermission(context)) {
            return Result("Museum needs Usage Access")
        }
        try {
            val today = LocalDate.now()
            val daysBack = if (prefs.getBoolean(KEY_HISTORY_SENT, false)) 7 else 30
            val days = (daysBack downTo (if (includeToday) 0 else 1))
                .map {
                    UsageCollector.collectForDate(
                        context = context,
                        date = today.minusDays(it.toLong()),
                        includedPackages = store.getCustomIncludedPackages(),
                        excludedPackages = store.getExcludedPackages(),
                    )
                }
                .filter { it.games.isNotEmpty() }
            api.sendPlaytime(key, days)
            prefs.edit().putBoolean(KEY_HISTORY_SENT, true).apply()
            Result("Museum: sent ${days.size} day(s), ${days.sumOf { d -> d.games.sumOf { it.minutes } }}m")
        } catch (e: MuseumDisconnectedException) {
            // Unless the owner has reconnected in the meantime.
            if (token == key) forget()
            Result("Museum disconnected this device. Connect it again to keep syncing")
        } catch (e: Exception) {
            Result("Museum sync failed: ${e.message ?: "no connection"}", retry = true)
        }
    }

    /** Sends what was read from a Nintendo account. Throws if it can't. */
    fun sendNintendo(report: NintendoReport) = withKey { api.sendNintendo(it, report) }

    /** Sends what was read from a PlayStation account. Throws if it can't. */
    fun sendPlayStation(report: PlayStationReport) = withKey { api.sendPlayStation(it, report) }

    /** Sends trophies, and returns what else Museum wants. Throws if it can't. */
    fun sendTrophies(report: TrophyReport): MuseumApi.TrophiesWanted = withKey { api.sendTrophies(it, report) }

    /** Sends what was read from an Xbox account, and returns what else Museum wants. Throws if it can't. */
    fun sendXbox(report: XboxReport): MuseumApi.AchievementsWanted = withKey { api.sendXbox(it, report) }

    /** Asks which screenshots to send. Throws if it can't. */
    fun wantedScreenshots(screenshots: List<MuseumApi.ScreenshotInfo>): MuseumApi.ScreenshotsWanted =
        withKey { api.wantedScreenshots(it, screenshots) }

    /** Sends one screenshot. Throws if it can't. */
    fun sendScreenshot(info: MuseumApi.ScreenshotInfo, mimeType: String, bytes: ByteArray) =
        withKey { api.sendScreenshot(it, info, mimeType, bytes) }

    private fun <T> withKey(send: (String) -> T): T {
        val key = token ?: throw MuseumDisconnectedException()
        return try {
            send(key)
        } catch (e: MuseumDisconnectedException) {
            if (token == key) forget()
            throw e
        }
    }

    private fun forget() {
        prefs.edit().clear().apply()
        NintendoSync.forget(context)
        PlayStationSync.forget(context)
        XboxSync.forget(context)
    }

    // Android makes a different one for each app, and keeps it if the app is reinstalled.
    @SuppressLint("HardwareIds")
    private fun deviceId(): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)

    // The model rather than the name its owner gave it, which often includes their own.
    private fun deviceName(): String {
        val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        return if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model".trim()
    }

    private companion object {
        val lock = Any()
        const val KEY_TOKEN = "token"
        const val KEY_USERNAME = "username"
        const val KEY_VERIFIER = "verifier"
        const val KEY_STATE = "state"
        const val KEY_HISTORY_SENT = "history_sent"
        const val KEY_SCREENSHOTS = "screenshots"
        const val KEY_SETTLED = "settled_screenshots"
    }
}
