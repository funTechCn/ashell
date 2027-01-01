package com.ashell.terminal

/**
 * A byte-oriented interactive connection shared by the terminal screen.
 * Implementations own their transport and expose a blocking read/write loop.
 */
interface InteractiveTerminal {
    /** Reads decoded terminal bytes. Returns -1 when the peer closes the session. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int

    /** Writes raw terminal input (keyboard bytes) to the peer. */
    fun write(bytes: ByteArray)

    /** Notifies the peer about a terminal size change when the protocol supports it. */
    fun resize(cols: Int, rows: Int)

    /** Closes the connection and releases its threads/sockets. */
    fun close()
}
