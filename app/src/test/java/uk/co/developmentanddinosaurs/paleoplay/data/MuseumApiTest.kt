package uk.co.developmentanddinosaurs.paleoplay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

class MuseumApiTest {
    @Test
    fun challengeIsTheVerifiersHash() {
        // The worked example from RFC 7636.
        val attempt = MuseumApi.Attempt("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "state")
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", attempt.challenge)
    }

    @Test
    fun attemptsAreUniqueAndFitTheLink() {
        val a = MuseumApi.newAttempt()
        assertNotEquals(a, MuseumApi.newAttempt())
        assertTrue(Regex("https://m/connect-device\\?challenge=[\\w-]{43}&state=[\\w-]{16,64}").matches(MuseumApi("https://m").connectUrl(a)))
    }

    /** Needs a Museum test server in MUSEUM_TEST_URL and a signed-in session in MUSEUM_TEST_SESSION. */
    @Test
    fun connectsSendsAndDisconnects() {
        val base = System.getenv("MUSEUM_TEST_URL")
        val session = System.getenv("MUSEUM_TEST_SESSION")
        assumeTrue(base != null && session != null)
        val api = MuseumApi(base!!)

        fun approve(attempt: MuseumApi.Attempt): String {
            val conn = URL("$base/api/devices/authorize").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $session")
            conn.outputStream.use { it.write("""{"challenge":"${attempt.challenge}"}""".toByteArray()) }
            val reply = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return Regex("\"code\":\"([^\"]+)\"").find(reply)!!.groupValues[1]
        }

        // Someone who steals a code can't use it, and it's gone once tried.
        val stolen = MuseumApi.newAttempt()
        val stolenCode = approve(stolen)
        assertThrows(java.io.IOException::class.java) { api.connect(stolenCode, MuseumApi.newAttempt(), "unit-test-phone", "Thief") }
        assertThrows(java.io.IOException::class.java) { api.connect(stolenCode, stolen, "unit-test-phone", "Late") }

        val attempt = MuseumApi.newAttempt()
        val connection = api.connect(approve(attempt), attempt, "unit-test-phone", "Unit Test Phone")
        assertTrue(connection.username.isNotEmpty())
        val day = DailyUsageExport(
            date = LocalDate.now().toString(),
            timezone = "Europe/London",
            exportedAt = "2026-12-25T00:00:00Z",
            games = listOf(GameUsageEntry("com.innersloth.spacemafia", "Among Us", 12, 720_000)),
        )
        api.sendPlaytime(connection.token, listOf(day))
        api.sendPlaytime(connection.token, listOf(day))
        api.disconnect(connection.token)
        assertThrows(MuseumDisconnectedException::class.java) { api.sendPlaytime(connection.token, listOf(day)) }
    }
}
