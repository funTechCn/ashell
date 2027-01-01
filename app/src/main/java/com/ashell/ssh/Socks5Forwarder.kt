package com.ashell.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * Local SOCKS5 (no-auth, CONNECT only) listener for `-D` dynamic forwarding.
 * JSch has no dynamic-forwarding helper, so each accepted SOCKS connection is bridged
 * to the SSH server with a `direct-tcpip` channel.
 */
class Socks5Forwarder(
    private val ssh: Session,
    private val bindHost: String,
    private val bindPort: Int
) {
    @Volatile private var running = false
    private var server: ServerSocket? = null
    private val clients: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
    private val channels: MutableSet<ChannelDirectTCPIP> = Collections.synchronizedSet(HashSet())

    fun start() {
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(bindHost.ifBlank { "127.0.0.1" }, bindPort))
        server = socket
        running = true
        Thread({ acceptLoop(socket) }, "ashell-socks-$bindPort").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        clients.toList().forEach { runCatching { it.close() } }
        clients.clear()
        channels.toList().forEach { runCatching { it.disconnect() } }
        channels.clear()
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            clients += client
            Thread({ handle(client) }, "ashell-socks-client-${client.port}").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(client: Socket) {
        var channel: ChannelDirectTCPIP? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = 15_000
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            // Greeting: VER, NMETHODS, METHODS...
            if (input.read() != 5) return
            val methodCount = input.read()
            if (methodCount <= 0) return
            val methods = ByteArray(methodCount)
            readFully(input, methods)
            if (methods.none { it == 0.toByte() }) {
                output.write(byteArrayOf(5, -1))
                output.flush()
                return
            }
            output.write(byteArrayOf(5, 0))
            output.flush()

            // Request: VER, CMD, RSV, ATYP, DST.ADDR, DST.PORT
            if (input.read() != 5) return
            val command = input.read()
            input.read() // RSV
            val host = when (input.read()) {
                1 -> {
                    val addr = ByteArray(4)
                    readFully(input, addr)
                    InetAddress.getByAddress(addr).hostAddress.orEmpty()
                }
                3 -> {
                    val length = input.read()
                    if (length <= 0) return
                    val name = ByteArray(length)
                    readFully(input, name)
                    String(name, Charsets.UTF_8)
                }
                4 -> {
                    val addr = ByteArray(16)
                    readFully(input, addr)
                    InetAddress.getByAddress(addr).hostAddress.orEmpty()
                }
                else -> return
            }
            val port = (input.read() shl 8) or input.read()
            if (command != 1 || host.isBlank() || port !in 1..65535) {
                reply(output, 7)
                return
            }

            @Suppress("DEPRECATION")
            val ch = ssh.openChannel("direct-tcpip") as ChannelDirectTCPIP
            ch.setHost(host)
            ch.setPort(port)
            ch.setOrgIPAddress(client.inetAddress?.hostAddress ?: "127.0.0.1")
            ch.setOrgPort(client.port)
            // JSch streams must be acquired before connect(), otherwise its pipes may be closed.
            val chInput = ch.inputStream
            val chOutput = ch.outputStream
            ch.connect(15_000)
            channel = ch
            channels += ch
            client.soTimeout = 0
            reply(output, 0)

            val upstream = Thread({
                try {
                    pump(chInput, output)
                } catch (_: Exception) {
                } finally {
                    runCatching { client.shutdownOutput() }
                }
            }, "ashell-socks-up-$port").apply {
                isDaemon = true
                start()
            }
            try {
                pump(input, chOutput)
            } catch (_: Exception) {
            } finally {
                runCatching { client.shutdownOutput() }
            }
            runCatching { upstream.join(3_000) }
        } catch (_: Exception) {
            // Connection failed or was cancelled; finally releases both sides.
        } finally {
            channel?.let {
                channels -= it
                runCatching { it.disconnect() }
            }
            clients -= client
            runCatching { client.close() }
        }
    }

    private fun reply(output: OutputStream, code: Int) {
        output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    /** Copies until EOF, flushing every chunk so JSch's channel pipe is not held back. */
    private fun pump(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) {
                output.write(buffer, 0, count)
                output.flush()
            }
        }
        runCatching { output.flush() }
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) throw java.io.EOFException()
            offset += read
        }
    }
}
