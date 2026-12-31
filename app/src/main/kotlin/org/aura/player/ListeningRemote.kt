package org.aura.player

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.io.Closeable
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** Foreground only. No file handlers, metadata endpoints, stream URLs or stored pairing keys. */
internal class ListeningRemote(private val app: AuraApp) : Closeable {
    private val server = ServerSocket()
    private val connections = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
    private val network = connections.activeNetwork
    private val pin = (10_000_000 + SecureRandom().nextInt(90_000_000)).toString()
    private var failures = 0
    private var nextCommand = 0L
    private val started = SystemClock.elapsedRealtime()

    fun open(): String {
        check(network != null && connections.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
        val address = connections.getLinkProperties(network)?.linkAddresses?.map { it.address }
            ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress } ?: error("No private Wi-Fi address")
        server.bind(InetSocketAddress(address, 0), 4)
        server.soTimeout = 1000
        return "http://${address.hostAddress}:${server.localPort}\nPairing code   $pin"
    }

    suspend fun serve(onCommand: (String) -> Unit) {
        val host = "${server.inetAddress.hostAddress}:${server.localPort}"
        while (currentCoroutineContext().isActive && available()) {
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                if (!it.inetAddress.isSiteLocalAddress) return@use
                it.soTimeout = 1500
                runCatching {
                    val input = it.getInputStream()
                    val deadline = SystemClock.elapsedRealtime() + 2000
                    val request = input.line(deadline)
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = input.line(deadline)
                        if (line.isEmpty()) break
                        require(headers.size < 40)
                        val name = line.substringBefore(':').lowercase()
                        require(headers.put(name, line.substringAfter(':').trim()) == null)
                    }
                    require(headers["host"] == host && "transfer-encoding" !in headers)
                    val body = when (request) {
                        "GET / HTTP/1.1" -> PAGE
                        "POST /control HTTP/1.1" -> {
                            require(headers["origin"] == "http://$host")
                            if (headers["x-orphic"] != pin) {
                                failures++
                                "Invalid code"
                            } else {
                                val length = headers["content-length"]?.toIntOrNull() ?: 0
                                require(length in 1..512)
                                val data = ByteArray(length)
                                var offset = 0
                                while (offset < length) {
                                    require(SystemClock.elapsedRealtime() < deadline)
                                    val n = input.read(data, offset, length - offset)
                                    require(n > 0)
                                    offset += n
                                }
                                val command = data.decodeToString(throwOnInvalidSequence = true)
                                require(command in setOf("toggle", "next", "previous") ||
                                    command.startsWith("suggest ") && command.length in 9..128 && command.none { c -> c.isISOControl() })
                                if (available() && SystemClock.elapsedRealtime() >= nextCommand) {
                                    nextCommand = SystemClock.elapsedRealtime() + 800
                                    onCommand(command)
                                    "Sent"
                                } else "Try again shortly"
                            }
                        }
                        else -> return@use
                    }.encodeToByteArray()
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Cache-Control: no-store\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n" +
                        "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    it.getOutputStream().apply { write(header.encodeToByteArray()); write(body); flush() }
                }
            }
        }
    }

    private fun available() = !server.isClosed && failures < 5 && !app.preferences.offlineMode &&
        connections.activeNetwork == network && SystemClock.elapsedRealtime() - started < 15 * 60_000L

    private fun InputStream.line(deadline: Long): String = buildString {
        while (true) {
            require(length < 2048 && SystemClock.elapsedRealtime() < deadline)
            val byte = read()
            if (byte == 13) { require(read() == 10); break }
            require(byte in 32..126)
            append(byte.toChar())
        }
    }

    override fun close() = server.close()

    private companion object {
        const val PAGE = """<!doctype html><html lang="en"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Orphic remote</title><style>
body{margin:12vh auto;padding:18px;max-width:440px;background:#15131b;color:#faf6eb;font:18px system-ui}
h1{letter-spacing:-1px}button,input{font:inherit;border:0;border-radius:14px;padding:14px;margin:5px 0}
input{box-sizing:border-box;width:100%;background:#302b38;color:inherit}button{background:#d9fc78;color:#221e27}
nav{display:flex;gap:6px}nav button{flex:1}p{color:#d9fc78}</style>
<h1>Orphic remote</h1><label>Pairing code<input id="pin" type="password" inputmode="numeric" maxlength="8" autocomplete="off"></label>
<nav><button onclick="send('previous')">Back</button><button onclick="send('toggle')">Play / pause</button><button onclick="send('next')">Next</button></nav>
<label>Suggest a song<input id="song" maxlength="110" placeholder="Title and artist"></label>
<button onclick="send('suggest '+document.querySelector('#song').value.trim())">Send request</button><p role="status"></p>
<script>async function send(action){let status=document.querySelector('p');try{
let r=await fetch('/control',{method:'POST',headers:{'X-Orphic':document.querySelector('#pin').value},body:action})
status.textContent=await r.text()}catch(e){status.textContent='Connection closed. Check the phone.'}}</script></html>"""
    }
}
