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
}
