package uk.co.developmentanddinosaurs.paleoplay.data

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.time.ZoneId
import java.util.Base64

class NintendoApiTest {
    private val london = ZoneId.of("Europe/London")
    private val requests = mutableListOf<String>()
    private var historyStatus = 200
    private var refuseAccessToken = false
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                requests += body
                val (status, reply) = when (request.path) {
                    "/connect/1.0.0/api/session_token" ->
                        if ("session_token_code=good" in body) 200 to """{"session_token":"long-lived"}""" else 400 to "{}"
                    "/connect/1.0.0/api/token" ->
                        if ("long-lived" in body) 200 to """{"access_token":"${jwt("user-1")}.a","id_token":"${jwt("user-1")}.i","expires_in":900}""" else 400 to "{}"
                    "/api/v2.0/users/me/play_histories" -> when {
                        request.getHeader("gentry-locale") == null -> 400 to "{}"
                        refuseAccessToken && request.getHeader("Authorization").orEmpty().endsWith(".a") -> 403 to "Forbidden"
                        else -> historyStatus to HISTORY
                    }
                    else -> 404 to ""
                }
                return MockResponse().setResponseCode(status).setBody(reply)
            }
        }
        start()
    }
    private val base = server.url("").toString().trimEnd('/')
    private val api = NintendoApi(base, base)

    @After
    fun stop() = server.shutdown()

    @Test
    fun signsInAndReadsPlayHistory() {
        val attempt = MuseumApi.newAttempt()
        val session = api.session("good", attempt)
        assertEquals("long-lived", session)
        assertTrue("session_token_code_verifier=${attempt.verifier}" in requests.single())

        val report = api.playHistory(session, london)
        assertEquals(
            listOf(
                NintendoReport.Title("0100f2c0115b6000", "Tears of the Kingdom", "Nintendo Switch", 6000, "2023-05-12", "2026-12-24"),
                NintendoReport.Title("0100f2c0115b6000", "Tears of the Kingdom", "Nintendo Switch 2", 900, "2025-06-05", ""),
            ),
            report.titles,
        )
        // Both consoles on one day are added up, and hidden and unlisted games are left out.
        assertEquals(listOf(NintendoReport.Day("2026-12-24", listOf(NintendoReport.DayTitle("0100f2c0115b6000", 45)))), report.days)
        assertTrue(Regex("[\\w-]{43}").matches(report.account))
        assertFalse("user-1" in report.toString())
    }

    @Test
    fun theSignInPageNeverGetsTheVerifier() {
        val attempt = MuseumApi.newAttempt()
        val url = NintendoApi().signInUrl(attempt)
        assertFalse(attempt.verifier in url)
        val query = NintendoApi.linkValues(URI(url).rawQuery)
        assertEquals("accounts.nintendo.com", URI(url).host)
        assertEquals(attempt.challenge, query["session_token_code_challenge"])
        assertEquals(attempt.state, query["state"])
        assertEquals("npf5c38e31cd085304b://auth", query["redirect_uri"])
    }

    @Test
    fun readsTheLinkSentBack() {
        val values = NintendoApi.linkValues("session_state=x%2By&session_token_code=a.b-c&state=s")
        assertEquals(mapOf("session_state" to "x+y", "session_token_code" to "a.b-c", "state" to "s"), values)
        assertEquals(emptyMap<String, String>(), NintendoApi.linkValues(null))
    }

    @Test
    fun aRefusedSignInIsNotAPassingFault() {
        assertThrows(NintendoSignedOutException::class.java) { api.session("used", MuseumApi.newAttempt()) }
        assertThrows(NintendoSignedOutException::class.java) { api.playHistory("revoked", london) }
        historyStatus = 590
        val e = assertThrows(IOException::class.java) { api.playHistory("long-lived", london) }
        assertFalse(e is NintendoSignedOutException)
    }

    @Test
    fun usesTheOtherTokenIfTheFirstIsRefused() {
        refuseAccessToken = true
        assertEquals(2, api.playHistory("long-lived", london).titles.size)
    }

    @Test
    fun anUnexpectedReplyIsAnErrorNotAnEmptyLog() {
        assertThrows(Exception::class.java) { NintendoApi.parse("""{"message":"hello"}""", "a", london) }
        assertThrows(Exception::class.java) { NintendoApi.parse("<html>", "a", london) }
    }

    private fun jwt(id: String) = "h." + Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"$id"}""".toByteArray())

    private companion object {
        const val HISTORY = """{
            "playHistories":[
                {"titleId":"0100F2C0115B6000","titleName":"Tears of the Kingdom","platform":"HAC","imageUrl":"x","totalPlayedMinutes":6000,"firstPlayedAt":"2023-05-12T10:00:00+09:00","lastPlayedAt":"2026-12-25T01:00:00+09:00"},
                {"titleId":"0100f2c0115b6000","titleName":"Tears of the Kingdom","platform":"BEE","totalPlayedMinutes":900,"firstPlayedAt":"2025-06-05T10:00:00+09:00","lastPlayedAt":null},
                {"titleId":"01006F8002326000","titleName":"Hidden","platform":"HAC","totalPlayedMinutes":100},
                {"titleId":"0100000000010000","titleName":"Hidden Too","platform":"HAC","totalPlayedMinutes":10},
                {"titleId":"0100152000022000","titleName":"Never played","platform":"HAC","totalPlayedMinutes":0}],
            "hiddenTitleList":["01006F8002326000",{"titleId":"0100000000010000"}],
            "recentPlayHistories":[
                {"playedDate":"2026-12-24T00:00:00+09:00","dailyPlayHistories":[
                    {"titleId":"0100F2C0115B6000","platform":"BEE","totalPlayedMinutes":40},
                    {"titleId":"0100f2c0115b6000","platform":"HAC","totalPlayedMinutes":5},
                    {"titleId":"01006F8002326000","totalPlayedMinutes":9}]},
                {"playedDate":"2026-12-23","dailyPlayHistories":[]}]}"""
    }
}
