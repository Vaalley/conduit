package eu.mctraveler.admin

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RestartExitTest {
    @Test
    fun `exits with a failure status only after the server thread has ended`() {
        val stopped = CountDownLatch(1)
        val exited = CountDownLatch(1)
        var status = 0
        val serverThread = thread { stopped.await() }

        RestartExit.after(serverThread) {
            status = it
            exited.countDown()
        }

        assertFalse(exited.await(200, TimeUnit.MILLISECONDS), "exited while the server was still saving")
        stopped.countDown()
        assertTrue(exited.await(5, TimeUnit.SECONDS), "never exited")
        assertEquals(RestartExit.STATUS, status)
    }
}
