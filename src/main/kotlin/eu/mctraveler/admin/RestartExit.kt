package eu.mctraveler.admin

import kotlin.concurrent.thread

/**
 * Makes the process's exit say "restart me". A server that merely halts exits with
 * status 0, which a supervisor that only restarts after failures leaves stopped.
 */
object RestartExit {
    /** Any non-zero status would do; this one is `EX_TEMPFAIL`, "try again". */
    const val STATUS = 75

    /**
     * Exits with [STATUS] once [serverThread] has ended, so the worlds are saved
     * first. The wait is on a thread of its own because exiting from the server
     * thread would deadlock with Minecraft's shutdown hook, which waits for it.
     */
    fun after(serverThread: Thread, exit: (Int) -> Unit = { System.exit(it) }): Thread =
        thread(name = "mctraveler-restart", isDaemon = false) {
            serverThread.join()
            exit(STATUS)
        }
}
