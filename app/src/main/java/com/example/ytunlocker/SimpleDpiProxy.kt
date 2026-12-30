package com.example.ytunlocker

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class SimpleDpiProxy(private val port: Int = 1080) {
    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        if (running) return
        running = true
        pool.execute {
            try {
                serverSocket = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
                while (running) {
                    val client = serverSocket?.accept() ?: break
                    pool.execute { handleClient(client) }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handleClient(client: Socket) {
        var remote: Socket? = null
        try {
            client.tcpNoDelay = true
            val cIn = client.getInputStream()
            val cOut = client.getOutputStream()

            // 1. SOCKS5 handshake (no auth)
            if (cIn.read() != 0x05) return
            val nMethods = cIn.read()
            if (nMethods < 0) return
            readFully(cIn, ByteArray(nMethods))
            cOut.write(byteArrayOf(0x05, 0x00))
            cOut.flush()

            // 2. Read target address (CONNECT = 0x01 only; UDP ASSOCIATE is rejected to block QUIC)
            val ver = cIn.read()
            val cmd = cIn.read()
            cIn.read() // RSV
            val atyp = cIn.read()
            if (ver != 0x05 || cmd != 0x01) {
                cOut.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                cOut.flush()
                return
            }

            val host = when (atyp) {
                0x01 -> {
                    val addr = ByteArray(4)
                    readFully(cIn, addr)
                    InetAddress.getByAddress(addr).hostAddress
                }
                0x03 -> {
                    val len = cIn.read()
                    if (len <= 0) return
                    val domain = ByteArray(len)
                    readFully(cIn, domain)
                    String(domain)
                }
                0x04 -> {
                    val addr = ByteArray(16)
                    readFully(cIn, addr)
                    InetAddress.getByAddress(addr).hostAddress
                }
                else -> return
            } ?: return

            val portHi = cIn.read()
            val portLo = cIn.read()
            if (portHi < 0 || portLo < 0) return
            val targetPort = (portHi shl 8) or portLo

            // 3. Connect to remote server with TCP_NODELAY
            remote = Socket(host, targetPort).apply {
                tcpNoDelay = true
                soTimeout = 15000
            }

            // Reply success
            cOut.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            cOut.flush()

            val rIn = remote.getInputStream()
            val rOut = remote.getOutputStream()

            // 4. Intercept first packet: split TLS ClientHello into two TCP segments
            val firstBuf = ByteArray(16384)
            val firstLen = cIn.read(firstBuf)
            if (firstLen > 0) {
                val isTlsClientHello = firstLen > 5 &&
                        firstBuf[0] == 0x16.toByte() &&
                        firstBuf[5] == 0x01.toByte()

                if (isTlsClientHello) {
                    rOut.write(firstBuf, 0, 2)
                    rOut.flush()
                    Thread.sleep(5)
                    rOut.write(firstBuf, 2, firstLen - 2)
                    rOut.flush()
                } else {
                    rOut.write(firstBuf, 0, firstLen)
                    rOut.flush()
                }
            }

            // 5. Bidirectional forwarding
            val downTask = pool.submit { pipe(rIn, cOut) }
            pipe(cIn, rOut)
            downTask.get()
        } catch (_: Exception) {
        } finally {
            try { client.close() } catch (_: Exception) {}
            try { remote?.close() } catch (_: Exception) {}
        }
    }

    private fun pipe(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(16384)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n == -1) break
                output.write(buffer, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun readFully(input: InputStream, dest: ByteArray) {
        var offset = 0
        while (offset < dest.size) {
            val read = input.read(dest, offset, dest.size - offset)
            if (read == -1) throw IllegalStateException("Unexpected EOF")
            offset += read
        }
    }
}
