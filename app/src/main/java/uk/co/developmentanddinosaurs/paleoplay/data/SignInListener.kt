package uk.co.developmentanddinosaurs.paleoplay.data

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder

/**
 * Waits on this device for the browser to come back from a sign-in page, for services that send
 * their reply to an address on the device itself. Nothing outside the device can reach it.
 *
 * Has no Android dependencies, so unit tests can run it.
 */
class SignInListener(private val path: String, port: Int, private val state: String) : AutoCloseable {
    private val socket = ServerSocket(port, 5, InetAddress.getByName("127.0.0.1"))

    val port: Int
        get() = socket.localPort

    /** Returns the one-use code. Throws if the sign-in was cancelled, took too long, or this was closed. */
    fun await(timeoutMillis: Int): String {
        val end = System.nanoTime() + timeoutMillis * 1_000_000L
        while (true) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) throw IOException("the sign-in took too long, so try again")
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val reply = try {
                socket.accept().use(::answer)
            } catch (e: java.net.SocketTimeoutException) {
                continue
            } ?: continue
            return reply["code"] ?: throw IOException("the sign-in was cancelled")
        }
    }

    /** Any app or site can open this address, so only the reply to our own request counts. */
    private fun answer(client: Socket): Map<String, String>? = try {
        client.soTimeout = 5_000
        val request = readLine(client).split(' ')
        val uri = if (request.size == 3 && request[0] == "GET") runCatching { URI(request[1]) }.getOrNull() else null
        val query = uri?.takeIf { it.path == path }?.rawQuery.orEmpty().split('&').mapNotNull {
            val (key, value) = it.split('=', limit = 2).takeIf { pair -> pair.size == 2 } ?: return@mapNotNull null
            runCatching { key to URLDecoder.decode(value, "UTF-8") }.getOrNull()
        }.toMap()
        val ours = query["state"] == state
        val (status, text) = when {
            !ours -> "404 Not Found" to "Nothing here."
            "code" in query -> "200 OK" to "You're signed in. Go back to Paleoplay to finish."
            else -> "200 OK" to "The sign-in was cancelled. Go back to Paleoplay to try again."
        }
        val page = ("<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content='width=device-width'><title>Paleoplay</title>" +
            "<body style='font:1.2rem system-ui;margin:3rem 1.5rem'><p>$text").toByteArray(Charsets.UTF_8)
        client.getOutputStream().apply {
            write(
                ("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.size}\r\n" +
                    "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII),
            )
            write(page)
            flush()
        }
        query.takeIf { ours }
    } catch (e: IOException) {
        null // a browser can open a connection and not use it
    }

    private fun readLine(client: Socket): String {
        val input = client.getInputStream()
        val line = StringBuilder()
        while (line.length < 8192) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) line.append(c.toChar())
        }
        return line.toString()
    }

    override fun close() = socket.close()
}
