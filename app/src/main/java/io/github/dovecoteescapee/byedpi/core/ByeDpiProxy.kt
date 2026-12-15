package io.github.dovecoteescapee.byedpi.core

class ByeDpiProxy {
    companion object {
        init { System.loadLibrary("byedpi") }
    }

    private var fd: Int = -1

    fun createLocalSocket(): Int {
        val socket = jniCreateSocketWithCommandLine(
            arrayOf("ciadpi", "-i", "127.0.0.1", "-p", "1080", "-d", "1", "-K", "t")
        )
        if (socket >= 0) fd = socket
        return socket
    }

    fun runProxy(socket: Int): Int = jniStartProxy(socket)

    fun stopProxy(): Int {
        val current = fd
        if (current < 0) return 0
        val result = jniStopProxy(current)
        if (result == 0) fd = -1
        return result
    }

    private external fun jniCreateSocketWithCommandLine(args: Array<String>): Int
    private external fun jniStartProxy(fd: Int): Int
    private external fun jniStopProxy(fd: Int): Int
}
