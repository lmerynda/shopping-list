package com.lmerynda.shoppinglist.sync

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import kotlin.concurrent.thread

class SyncApiTimeoutTest {
    /** The New list dialog waits on this: a server that accepts the connection and then says nothing must not hold it. */
    @Test fun aStalledServerIsGivenUpOnWithinTheLimit() {
        ServerSocket(0).use { server ->
            val held = mutableListOf<java.net.Socket>()
            thread(isDaemon = true) { runCatching { while (true) held += server.accept() } }
            val api = SyncApi("http://127.0.0.1:${server.localPort}")
            val started = System.nanoTime()
            try {
                api.getShareSettingsQuickly("token", limitMillis = 1_000)
                fail("a stalled server answered")
            } catch (expected: IOException) {
                val tookMillis = (System.nanoTime() - started) / 1_000_000
                assertTrue("gave up after ${tookMillis} ms", tookMillis < 3_000)
            }
        }
    }

    /** A proxy or captive portal answering 200 with a web page: an IOException (offline), never a crash. */
    @Test fun anAnswerThatIsNotTheApisIsAnIOException() {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        server.accept().use { socket ->
                            val input = socket.getInputStream().bufferedReader()
                            while (input.readLine().orEmpty().isNotEmpty()) Unit // the request headers
                            val page = "<html><body>Sign in to the Wi-Fi</body></html>"
                            socket.getOutputStream().write(
                                listOf("HTTP/1.1 200 OK", "Content-Type: text/html", "Content-Length: ${page.length}", "Connection: close", "", page)
                                    .joinToString("\r\n").toByteArray(),
                            )
                        }
                    }
                }
            }
            val api = SyncApi("http://127.0.0.1:${server.localPort}")
            for (call in listOf<() -> Unit>({ api.getShareSettings("token") }, { api.changes("token", 0) }, { api.session("token") })) {
                try {
                    call()
                    fail("a web page was read as an API answer")
                } catch (expected: IOException) {
                    assertTrue(expected.message.orEmpty(), expected.message.orEmpty().startsWith("Unexpected answer from the server"))
                }
            }
        }
    }
}
