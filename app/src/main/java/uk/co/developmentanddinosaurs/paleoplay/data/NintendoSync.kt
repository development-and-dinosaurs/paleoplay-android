package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.net.Uri

/** Signs in to a player's Nintendo account and sends its play history to Museum. The sign-in stays here. */
class NintendoSync(
    context: Context,
    private val museum: MuseumSync,
    private val api: NintendoApi = NintendoApi(),
) {
    private val prefs = prefs(context)
    private val box = SecretBox("nintendo_session")

    private val session: String?
        get() = prefs.getString(KEY_SESSION, null)?.let(box::unlock)

    val isConnected: Boolean
        get() = prefs.contains(KEY_SESSION)

    /** Starts signing in, and returns Nintendo's page to open in the browser. */
    fun startConnecting(): Uri {
        val attempt = MuseumApi.newAttempt()
        prefs.edit().putString(KEY_VERIFIER, attempt.verifier).putString(KEY_STATE, attempt.state).apply()
        return Uri.parse(api.signInUrl(attempt))
    }

    /** Finishes signing in with the link Nintendo sent back. Throws if it can't. */
    fun finishConnecting(link: Uri) {
        val verifier = prefs.getString(KEY_VERIFIER, null)
        val state = prefs.getString(KEY_STATE, null)
        val values = NintendoApi.linkValues(link.encodedFragment)
        // Any app or site can open this link, so only accept the reply to our own request.
        if (verifier == null || state == null || values["state"] != state) {
            error("That sign-in has expired, so try again")
        }
        prefs.edit().remove(KEY_VERIFIER).remove(KEY_STATE).apply()
        val code = values["session_token_code"] ?: error("Nintendo sign-in was cancelled")
        val session = api.session(code, MuseumApi.Attempt(verifier, state))
        prefs.edit().putString(KEY_SESSION, box.lock(session)).apply()
    }

    fun disconnect() = prefs.edit().clear().apply()

    fun send(): MuseumSync.Result = synchronized(lock) {
        val key = session ?: run {
            disconnect()
            return MuseumSync.Result("Nintendo needs you to sign in again")
        }
        try {
            val report = api.playHistory(key)
            if (report.titles.isEmpty()) return MuseumSync.Result("Nintendo: no play history yet")
            museum.sendNintendo(report)
            MuseumSync.Result("Nintendo: sent ${report.titles.map { it.titleId }.distinct().size} games")
        } catch (e: NintendoSignedOutException) {
            // Unless its owner has signed in again in the meantime.
            if (session == key) disconnect()
            MuseumSync.Result("Nintendo needs you to sign in again")
        } catch (e: MuseumDisconnectedException) {
            MuseumSync.Result("Museum disconnected this device. Connect it again to keep syncing")
        } catch (e: Exception) {
            MuseumSync.Result("Nintendo sync failed: ${e.message ?: "no connection"}", retry = true)
        }
    }

    companion object {
        private val lock = Any()
        private const val KEY_SESSION = "session"
        private const val KEY_VERIFIER = "verifier"
        private const val KEY_STATE = "state"

        // Kept apart from the other settings because backups leave this file out.
        private fun prefs(context: Context) = context.getSharedPreferences("nintendo", Context.MODE_PRIVATE)

        /** Signs out, so that whoever connects Museum next doesn't get someone else's games. */
        fun forget(context: Context) = prefs(context).edit().clear().apply()
    }
}
