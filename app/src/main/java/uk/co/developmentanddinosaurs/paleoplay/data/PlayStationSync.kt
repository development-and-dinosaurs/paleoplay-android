package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.net.Uri

/** Signs in to a player's PlayStation account and sends its games and trophies to Museum. The sign-in stays here. */
class PlayStationSync(
    context: Context,
    private val museum: MuseumSync,
    private val api: PlayStationApi = PlayStationApi(),
) {
    private val prefs = prefs(context)
    private val box = SecretBox("playstation_session")

    private val session: String?
        get() = prefs.getString(KEY_SESSION, null)?.let(box::unlock)

    val isConnected: Boolean
        get() = prefs.contains(KEY_SESSION)

    /** Starts signing in, and returns Sony's page to open in the browser. */
    fun startConnecting(): Uri {
        val state = MuseumApi.newAttempt().state
        prefs.edit().putString(KEY_STATE, state).apply()
        return Uri.parse(api.signInUrl(state))
    }

    /** Finishes signing in with the link Sony sent back. Throws if it can't. */
    fun finishConnecting(link: Uri) {
        val state = prefs.getString(KEY_STATE, null)
        // Any app or site can open this link, so only accept the reply to our own request.
        if (state == null || link.getQueryParameter("state") != state) error("That sign-in has expired, so try again")
        prefs.edit().remove(KEY_STATE).apply()
        val code = link.getQueryParameter("code") ?: error("PlayStation sign-in was cancelled")
        synchronized(lock) { save(api.signIn(code).refresh) }
    }

    fun disconnect() = prefs.edit().clear().apply()

    fun send(): MuseumSync.Result = synchronized(lock) {
        val key = session ?: run {
            disconnect()
            return MuseumSync.Result("PlayStation needs you to sign in again")
        }
        try {
            val tokens = api.refresh(key)
            // Its owner may have disconnected in the meantime.
            if (!isConnected) return MuseumSync.Result("PlayStation disconnected")
            save(tokens.refresh)
            val report = api.games(tokens)
            if (report.titles.isNotEmpty()) museum.sendPlayStation(report)
            MuseumSync.Result("PlayStation: sent ${report.titles.size} games, ${sendTrophies(tokens, report.account)}")
        } catch (e: PlayStationSignedOutException) {
            disconnect()
            MuseumSync.Result("PlayStation needs you to sign in again")
        } catch (e: MuseumDisconnectedException) {
            MuseumSync.Result("Museum disconnected this device. Connect it again to keep syncing")
        } catch (e: Exception) {
            MuseumSync.Result("PlayStation sync failed: ${e.message ?: "no connection"}", retry = true)
        }
    }

    /** Sends the trophies Museum doesn't have yet, a few games at a time so that a long list isn't lost halfway. */
    private fun sendTrophies(tokens: PlayStationApi.Tokens, account: String): String {
        val sets = api.trophySets(tokens)
        val reply = museum.sendTrophies(TrophyReport(account, sets))
        val wanted = sets.filter { it.id in reply.wanted }
        val now = wanted.take(MAX_SETS)
        val links = if (now.isEmpty()) emptyMap() else api.trophyLinks(tokens, reply.titles)
        val alone = links.filterValues { it.size == 1 }
        val shared = links.filterValues { it.size > 1 }
        var trophies = 0
        for (some in now.chunked(SETS_AT_ONCE)) {
            val full = some.map { set ->
                set.copy(
                    titleIds = alone.filterValues { set.id in it }.keys.toList(),
                    partOf = shared.filterValues { set.id in it }.keys.toList(),
                    unlocked = api.trophies(tokens, set),
                )
            }
            museum.sendTrophies(TrophyReport(account, full))
            trophies += full.sumOf { it.unlocked.orEmpty().size }
        }
        val left = wanted.size - now.size
        return when {
            wanted.isEmpty() -> "no new trophies"
            left > 0 -> "$trophies trophies ($left games left for next time)"
            else -> "$trophies trophies"
        }
    }

    // Written before anything else happens, as the key it replaces may no longer work.
    private fun save(key: String) {
        prefs.edit().putString(KEY_SESSION, box.lock(key)).commit()
    }

    companion object {
        private val lock = Any()
        private const val MAX_SETS = 100 // each takes two requests, and Sony limits how many it answers
        private const val SETS_AT_ONCE = 10
        private const val KEY_SESSION = "session"
        private const val KEY_STATE = "state"

        // Kept apart from the other settings because backups leave this file out.
        private fun prefs(context: Context) = context.getSharedPreferences("playstation", Context.MODE_PRIVATE)

        /** Signs out, so that whoever connects Museum next doesn't get someone else's games. */
        fun forget(context: Context) = prefs(context).edit().clear().apply()
    }
}
