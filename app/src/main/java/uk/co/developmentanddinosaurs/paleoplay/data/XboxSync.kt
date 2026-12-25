package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.net.Uri

/** Signs in to a player's Xbox account and sends its games and achievements to Museum. The sign-in stays here. */
class XboxSync(
    context: Context,
    private val museum: MuseumSync,
    private val api: XboxApi = XboxApi(),
) {
    private val prefs = prefs(context)
    private val box = SecretBox("xbox_session")

    private val session: String?
        get() = prefs.getString(KEY_SESSION, null)?.let(box::unlock)

    val isConnected: Boolean
        get() = prefs.contains(KEY_SESSION)

    /** A sign-in that's under way. Microsoft's page sends the browser back to this device, so the app waits for it. */
    inner class SignIn internal constructor(private val attempt: MuseumApi.Attempt) : AutoCloseable {
        private val listener = SignInListener(XboxApi.REDIRECT_PATH, XboxApi.REDIRECT_PORT, attempt.state)

        /** Microsoft's page to open in the browser. */
        val page: Uri = Uri.parse(api.signInUrl(attempt))

        /** Waits for the player to sign in, and returns the one-use code. Throws if they don't. */
        fun await(): String = listener.await(SIGN_IN_MILLIS)

        fun finish(code: String) = synchronized(lock) { save(api.signIn(code, attempt).refresh) }

        override fun close() = listener.close()
    }

    fun startConnecting(): SignIn = SignIn(MuseumApi.newAttempt())

    fun disconnect() = prefs.edit().clear().apply()

    fun send(): MuseumSync.Result = synchronized(lock) {
        val key = session ?: run {
            disconnect()
            return MuseumSync.Result("Xbox needs you to sign in again")
        }
        try {
            val tokens = api.refresh(key)
            // Its owner may have disconnected in the meantime.
            if (!isConnected) return MuseumSync.Result("Xbox disconnected")
            save(tokens.refresh)
            val session = api.open(tokens)
            val report = api.games(session)
            if (report.titles.isEmpty()) return MuseumSync.Result("Xbox: no games found")
            val asked = museum.sendXbox(report).wanted.toSet()
            val wanted = report.titles.filter { it.titleId in asked }
            val now = wanted.take(MAX_GAMES)
            var achievements = 0
            // A few games at a time, so that a long list isn't lost halfway.
            for (some in now.chunked(GAMES_AT_ONCE)) {
                val full = some.map { api.withAchievements(session, it) }
                museum.sendXbox(report.copy(titles = full))
                achievements += full.sumOf { it.unlocked.orEmpty().size }
            }
            val left = wanted.size - now.size
            val what = when {
                wanted.isEmpty() -> "no new achievements"
                left > 0 -> "$achievements achievements ($left games left for next time)"
                else -> "$achievements achievements"
            }
            MuseumSync.Result("Xbox: sent ${report.titles.size} games, $what")
        } catch (e: XboxSignedOutException) {
            disconnect()
            MuseumSync.Result("Xbox needs you to sign in again")
        } catch (e: MuseumDisconnectedException) {
            MuseumSync.Result("Museum disconnected this device. Connect it again to keep syncing")
        } catch (e: Exception) {
            MuseumSync.Result("Xbox sync failed: ${e.message ?: "no connection"}", retry = true)
        }
    }

    // Written before anything else happens, as the key it replaces may no longer work.
    private fun save(key: String) {
        prefs.edit().putString(KEY_SESSION, box.lock(key)).commit()
    }

    companion object {
        private val lock = Any()
        private const val MAX_GAMES = 200 // Xbox answers 300 requests in five minutes
        private const val GAMES_AT_ONCE = 5
        private const val SIGN_IN_MILLIS = 10 * 60_000
        private const val KEY_SESSION = "session"

        // Kept apart from the other settings because backups leave this file out.
        private fun prefs(context: Context) = context.getSharedPreferences("xbox", Context.MODE_PRIVATE)

        /** Signs out, so that whoever connects Museum next doesn't get someone else's games. */
        fun forget(context: Context) = prefs(context).edit().clear().apply()
    }
}
