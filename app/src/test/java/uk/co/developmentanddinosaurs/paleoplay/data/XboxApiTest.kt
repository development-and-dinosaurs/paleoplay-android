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
import java.time.ZoneId

class XboxApiTest {
    private val london = ZoneId.of("Europe/London")
    private val attempt = MuseumApi.newAttempt()
    private var xsts = 200 to """{"Token":"xsts","DisplayClaims":{"xui":[{"gtg":"Someone","xid":"2535","uhs":"77"}]}}"""
    private var titles = 200 to TITLES
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val body = request.body.readUtf8()
                val version = request.getHeader("x-xbl-contract-version")
                val signedIn = request.getHeader("Authorization") == "XBL3.0 x=77;xsts"
                val (status, reply) = when (url.encodedPath.trimStart('/')) {
                    "login.live.com/oauth20_token.srf" -> when {
                        "code=good" in body && "code_verifier=${attempt.verifier}" in body -> 200 to tokens("key-1")
                        "refresh_token=key-1" in body -> 200 to tokens("key-2")
                        else -> 400 to """{"error":"invalid_grant"}"""
                    }
                    "user.auth.xboxlive.com/user/authenticate" ->
                        if (""""RpsTicket":"d=access"""" in body && """"AuthMethod":"RPS"""" in body) 200 to """{"Token":"user"}""" else 400 to ""
                    "xsts.auth.xboxlive.com/xsts/authorize" ->
                        if (""""UserTokens":["user"]""" in body && """"SandboxId":"RETAIL"""" in body) xsts else 400 to ""
                    "titlehub.xboxlive.com/users/xuid(2535)/titles/titlehistory/decoration/achievement,scid" ->
                        if (signedIn && version == "2") titles else 401 to ""
                    "userstats.xboxlive.com/batch" ->
                        if (signedIn && """"xuids":["2535"]""" in body && """"titleId":"1"""" in body && """"titleId":"3"""" !in body) 200 to STATS else 400 to ""
                    "achievements.xboxlive.com/users/xuid(2535)/achievements" -> when {
                        url.queryParameter("titleId") == "1" && version == "2" ->
                            200 to if (url.queryParameter("continuationToken") == "1 0") SECOND else FIRST
                        url.queryParameter("titleId") == "3" && version == "1" -> 200 to OLD
                        else -> 404 to ""
                    }
                    else -> 500 to ""
                }
                return MockResponse().setResponseCode(status).setBody(reply)
            }
        }
        start()
    }
    private val api = XboxApi(server.url("").toString().trimEnd('/'), pauseMillis = 0)

    @After
    fun stop() = server.shutdown()

    @Test
    fun signsInAndReadsGames() {
        val tokens = api.refresh(api.signIn("good", attempt).refresh)
        assertEquals("key-2", tokens.refresh)
        val report = api.games(api.open(tokens), london)
        assertEquals(
            listOf(
                XboxReport.Title("1", "Halo", listOf("PC", "XboxOne"), 712, "2022-07-02", 2, 25, 0),
                XboxReport.Title("2", "Never timed", listOf("PC"), 0, "", 0, 0, 0),
                XboxReport.Title("3", "Old", listOf("Xbox360", "XboxOne"), 0, "2010-01-01", 1, 5, 50),
            ),
            report.titles,
        )
        assertTrue(Regex("[\\w-]{43}").matches(report.account))
        assertFalse("2535" in report.toString() || "Someone" in report.toString())
    }

    @Test
    fun readsAchievementsOfBothKinds() {
        val session = api.open(api.signIn("good", attempt))
        val (halo, none, old) = api.games(session, london).titles
        val full = api.withAchievements(session, halo)
        assertEquals(3, full.total)
        assertEquals(
            listOf(
                XboxReport.Achievement("1", "First", "Do it", "https://images-eds-ssl.xboxlive.com/a", 20, 12.5, 1577836800),
                XboxReport.Achievement("3", "Third", "Locked words", "", 0, 0.0, 0),
            ),
            full.unlocked,
        )
        val before = api.withAchievements(session, old)
        assertEquals(50, before.total)
        assertEquals(
            listOf(XboxReport.Achievement("9", "Champion", "Win", "https://image-ssl.xboxlive.com/global/t.00000003/ach/0/1f", 5, 0.0, 1262188993)),
            before.unlocked,
        )
        assertEquals(emptyList<XboxReport.Achievement>(), api.withAchievements(session, none).unlocked)
    }

    @Test
    fun aRefusedSignInIsNotAPassingFault() {
        assertThrows(XboxSignedOutException::class.java) { api.signIn("used", attempt) }
        assertThrows(XboxSignedOutException::class.java) { api.signIn("good", MuseumApi.newAttempt()) }
        assertThrows(XboxSignedOutException::class.java) { api.refresh("expired") }
        val tokens = api.signIn("good", attempt)
        val session = api.open(tokens)
        for (reply in listOf(429 to "", 503 to "", 200 to """{"message":"hello"}""", 200 to """{"titles":null}""")) {
            titles = reply
            val e = assertThrows(IOException::class.java) { api.games(session, london) }
            assertFalse("$reply", e is XboxSignedOutException)
        }
        xsts = 401 to """{"Identity":"0","XErr":2148916233,"Message":"","Redirect":"https://start.ui.xboxlive.com/CreateAccount"}"""
        val e = assertThrows(IOException::class.java) { api.open(tokens) }
        assertFalse(e is XboxSignedOutException)
        assertTrue("no Xbox profile" in e.message!!)
    }

    private fun tokens(key: String) = """{"token_type":"bearer","access_token":"access","refresh_token":"$key","expires_in":3600}"""

    private companion object {
        const val TITLES = """{"xuid":"2535","titles":[
            {"titleId":"1","name":"Halo","type":"Game","devices":["PC","XboxOne"],"achievement":{"currentAchievements":2,"totalAchievements":0,"currentGamerscore":25,"totalGamerscore":100},"titleHistory":{"lastTimePlayed":"2022-07-01T23:30:00.1234567Z"}},
            {"titleId":"2","name":"Never timed","type":"Game","devices":["PC"],"achievement":null,"titleHistory":{"lastTimePlayed":"0001-01-01T00:00:00Z"}},
            {"titleId":"3","name":"Old","type":"Game","devices":["Xbox360","XboxOne"],"achievement":{"currentAchievements":1,"totalAchievements":50,"currentGamerscore":5},"titleHistory":{"lastTimePlayed":"2010-01-01T00:00:00Z"}},
            {"titleId":"4","name":"A Steam game","type":"Game","devices":["Win32"]},
            {"titleId":"5","name":"Video app","type":"App","devices":["XboxOne"]}]}"""
        const val STATS = """{"groups":[],"statlistscollection":[{"arrangebyfield":"xuid","arrangebyfieldid":"2535","stats":[
            {"groupproperties":{},"xuid":"2535","scid":"a","titleid":"1","name":"MinutesPlayed","type":"Integer","value":"712","properties":{}},
            {"xuid":"2535","scid":"b","titleid":"2","name":"MinutesPlayed","type":"Integer","properties":{}}]}]}"""
        const val FIRST = """{"achievements":[
            {"id":"1","name":"First ","progressState":"Achieved","progression":{"requirements":[],"timeUnlocked":"2020-01-01T00:00:00.0000000Z"},"mediaAssets":[{"name":"a","type":"Icon","url":"https://images-eds-ssl.xboxlive.com/a"}],"description":"Do it","lockedDescription":"x","rewards":[{"name":null,"value":"20","type":"Gamerscore"}],"rarity":{"currentCategory":"Rare","currentPercentage":12.5}},
            {"id":"2","name":"Second","progressState":"NotStarted","progression":{"timeUnlocked":"0001-01-01T00:00:00.0000000Z"},"rewards":[]}],
            "pagingInfo":{"continuationToken":"1 0","totalRecords":3}}"""
        const val SECOND = """{"achievements":[{"id":"3","name":"Third","progressState":"Achieved","progression":{"timeUnlocked":"0001-01-01T00:00:00Z"},"description":"","lockedDescription":"Locked words","mediaAssets":[],"rewards":[]}],"pagingInfo":{"continuationToken":null,"totalRecords":3}}"""
        const val OLD = """{"achievements":[
            {"id":9,"titleId":3,"name":"Champion","sequence":1,"flags":1,"unlockedOnline":true,"unlocked":true,"isSecret":false,"platform":1,"gamerscore":5,"imageId":31,"description":"Win","lockedDescription":"Win","type":1,"isRevoked":false,"timeUnlocked":"2009-12-30T16:03:13Z"},
            {"id":10,"name":"Not yet","unlockedOnline":false,"unlocked":false,"gamerscore":5}],"pagingInfo":{"continuationToken":null,"totalRecords":2}}"""
    }
}
