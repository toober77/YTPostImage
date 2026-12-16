package com.github.toober77.ytpostimage

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

class ConsentException : IOException("consent page")
class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** 下載好的圖片資料。 */
class DownloadedImage(val bytes: ByteArray, val contentType: String?, val url: String) {
    /** 依 Content-Type（或檔頭魔術位元組）決定副檔名。 */
    val extension: String get() = YouTubeClient.extensionFor(contentType, bytes)
    val mimeType: String get() = when (extension) {
        "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"
        "heic" -> "image/heic"; "avif" -> "image/avif"; else -> "image/jpeg"
    }
}

/** 不依賴 Android 的網路層（HttpURLConnection），方便在 JVM 上直接做實測。 */
object YouTubeClient {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    const val ACCEPT_LANGUAGE = "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7"
    // 歐盟同意頁用的 cookie（SOCS 為「已接受」的標記）；一律先帶上，可避免被導到 consent.youtube.com
    const val CONSENT_COOKIE = "SOCS=CAI; CONSENT=YES+1"
    private const val MAX_HTML = 12 * 1024 * 1024
    private const val MAX_IMAGE = 64 * 1024 * 1024

    /** IG／Threads／Facebook 一律用誠實的 App UA（FB 對瀏覽器 UA 會回 400）；不偽裝成搜尋引擎爬蟲。 */
    const val IG_USER_AGENT = "YTPostImage/1.6"

    private fun isIgHost(host: String) = host.endsWith("instagram.com") || host.endsWith("cdninstagram.com") || host.endsWith("fbcdn.net") ||
        host == "threads.com" || host.endsWith(".threads.com") || host == "threads.net" || host.endsWith(".threads.net") ||
        host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host.endsWith(".fb.watch")

    private fun open(url: String, forImage: Boolean, range: String? = null): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        val ig = isIgHost(URL(url).host)
        c.instanceFollowRedirects = false
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", if (ig) IG_USER_AGENT else USER_AGENT)
        if (range != null) c.setRequestProperty("Range", range)
        c.setRequestProperty("Accept-Language", ACCEPT_LANGUAGE)
        c.setRequestProperty("Accept-Encoding", "gzip")
        if (forImage) {
            c.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        } else {
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            if (!ig) c.setRequestProperty("Cookie", CONSENT_COOKIE)
        }
        return c
    }

    private fun stream(c: HttpURLConnection, ctl: TransferControl? = null): InputStream {
        val raw = c.inputStream
        ctl?.attachStream(raw)
        return if ("gzip".equals(c.contentEncoding, true)) GZIPInputStream(raw) else raw
    }

    /**
     * 讀完整個回應，並回報進度、檢查中斷／逾時（v1.7.0）。[limit] 以下載位元組計。
     */
    private fun readAllControlled(i: InputStream, limit: Int, ctl: TransferControl, total: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var read = 0L
        ctl.progress(0, total)
        while (true) {
            val n = ctl.read(i, buf)
            if (n < 0) break
            out.write(buf, 0, n)
            read += n
            ctl.progress(read, total)
            if (out.size() > limit) throw IOException("response too large")
        }
        ctl.progress(read, if (total > 0) total else read)
        return out.toByteArray()
    }

    private fun readAll(i: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw IOException("response too large")
        }
        return out.toByteArray()
    }

    /** GET 並手動跟隨最多 6 次轉址；若被導到同意頁丟出 [ConsentException]。 */
    private fun get(url: String, forImage: Boolean, ctl: TransferControl? = null): Pair<HttpURLConnection, ByteArray> {
        var u = url
        repeat(7) {
            ctl?.check()
            val c = open(u, forImage)
            ctl?.attach(c)
            if (ctl != null) c.readTimeout = ctl.pollMs
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw HttpStatusException(code)
                    u = URL(URL(u), loc).toString()
                    if (URL(u).host.startsWith("consent.")) throw ConsentException()
                    return@repeat
                }
                if (code != 200) throw HttpStatusException(code)
                val limit = if (forImage) MAX_IMAGE else MAX_HTML
                val data = stream(c, ctl).use {
                    if (ctl == null) readAll(it, limit) else readAllControlled(it, limit, ctl, c.contentLengthLong)
                }
                return c to data
            } catch (e: IOException) {
                if (ctl != null) ctl.rethrow(e)
                throw e
            } finally {
                ctl?.detach()
                c.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    /**
     * 下載圖片（v1.7.0）：與 [downloadImage] 相同（先試原尺寸網址，失敗再試備用網址），
     * 但以串流方式讀取並回報位元組進度，且可中斷／逾時中止（[ctl]）。
     */
    fun downloadImageControlled(img: PostImage, ctl: TransferControl): DownloadedImage {
        var last: Exception? = null
        for (u in listOf(img.originalUrl, img.fallbackUrl).distinct()) {
            ctl.check()
            try {
                val (c, data) = get(u, true, ctl)
                val ct = c.contentType
                // 串流結束後再檢查一次：看門狗為了中斷／停滯而關閉連線時，讀取可能以正常結束收場，不能把半截內容當成完整圖片
                ctl.check()
                val len = c.contentLengthLong
                if (c.contentEncoding == null && len > 0 && data.size.toLong() < len) throw IOException("incomplete download: ${data.size}/$len")
                if (data.isEmpty()) throw IOException("empty")
                if (ct != null && !ct.startsWith("image/") && !ct.startsWith("application/octet")) throw IOException("not image: $ct")
                return DownloadedImage(data, ct, u)
            } catch (e: SaveCancelledException) {
                throw e
            } catch (e: StallException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("download failed")
    }

    /** 下載一般 URL 的位元組（縮圖預覽用）。 */
    fun downloadBytes(url: String): ByteArray = get(url, true).second

    /** 下載 IG 的 embed 頁（`/p/<code>/embed/captioned/`）。 */
    fun fetchInstagramEmbed(link: IgLink): String = String(get(link.embedUrl, false).second, Charsets.UTF_8)

    /** 下載 Threads 的官方 embed 頁（`/@x/post/<code>/embed`）。 */
    fun fetchThreadsEmbed(link: ThreadsLink): String = String(get(link.embedUrl, false).second, Charsets.UTF_8)

    /**
     * 跟隨轉址，回傳最終網址（不下載內容）。用於 Threads app 分享的短連結 `/share/<token>` → `/@user/post/<code>`。
     * 若沒有轉址就回傳原網址。
     */
    fun resolveRedirect(url: String): String {
        var u = url
        repeat(7) {
            val c = open(u, false)
            try {
                c.requestMethod = "GET"
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return u
                    u = URL(URL(u), loc).toString()
                    return@repeat
                }
                return u
            } finally {
                c.disconnect()
            }
        }
        return u
    }

    /**
     * 只讀取 [url] 開頭最多 [maxBytes] 位元組（HTTP Range），用於讀 MP4 檔頭取得影片解析度。
     * 伺服器若不支援 Range 而回 200，也只讀前 [maxBytes] 就中斷連線。
     */
    fun fetchHead(url: String, maxBytes: Int = 256 * 1024): ByteArray {
        var u = url
        repeat(7) {
            val c = open(u, true, "bytes=0-${maxBytes - 1}")
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw HttpStatusException(code)
                    u = URL(URL(u), loc).toString()
                    return@repeat
                }
                if (code != 200 && code != 206) throw HttpStatusException(code)
                val out = ByteArrayOutputStream()
                stream(c).use { inp ->
                    val buf = ByteArray(32 * 1024)
                    while (out.size() < maxBytes) {
                        val n = inp.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
                return out.toByteArray()
            } finally {
                c.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    /**
     * FB 分享短連結／fb.watch：手動跟隨轉址（最多 [maxRedirects] 次），不下載內容。
     * 轉到登入頁（`/login`）就停並標記 loginWall；超過上限（fb.watch 的登入轉址迴圈）也視為 loginWall。
     */
    fun followFacebookRedirects(url: String, maxRedirects: Int = 5): FbRedirectResult {
        var u = url
        var n = 0
        if (FacebookParser.isLoginUrl(u)) return FbRedirectResult(u, 0, true)
        while (true) {
            val c = open(u, false)
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return FbRedirectResult(u, n, false)
                    val next = URL(URL(u), loc).toString()
                    n++
                    if (FacebookParser.isLoginUrl(next)) return FbRedirectResult(next, n, true)
                    if (n > maxRedirects) return FbRedirectResult(next, n, true)
                    u = next
                    continue
                }
                return FbRedirectResult(u, n, FacebookParser.isLoginUrl(u))
            } finally {
                c.disconnect()
            }
        }
    }

    /** 下載貼文頁 HTML。 */
    fun fetchHtml(postUrl: String): String {
        val (c, data) = get(postUrl, false)
        val html = String(data, Charsets.UTF_8)
        if (URL(c.url.toString()).host.startsWith("consent.") || html.contains("action=\"https://consent.youtube.com")) throw ConsentException()
        return html
    }

    /** 下載圖片；先試 `=d`，失敗再試 `=s0`。 */
    fun downloadImage(img: PostImage): DownloadedImage {
        var last: Exception? = null
        for (u in listOf(img.originalUrl, img.fallbackUrl).distinct()) {
            try {
                val (c, data) = get(u, true)
                val ct = c.contentType
                if (data.isEmpty()) throw IOException("empty")
                if (ct != null && !ct.startsWith("image/") && !ct.startsWith("application/octet")) throw IOException("not image: $ct")
                return DownloadedImage(data, ct, u)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("download failed")
    }

    // ---------------- 影片：串流下載（不整檔放進記憶體）----------------

    /** 串流下載結果。[contentLength] 為伺服器宣告的長度（沒有則 -1）。 */
    class StreamResult(val contentType: String?, val bytesWritten: Long, val contentLength: Long, val url: String)

    /**
     * 以串流方式把 [url] 的內容寫進 [out]（固定大小緩衝區），可用於大影片。
     * 手動跟隨最多 6 次轉址。[onProgress] 會定期收到（已寫入位元組, 總位元組或 -1）。
     * 若伺服器有給 Content-Length 但實際寫入長度不符（下載中斷），丟出 [IOException]。
     */
    fun downloadTo(url: String, out: OutputStream, ctl: TransferControl? = null, onProgress: ((Long, Long) -> Unit)? = null): StreamResult {
        var u = url
        repeat(7) {
            ctl?.check()
            val c = open(u, true)
            ctl?.attach(c)
            if (ctl != null) c.readTimeout = ctl.pollMs
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw HttpStatusException(code)
                    u = URL(URL(u), loc).toString()
                    if (URL(u).host.startsWith("consent.")) throw ConsentException()
                    return@repeat
                }
                if (code != 200) throw HttpStatusException(code)
                val ct = c.contentType
                val total = c.contentLengthLong
                var written = 0L
                var lastReport = 0L
                ctl?.progress(0, total)
                stream(c, ctl).use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = if (ctl != null) ctl.read(inp, buf) else inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        ctl?.progress(written, total)
                        if (onProgress != null && written - lastReport >= 256 * 1024) {
                            lastReport = written
                            onProgress(written, total)
                        }
                    }
                }
                out.flush()
                if (written == 0L) throw IOException("empty")
                // gzip 傳輸時 Content-Length 是壓縮後長度，不能拿來比對
                val gzipped = "gzip".equals(c.contentEncoding, true)
                if (!gzipped && total > 0 && written != total) throw IOException("incomplete download: $written/$total")
                onProgress?.invoke(written, total)
                return StreamResult(ct, written, total, u)
            } catch (e: IOException) {
                if (ctl != null) ctl.rethrow(e)
                throw e
            } finally {
                ctl?.detach()
                c.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    /** 檢查檔頭是否為 MP4／MOV（第 4～8 位元組為 `ftyp`）。 */
    fun looksLikeMp4(head: ByteArray): Boolean =
        head.size >= 12 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()

    fun extensionFor(contentType: String?, bytes: ByteArray): String {
        when (contentType?.substringBefore(';')?.trim()?.lowercase()) {
            "image/jpeg", "image/jpg" -> return "jpg"
            "image/png" -> return "png"
            "image/webp" -> return "webp"
            "image/gif" -> return "gif"
            "image/heic", "image/heif" -> return "heic"
            "image/avif" -> return "avif"
        }
        fun b(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        return when {
            b(0) == 0xFF && b(1) == 0xD8 -> "jpg"
            b(0) == 0x89 && b(1) == 0x50 -> "png"
            b(0) == 0x47 && b(1) == 0x49 -> "gif"
            b(0) == 0x52 && b(1) == 0x49 && b(8) == 0x57 -> "webp"
            else -> "jpg"
        }
    }
}

/** FB 的網路動作（誠實 UA `YTPostImage/1.6`，不帶 cookie）。 */
object FacebookClientSource : FacebookSource {
    override fun followRedirects(url: String, maxRedirects: Int): FbRedirectResult = YouTubeClient.followFacebookRedirects(url, maxRedirects)
    override fun fetchPage(url: String): String = YouTubeClient.fetchHtml(url)
}

/** Threads 分享短連結無法解析成貼文。 */
class ShareLinkException : IOException("threads share link")
