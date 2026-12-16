package com.github.toober77.ytpostimage

import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * 測試用的極簡本機 HTTP 伺服器（只用 java.net，不依賴 jdk.httpserver 模組）。
 * [routes]：路徑 → (Content-Type, 內容)。[truncate]：路徑 → 實際只送出的位元組數（模擬下載中斷，Content-Length 仍宣告完整長度）。
 */
class TinyHttpServer(routes: Map<String, Pair<String, ByteArray>>) {
    private val routes = ConcurrentHashMap(routes)
    val truncate = ConcurrentHashMap<String, Int>()
    /** 路徑 → 轉址目標（回 302 + Location）。 */
    val redirects = ConcurrentHashMap<String, String>()
    /** 停滯的路徑：送出前 [stallAfter] 位元組後不再送資料，也不關閉連線（模擬網路停滯）。 */
    val stall = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile var stallAfter = 1000
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val hits = ConcurrentHashMap<String, Int>()
    @Volatile private var running = true

    init {
        thread(isDaemon = true) {
            while (running) {
                val s = try { server.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { handle(s) }
            }
        }
    }

    private fun handle(s: Socket) {
        s.use { sock ->
            try {
                val inp = BufferedInputStream(sock.getInputStream())
                val sb = StringBuilder()
                while (true) {
                    val c = inp.read()
                    if (c < 0) return
                    sb.append(c.toChar())
                    if (sb.endsWith("\r\n\r\n")) break
                }
                val path = sb.toString().split(" ")[1].substringBefore('?')
                val rangeMax = Regex("""(?im)^Range:\s*bytes=0-(\d+)""").find(sb.toString())?.groupValues?.get(1)?.toIntOrNull()
                hits[path] = (hits[path] ?: 0) + 1
                val out = sock.getOutputStream()
                val red = redirects[path]
                if (red != null) {
                    out.write("HTTP/1.1 302 Found\r\nLocation: $red\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush(); return
                }
                val r = routes[path]
                if (r == null) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush(); return
                }
                var body = r.second
                if (rangeMax != null && rangeMax + 1 < body.size) {
                    val part = body.copyOf(rangeMax + 1)
                    out.write("HTTP/1.1 206 Partial Content\r\nContent-Type: ${r.first}\r\nContent-Range: bytes 0-$rangeMax/${body.size}\r\nContent-Length: ${part.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(part); out.flush(); return
                }
                out.write("HTTP/1.1 200 OK\r\nContent-Type: ${r.first}\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                if (stall.contains(path)) {
                    out.write(body, 0, minOf(stallAfter, body.size)); out.flush()
                    val end = System.currentTimeMillis() + 60_000
                    while (running && System.currentTimeMillis() < end) Thread.sleep(50)
                    return
                }
                val n = truncate[path] ?: body.size
                out.write(body, 0, minOf(n, body.size))
                out.flush()
            } catch (_: Exception) {
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"
    fun put(path: String, contentType: String, body: ByteArray) { routes[path] = contentType to body }
    fun stop() { running = false; server.close() }
}
