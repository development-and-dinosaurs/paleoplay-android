package uk.co.developmentanddinosaurs.paleoplay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotUploaderTest {
    private val sent = mutableListOf<String>()
    private var pauses = 0
    private var on = true

    private fun shots(n: Int) = (1..n).map { ScreenshotUploader.Shot("$it", "com.example.game", "2026-12-20", "image/png") { byteArrayOf(1) } }

    private fun uploader(
        vararg replies: MuseumApi.ScreenshotsWanted,
        send: (String) -> Unit = {},
    ): ScreenshotUploader {
        val left = replies.toMutableList()
        return ScreenshotUploader(
            wanted = { left.removeAt(0) },
            send = { info, _, _ -> send(info.hash); sent += info.hash },
            pause = { pauses++ },
        ) { on }
    }

    private fun wants(vararg hashes: String, waiting: Int = 0) = MuseumApi.ScreenshotsWanted(hashes.toList(), waiting)

    @Test
    fun `sends only what Museum wants`() {
        val got = uploader(wants("2", "unknown")).send(shots(3))
        assertEquals(listOf("2"), sent)
        assertEquals("Museum: sent 1 screenshot(s)", got.message)
        assertEquals(0, pauses)
    }

    @Test
    fun `asks nothing when there are none`() {
        assertEquals("Museum: no new screenshots", uploader().send(emptyList()).message)
    }

    @Test
    fun `waits once for new games`() {
        val got = uploader(wants(waiting = 2), wants("1", waiting = 1)).send(shots(2))
        assertEquals(1, pauses)
        assertEquals(listOf("1"), sent)
        assertEquals("Museum: sent 1 screenshot(s), 1 waiting for their game to appear in your log", got.message)
    }

    @Test
    fun `carries on past a bad file but stops when there is no space`() {
        val got = uploader(wants("1", "2", "3")) {
            if (it == "1") throw MuseumRefusedException(415, "only PNG")
            if (it == "2") throw MuseumRefusedException(409, "has it")
        }.send(shots(3))
        assertEquals(listOf("3"), sent)
        assertEquals(1, got.refused)
        assertTrue(got.settled)
        assertThrows(MuseumRefusedException::class.java) {
            uploader(wants("1", "2")) { throw MuseumRefusedException(507, "no space") }.send(shots(2))
        }
    }

    @Test
    fun `stops when it is turned off, and leaves the rest of a long list`() {
        assertFalse(uploader(wants("1", "2")) { on = false }.send(shots(2)).settled)
        assertEquals(listOf("1"), sent)
        on = true
        val many = shots(ScreenshotUploader.MAX_SENT + 5)
        assertEquals(5, uploader(wants(*many.map { it.info.hash }.toTypedArray())).send(many).left)
        val gone = ScreenshotUploader.Shot("1", "com.example.game", "2026-12-20", "image/png") { null }
        assertFalse(uploader(wants("1")).send(listOf(gone)).settled)
    }
}
