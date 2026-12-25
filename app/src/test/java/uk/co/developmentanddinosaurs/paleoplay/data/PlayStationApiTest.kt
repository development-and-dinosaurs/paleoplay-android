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
                    "/api/trophy/v1/users/me/trophyTitles" -> 200 to SETS
                    "/api/trophy/v1/users/me/npCommunicationIds/NPWR00001_00/trophyGroups/all/trophies" ->
                        if (url.queryParameter("npServiceName") == "trophy") 200 to EARNED else 400 to "{}"
                    "/api/trophy/v1/npCommunicationIds/NPWR00001_00/trophyGroups/all/trophies" -> 200 to ABOUT
                    "/api/trophy/v1/users/me/titles/trophyTitles" -> {
                        val ids = url.queryParameter("npTitleIds")!!.split(',')
                        if ("BAD" in ids) 404 to "{}" else 200 to ids.joinToString(",", """{"titles":[""", "]}") {
                            """{"npTitleId":"$it","trophyTitles":[{"npCommunicationId":"for-$it"}]}"""
                        }
                    }
                    else -> 404 to ""
                }
                return MockResponse().setResponseCode(status).setBody(reply)
            }
        }
        start()
    }
    private val base = server.url("").toString().trimEnd('/')
    private val api = PlayStationApi(base, base, pauseMillis = 0)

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
    fun readsTrophiesButNotHiddenLists() {
        val tokens = api.signIn("good")
        val sets = api.trophySets(tokens)
        assertEquals(listOf("NPWR00003_00", "NPWR00001_00"), sets.map { it.id })
        val set = sets.last()
        assertEquals(TrophyReport.Set("NPWR00001_00", "A Game", "PS3,PSVITA", 13, 2, "2020-01-01T00:00:00Z"), set)
        assertEquals(
            listOf(
                TrophyReport.Trophy(0, "First", "Do it", "platinum", "https://image.api.playstation.com/a.png", 12.5, 1577836800),
                TrophyReport.Trophy(2, "Trophy 2", "", "bronze", "", 0.0, 0),
            ),
            api.trophies(tokens, set),
        )
    }

    @Test
    fun oneUnknownTitleDoesNotSpoilTheRest() {
        val tokens = api.signIn("good")
        val links = api.trophyLinks(tokens, listOf("A", "B", "BAD", "C", "D", "E", "F"))
        assertEquals(setOf("A", "B", "C", "D", "E", "F"), links.keys)
        assertEquals(listOf("for-F"), links["F"])
        assertEquals(emptyMap<String, List<String>>(), api.trophyLinks(tokens, emptyList()))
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
        const val SETS = """{"trophyTitles":[
            {"npServiceName":"trophy","npCommunicationId":"NPWR00001_00","trophySetVersion":"01.00","trophyTitleName":"A Game","trophyTitlePlatform":"PS3,PSVITA","definedTrophies":{"bronze":10,"silver":2,"gold":0,"platinum":1},"earnedTrophies":{"bronze":1,"silver":0,"gold":0,"platinum":1},"progress":20,"hiddenFlag":false,"lastUpdatedDateTime":"2020-01-01T00:00:00Z"},
            {"npCommunicationId":"NPWR00002_00","trophyTitleName":"Hidden","trophyTitlePlatform":"PS4","definedTrophies":{"bronze":1},"earnedTrophies":{"bronze":1},"hiddenFlag":true,"lastUpdatedDateTime":"2020-01-02T00:00:00Z"},
            {"npCommunicationId":"NPWR00003_00","trophyTitleName":"Newer","trophyTitlePlatform":"PS5","definedTrophies":{"bronze":1},"earnedTrophies":{"bronze":0},"lastUpdatedDateTime":"2021-01-01T00:00:00Z"}
            ],"totalItemCount":3}"""
        const val EARNED = """{"trophies":[
            {"trophyId":0,"trophyHidden":false,"earned":true,"earnedDateTime":"2020-01-01T00:00:00Z","trophyType":"platinum","trophyRare":1,"trophyEarnedRate":"12.5"},
            {"trophyId":1,"earned":false,"trophyType":"gold","trophyEarnedRate":"1.0"},
            {"trophyId":2,"earned":true,"trophyType":"bronze"}],"totalItemCount":3}"""
        const val ABOUT = """{"trophies":[
            {"trophyId":0,"trophyType":"platinum","trophyName":"First","trophyDetail":"Do it","trophyIconUrl":"https://image.api.playstation.com/a.png","trophyGroupId":"default"},
            {"trophyId":1,"trophyName":"Second"},{"trophyId":2}],"totalItemCount":3}"""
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
