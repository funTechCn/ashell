package com.ashell.terminal

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Minimal Telnet client with RFC 854 option negotiation. It handles the
 * options needed for an interactive login (binary, echo, suppress-go-ahead,
 * terminal type and NAWS) and passes all other data through unchanged.
 */
class TelnetTerminalSession : InteractiveTerminal {
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private val outputLock = Any()
    private val pending = ByteArrayOutputStream()

    private var state = STATE_DATA
    private var optionCommand = 0
    private var subOption = -1
    private val subnegotiation = ByteArrayOutputStream()
    private var nawsEnabled = false
    private var cols = 0
    private var rows = 0

    fun connect(host: String, port: Int, timeoutMs: Int = 15_000) {
        val s = Socket()
        s.tcpNoDelay = true
        s.keepAlive = true
        s.connect(InetSocketAddress(host, port), timeoutMs)
        socket = s
        input = s.getInputStream()
        output = s.getOutputStream()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val source = input ?: throw java.io.IOException("Telnet 尚未连接")
        while (pending.size() == 0) {
            val raw = ByteArray(4096)
            val count = source.read(raw)
            if (count < 0) return -1
            if (count > 0) process(raw, count)
        }
        val data = pending.toByteArray()
        val copied = minOf(length, data.size)
        System.arraycopy(data, 0, buffer, offset, copied)
        pending.reset()
        if (copied < data.size) pending.write(data, copied, data.size - copied)
        return copied
    }

    private fun process(data: ByteArray, count: Int) {
        for (i in 0 until count) {
            val b = data[i].toInt() and 0xFF
            when (state) {
                STATE_DATA -> {
                    if (b == IAC) state = STATE_IAC else pending.write(b)
                }

                STATE_IAC -> when (b) {
                    IAC -> {
                        pending.write(IAC)
                        state = STATE_DATA
                    }

                    WILL, WONT, DO, DONT -> {
                        optionCommand = b
                        state = STATE_OPTION
                    }

                    SB -> {
                        subnegotiation.reset()
                        subOption = -1
                        state = STATE_SB
                    }

                    else -> state = STATE_DATA
                }

                STATE_OPTION -> {
                    handleOption(optionCommand, b)
                    state = STATE_DATA
                }

                STATE_SB -> {
                    if (b == IAC) {
                        state = STATE_SB_IAC
                    } else if (subOption < 0) {
                        subOption = b
                    } else {
                        subnegotiation.write(b)
                    }
                }

                STATE_SB_IAC -> when (b) {
                    SE -> {
                        handleSubnegotiation()
                        state = STATE_DATA
                    }

                    IAC -> {
                        subnegotiation.write(IAC)
                        state = STATE_SB
                    }

                    else -> state = STATE_SB
                }
            }
        }
    }

    private fun handleOption(command: Int, option: Int) {
        when (command) {
            WILL -> when (option) {
                OPT_BINARY, OPT_ECHO, OPT_SGA -> sendCommand(DO, option)
                OPT_NAWS -> {
                    nawsEnabled = true
                    sendCommand(DO, option)
                    sendNaws()
                }

                else -> sendCommand(DONT, option)
            }

            DO -> when (option) {
                OPT_BINARY, OPT_SGA -> sendCommand(WILL, option)
                OPT_NAWS -> {
                    nawsEnabled = true
                    sendCommand(WILL, option)
                    sendNaws()
                }

                OPT_TTYPE -> sendCommand(WILL, option)
                else -> sendCommand(WONT, option)
            }

            WONT, DONT -> Unit
        }
    }

    private fun handleSubnegotiation() {
        if (subOption == OPT_TTYPE && subnegotiation.size() >= 1 &&
            subnegotiation.toByteArray()[0].toInt() == TTYPE_SEND
        ) {
            val term = "xterm-256color".toByteArray(Charsets.US_ASCII)
            val payload = ByteArrayOutputStream()
            payload.write(IAC)
            payload.write(SB)
            payload.write(OPT_TTYPE)
            payload.write(TTYPE_IS)
            payload.write(term)
            payload.write(IAC)
            payload.write(SE)
            writeRaw(payload.toByteArray())
        }
    }

    private fun sendCommand(command: Int, option: Int) {
        writeRaw(byteArrayOf(IAC.toByte(), command.toByte(), option.toByte()))
    }

    private fun sendNaws() {
        if (!nawsEnabled || cols <= 0 || rows <= 0) return
        writeRaw(
            byteArrayOf(
                IAC.toByte(), SB.toByte(), OPT_NAWS.toByte(),
                (cols shr 8).toByte(), (cols and 0xFF).toByte(),
                (rows shr 8).toByte(), (rows and 0xFF).toByte(),
                IAC.toByte(), SE.toByte()
            )
        )
    }

    private fun writeRaw(bytes: ByteArray) {
        val out = output ?: return
        synchronized(outputLock) {
            out.write(bytes)
            out.flush()
        }
    }

    override fun write(bytes: ByteArray) {
        val escaped = ByteArrayOutputStream(bytes.size + 8)
        for (b in bytes) {
            escaped.write(b.toInt() and 0xFF)
            if ((b.toInt() and 0xFF) == IAC) escaped.write(IAC)
        }
        writeRaw(escaped.toByteArray())
    }

    override fun resize(cols: Int, rows: Int) {
        this.cols = cols
        this.rows = rows
        sendNaws()
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private companion object {
        const val IAC = 255
        const val DONT = 254
        const val DO = 253
        const val WONT = 252
        const val WILL = 251
        const val SB = 250
        const val SE = 240
        const val OPT_BINARY = 0
        const val OPT_ECHO = 1
        const val OPT_SGA = 3
        const val OPT_TTYPE = 24
        const val OPT_NAWS = 31
        const val TTYPE_IS = 0
        const val TTYPE_SEND = 1
        const val STATE_DATA = 0
        const val STATE_IAC = 1
        const val STATE_OPTION = 2
        const val STATE_SB = 3
        const val STATE_SB_IAC = 4
    }
}
