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

class PlayStationApiTest {
    private val london = ZoneId.of("Europe/London")
    private var gamesStatus = 200
    private var secondPage = SECOND
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val body = request.body.readUtf8()
                val (status, reply) = when (url.encodedPath) {
                    "/api/authz/v3/oauth/token" -> when {
                        !request.getHeader("Authorization").orEmpty().startsWith("Basic ") -> 401 to "{}"
                        "code=good" in body && "authorization_code" in body -> 200 to tokens("key-1")
                        "refresh_token=key-1" in body -> 200 to tokens("key-2")
                        else -> 400 to """{"error":"invalid_grant"}"""
                    }
                    "/api/gamelist/v2/users/me/titles" -> when {
                        request.getHeader("Authorization") != "Bearer ${jwt("user-1")}" -> 401 to "{}"
                        gamesStatus != 200 -> gamesStatus to "{}"
                        url.queryParameter("offset") == "0" -> 200 to FIRST
                        else -> 200 to secondPage
                    }
                    else -> 404 to ""
                }
                return MockResponse().setResponseCode(status).setBody(reply)
            }
        }
        start()
    }
    private val base = server.url("").toString().trimEnd('/')
    private val api = PlayStationApi(base, base)

    @After
    fun stop() = server.shutdown()

    @Test
    fun signsInAndReadsEveryPage() {
        val signedIn = api.signIn("good")
        assertEquals("key-1", signedIn.refresh)
        val tokens = api.refresh(signedIn.refresh)
        assertEquals("key-2", tokens.refresh)

        val report = api.games(tokens, london)
        assertEquals(
            listOf(
                PlayStationReport.Title("CUSA01433_00", "Rocket League®", "PS4", 13736, "2015-07-10", "2024-08-04", false),
                PlayStationReport.Title("PPSA01433_00", "Rocket League®", "PS5", 5, "2024-01-01", "", false),
                PlayStationReport.Title("CUSA00004_00", "Delisted", "PS4", 26, "", "", true),
                PlayStationReport.Title("PPSA00005_00", "Video app", "PS5", 222, "", "", true),
            ),
            report.titles,
        )
        assertTrue(Regex("[\\w-]{43}").matches(report.account))
        assertFalse("user-1" in report.toString())
    }

    @Test
    fun theSignInPageIsSonysAndCarriesTheState() {
        val url = URI(PlayStationApi().signInUrl("a b"))
        assertEquals("ca.account.sony.com", url.host)
        assertTrue("state=a+b" in url.rawQuery)
        assertTrue("redirect_uri=com.scee.psxandroid.scecompcall%3A%2F%2Fredirect" in url.rawQuery)
    }

    @Test
    fun aRefusedSignInIsNotAPassingFault() {
        assertThrows(PlayStationSignedOutException::class.java) { api.signIn("used") }
        assertThrows(PlayStationSignedOutException::class.java) { api.refresh("expired") }
        val tokens = api.signIn("good")
        for (status in listOf(400, 403, 429, 503)) {
            gamesStatus = status
            val e = assertThrows(IOException::class.java) { api.games(tokens, london) }
            assertFalse("$status", e is PlayStationSignedOutException)
        }
        gamesStatus = 401
        assertThrows(PlayStationSignedOutException::class.java) { api.games(tokens, london) }
    }

    @Test
    fun anUnexpectedReplyIsAnErrorNotAShorterLog() {
        val tokens = api.signIn("good")
        secondPage = """{"message":"hello"}"""
        assertThrows(IOException::class.java) { api.games(tokens, london) }
        secondPage = "<html>"
        assertThrows(Exception::class.java) { api.games(tokens, london) }
    }

    private fun jwt(id: String) = "h." + Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"$id"}""".toByteArray()) + ".s"
    private fun tokens(key: String) = """{"access_token":"${jwt("user-1")}","refresh_token":"$key","id_token":"${jwt("user-1")}","expires_in":3599}"""

    private companion object {
        const val FIRST = """{"titles":[
            {"titleId":"CUSA01433_00","name":"Rocket League®","category":"ps4_game","service":"none","playCount":100,"playDuration":"PT228H56M33S","firstPlayedDateTime":"2015-07-10T19:40:19Z","lastPlayedDateTime":"2024-08-03T23:28:27.12Z","concept":{"id":1}},
            {"titleId":"CUSA00002_00","name":"Only seconds","category":"ps4_game","playDuration":"PT33S"},
            {"titleId":"CUSA00003_00","name":"No time","category":"ps4_game","playDuration":null}
            ],"totalItemCount":5,"nextOffset":3}"""
        const val SECOND = """{"titles":[
            {"titleId":"PPSA01433_00","name":"Rocket League®","category":"ps5_native_game","playDuration":"PT5M","firstPlayedDateTime":"2024-01-01T10:00:00Z","lastPlayedDateTime":null},
            {"titleId":"CUSA00004_00","name":"Delisted","category":"unknown","playDuration":"PT26M"},
            {"titleId":"PPSA00005_00","name":"Video app","playDuration":"PT3H42M"},
            {"titleId":"X","name":"A PC game","category":"pspc_game","playDuration":"PT5H"}
            ],"totalItemCount":5,"nextOffset":null}"""
    }
}
