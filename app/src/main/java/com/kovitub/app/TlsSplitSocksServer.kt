package com.kovitub.app

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Small on-device SOCKS5 relay used by the VPN tunnel.
 *
 * It does not pretend to be the full Zapret2 engine. For TLS connections it
 * fragments the first ClientHello around the SNI hostname, approximating the
 * split strategy from the supplied Zapret2 profile without raw sockets/root.
 */
class TlsSplitSocksServer(
    private val protectSocket: (Socket) -> Boolean,
    private val protectDatagram: (DatagramSocket) -> Boolean,
    private val port: Int = 1080,
    private val blockQuic: Boolean = true
) {
    private val running = AtomicBoolean(false)
    @Volatile private var tcpServer: ServerSocket? = null
    private val workers = mutableSetOf<Thread>()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
        tcpServer = server
        Thread({
            while (running.get()) {
                try {
                    val client = server.accept()
                    val worker = Thread({ handleClient(client) }, "kovitub-socks-client")
                    synchronized(workers) { workers.add(worker) }
                    worker.start()
                } catch (_: SocketException) {
                    if (running.get()) stop()
                } catch (_: Exception) {
                    if (running.get()) stop()
                }
            }
        }, "kovitub-socks-listener").apply { isDaemon = true; start() }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try { tcpServer?.close() } catch (_: Exception) {}
        tcpServer = null
        synchronized(workers) { workers.toList().forEach { it.interrupt() }; workers.clear() }
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = 15000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())
            val version = input.read()
            val methods = input.read()
            if (version != 5 || methods < 1) return
            val offered = ByteArray(methods)
            readFully(input, offered)
            output.write(byteArrayOf(5, 0))
            output.flush()

            val request = ByteArray(4)
            readFully(input, request)
            if (request[0].toInt() != 5) { reply(output, 1); return }
            val command = request[1].toInt() and 255
            if (command == 3) {
                readAddress(input, request[3].toInt() and 0xff)
                val ignoredPort = ByteArray(2)
                readFully(input, ignoredPort)
                handleUdpAssociate(client, input, output)
                return
            }
            if (command != 1) { reply(output, 7); return }
            val host = readAddress(input, request[3].toInt() and 0xff) ?: run {
                reply(output, 8); return
            }
            val portBytes = ByteArray(2)
            readFully(input, portBytes)
            val remotePort = ((portBytes[0].toInt() and 255) shl 8) or (portBytes[1].toInt() and 255)

            val remote = Socket()
            if (!protectSocket(remote)) {
                reply(output, 1)
                remote.close()
                return
            }
            remote.tcpNoDelay = true
            remote.connect(InetSocketAddress(host, remotePort), 12000)
            reply(output, 0)
            client.soTimeout = 0
            remote.soTimeout = 0

            val first = readFirstTlsRecord(input)
            if (first != null) {
                sendFragmentedClientHello(remote, first)
            } else {
                // Non-TLS or an incomplete TLS header: forward what was read as-is.
                // readFirstTlsRecord returns null only before consuming any bytes.
            }
            relay(client, remote, input)
        } catch (_: Exception) {
        } finally {
            try { client.close() } catch (_: Exception) {}
        }
    }


    private fun handleUdpAssociate(control: Socket, controlInput: InputStream, output: BufferedOutputStream) {
        val relay = DatagramSocket(null)
        try {
            relay.reuseAddress = true
            relay.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            val address = InetAddress.getByName("127.0.0.1").address
            val portBytes = byteArrayOf((relay.localPort ushr 8).toByte(), relay.localPort.toByte())
            output.write(byteArrayOf(5, 0, 0, 1) + address + portBytes)
            output.flush()
            relay.soTimeout = 1000
            val controlOpen = AtomicBoolean(true)
            Thread({
                try { while (controlInput.read() >= 0) { } } catch (_: Exception) { }
                controlOpen.set(false)
            }, "kovitub-socks-control").apply { isDaemon = true; start() }
            val buffer = ByteArray(65507)
            while (running.get() && controlOpen.get() && !control.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                try { relay.receive(packet) } catch (_: java.net.SocketTimeoutException) { continue }
                val data = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                val clientAddress = packet.address
                val clientPort = packet.port
                Thread({
                    try { forwardUdpDatagram(relay, data, clientAddress, clientPort) } catch (_: Exception) {}
                }, "kovitub-socks-udp").apply { isDaemon = true; start() }
            }
        } catch (_: Exception) {
        } finally {
            relay.close()
        }
    }

    private fun forwardUdpDatagram(
        relay: DatagramSocket,
        packet: ByteArray,
        clientAddress: InetAddress,
        clientPort: Int
    ) {
        if (packet.size < 10 || packet[0].toInt() != 0 || packet[1].toInt() != 0 || packet[2].toInt() != 0) return
        try {
            var p = 4
            val host: InetAddress
            when (packet[3].toInt() and 255) {
                1 -> { host = InetAddress.getByAddress(packet.copyOfRange(p, p + 4)); p += 4 }
                3 -> {
                    val n = packet[p++].toInt() and 255
                    host = InetAddress.getByName(String(packet, p, n, Charsets.US_ASCII)); p += n
                }
                4 -> { host = InetAddress.getByAddress(packet.copyOfRange(p, p + 16)); p += 16 }
                else -> return
            }
            val remotePort = ((packet[p].toInt() and 255) shl 8) or (packet[p + 1].toInt() and 255)
            p += 2
            // The current userspace relay cannot apply Zapret2 QUIC desync.
            // Drop UDP/443 so YouTube can fall back to TCP/TLS instead.
            if (blockQuic && remotePort == 443) return
            val payload = packet.copyOfRange(p, packet.size)
            val upstream = DatagramSocket()
            try {
                if (!protectDatagram(upstream)) return
                upstream.soTimeout = 1800
                upstream.send(DatagramPacket(payload, payload.size, host, remotePort))
                val response = ByteArray(65507)
                val received = DatagramPacket(response, response.size)
                upstream.receive(received)
                val source = received.address.address
                val sourcePort = byteArrayOf((received.port ushr 8).toByte(), received.port.toByte())
                val atyp = if (source.size == 16) 4 else 1
                val header = byteArrayOf(0, 0, 0, atyp.toByte()) + source + sourcePort
                val replyPacket = header + received.data.copyOfRange(received.offset, received.offset + received.length)
                relay.send(DatagramPacket(replyPacket, replyPacket.size, clientAddress, clientPort))
            } finally {
                upstream.close()
            }
        } catch (_: Exception) {
        }
    }

    private fun relay(client: Socket, remote: Socket, clientInput: InputStream) {
        val upstream = Thread({
            try { copyStream(clientInput, remote.getOutputStream()) } catch (_: Exception) {}
            try { remote.shutdownOutput() } catch (_: Exception) {}
        }, "kovitub-socks-up")
        upstream.isDaemon = true
        upstream.start()
        try { copyStream(remote.getInputStream(), client.getOutputStream()) } catch (_: Exception) {}
        try { client.shutdownOutput() } catch (_: Exception) {}
        try { upstream.join(1500) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        try { remote.close() } catch (_: Exception) {}
    }

    private fun readFirstTlsRecord(input: InputStream): ByteArray? {
        val header = ByteArray(5)
        val first = input.read()
        if (first < 0) return null
        header[0] = first.toByte()
        readFully(input, header, 1, 4)
        val length = ((header[3].toInt() and 255) shl 8) or (header[4].toInt() and 255)
        if ((header[0].toInt() and 255) != 0x16 || length !in 4..18432) {
            // Preserve bytes already consumed, followed by the remaining stream.
            return header
        }
        val record = ByteArray(5 + length)
        System.arraycopy(header, 0, record, 0, 5)
        readFully(input, record, 5, length)
        return record
    }

    private fun sendFragmentedClientHello(remote: Socket, record: ByteArray) {
        val split = findSniSplit(record)
        // Use the unbuffered socket stream with TCP_NODELAY. This asks the OS
        // to send the two pieces separately; it is still a best-effort stream
        // split, not Zapret2 raw-packet desynchronization.
        val out = remote.getOutputStream()
        if (split in 1 until record.size) {
            out.write(record, 0, split)
            out.flush()
            Thread.sleep(12)
            out.write(record, split, record.size - split)
        } else {
            out.write(record)
        }
        out.flush()
    }

    // Returns a split just after the first character of the SNI hostname.
    private fun findSniSplit(record: ByteArray): Int {
        try {
            var p = 5
            if ((record[p++].toInt() and 255) != 1) return -1
            p += 3 // handshake length
            p += 2 + 32 // legacy version + random
            val session = record[p++].toInt() and 255
            p += session
            val cipherLen = u16(record, p); p += 2 + cipherLen
            val compression = record[p++].toInt() and 255
            p += compression
            val extensionsLen = u16(record, p); p += 2
            val end = minOf(record.size, p + extensionsLen)
            while (p + 4 <= end) {
                val type = u16(record, p)
                val size = u16(record, p + 2)
                p += 4
                if (p + size > end) return -1
                if (type == 0) {
                    var q = p + 2
                    val listEnd = minOf(p + size, q + u16(record, p))
                    while (q + 3 <= listEnd) {
                        val nameType = record[q++].toInt() and 255
                        val nameLen = u16(record, q); q += 2
                        if (q + nameLen > listEnd) return -1
                        if (nameType == 0 && nameLen >= 3) return q + 1
                        q += nameLen
                    }
                }
                p += size
            }
        } catch (_: Exception) {
        }
        return -1
    }

    private fun u16(b: ByteArray, p: Int): Int =
        ((b[p].toInt() and 255) shl 8) or (b[p + 1].toInt() and 255)

    private fun readAddress(input: InputStream, type: Int): String? {
        return when (type) {
            1 -> {
                val b = ByteArray(4); readFully(input, b)
                b.joinToString(".") { (it.toInt() and 255).toString() }
            }
            3 -> {
                val n = input.read()
                if (n < 0) return null
                val b = ByteArray(n); readFully(input, b)
                String(b, Charsets.US_ASCII)
            }
            4 -> {
                val b = ByteArray(16); readFully(input, b)
                InetAddress.getByAddress(b).hostAddress
            }
            else -> null
        }
    }

    private fun reply(out: BufferedOutputStream, code: Int) {
        out.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        out.flush()
    }

    private fun readFully(input: InputStream, data: ByteArray, offset: Int = 0, length: Int = data.size) {
        var done = 0
        while (done < length) {
            val n = input.read(data, offset + done, length - done)
            if (n < 0) throw java.io.EOFException()
            done += n
        }
    }

    private fun copyStream(input: InputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            output.flush()
        }
    }
}
