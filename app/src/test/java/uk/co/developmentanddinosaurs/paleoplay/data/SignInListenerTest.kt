package uk.co.developmentanddinosaurs.paleoplay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class SignInListenerTest {
    private fun waiting(timeout: Int = 5_000, act: (Int) -> Unit): String {
        val pool = Executors.newSingleThreadExecutor()
        SignInListener("/auth/callback", 0, "s t").use { listener ->
            val code = pool.submit(Callable { runCatching { listener.await(timeout) } })
            act(listener.port)
            return code.get().also { pool.shutdown() }.getOrThrow()
        }
    }

    private fun open(port: Int, path: String): Int =
        (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).responseCode

    @Test
    fun ignoresEverythingButOurOwnReply() {
        val code = waiting { port ->
            Socket("127.0.0.1", port).close()
            assertEquals(404, open(port, "/favicon.ico"))
            assertEquals(404, open(port, "/auth/callback?code=theirs&state=other"))
            assertEquals(404, open(port, "/elsewhere?code=theirs&state=s+t"))
            assertEquals(200, open(port, "/auth/callback?code=M.C5%2Bours&state=s%20t"))
        }
        assertEquals("M.C5+ours", code)
    }

    @Test
    fun givesUpWhenCancelledOrTooSlow() {
        assertThrows(IOException::class.java) { waiting { assertEquals(200, open(it, "/auth/callback?error=access_denied&state=s+t")) } }
        assertThrows(IOException::class.java) { waiting(timeout = 100) {} }
    }
}
