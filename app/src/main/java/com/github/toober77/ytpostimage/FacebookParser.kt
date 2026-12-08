package com.github.toober77.ytpostimage

import java.net.URLEncoder

/** FB 連結的種類。 */
enum class FbKind {
    /** `/<專頁>/posts/<id>`、`/<專頁>/posts/<文字slug>/<id>`、pfbid。 */
    POST,
    /** `/<專頁>/videos/…/<id>`、`/reel/<id>`、`/watch/?v=<id>`。 */
    VIDEO,
    /** `/photo/?fbid=`、`/photo.php?fbid=`、`/<專頁>/photos/…/<id>`。 */
    PHOTO,
    /** `permalink.php?story_fbid=`、`story.php?story_fbid=`（直接開會被導到登入頁，但 embed 可以）。 */
    PERMALINK,
    /** app 分享短連結 `/share/p|v|r/<token>`：要先跟隨轉址。 */
    SHARE,
    /** `fb.watch/<token>`：要先跟隨轉址（未登入常是轉址迴圈 → 登入頁）。 */
    FBWATCH,
}

/**
 * Facebook 連結（v1.6.0 起，實驗性）。[url] 是正規化成 `https://www.facebook.com/…` 的網址
 * （`m.`／`web.`／`mbasic.` 都改成 `www.`）；fb.watch 維持 `https://fb.watch/…`。
 */
data class FacebookLink(val url: String, val kind: FbKind, val id: String?) {
    val needsResolve: Boolean get() = kind == FbKind.SHARE || kind == FbKind.FBWATCH
}

/**
 * 跟隨轉址的結果。[loginWall]：轉到登入頁，或超過轉址上限（fb.watch 的登入轉址迴圈）。
 * [networkError]：連線失敗。
 */

data class FbRedirectResult(val finalUrl: String, val redirects: Int, val loginWall: Boolean, val networkError: Boolean = false)

/** embed（plugins/post.php）解析結果。 */
data class FacebookEmbed(
    /** 依文件順序的媒體（圖片＝embed 尺寸；影片＝hd_src，沒有則 sd_src）。 */
    val media: List<FbMedia>,
    /** embed 內記錄的數字貼文 ID（`S:_I<專頁>:<貼文>`）。 */
    val postId: String?,
    val ownerId: String?,
    /** 影片 ID（影片 embed）。 */
    val videoId: String?,
    /** 疊圖「+N」／「還有 N 張」：embed 沒列出的其餘張數。 */
    val moreCount: Int,
    /** 「這則 Facebook 貼文已無法取得使用」。 */
    val unavailable: Boolean,
    /** 「這段影片可能含有屬於其他人的內容，因此無法嵌入」。 */
    val copyrightBlocked: Boolean,
)

data class FbMedia(val kind: MediaKind, val url: String, val poster: String? = null)

/** 整個 FB 流程的結果。失敗時 [failure] 指出原因；[filePrefix] 為 `fb_<id>`（無法得知 id 時為空字串）。 */
data class FacebookResult(
    val media: List<PostImage>,
    val filePrefix: String,
    val moreCount: Int = 0,
    val failure: FbFailure? = null,
)

enum class FbFailure { LOGIN_WALL, UNAVAILABLE, COPYRIGHT, NO_MEDIA }

/**
 * 純 Kotlin 的 Facebook 解析（實驗性，不需登入、不帶 cookie、不用 GraphQL）。
 * 來源：官方 embed `https://www.facebook.com/plugins/post.php?href=<網址>`；
 * 單張／第一張的原尺寸取自貼文頁的 og:image（拿掉 `ctp` 參數）。
 */
object FacebookParser {
    private val URL_REGEX = Regex(
        """(?<![A-Za-z0-9@.-])(?:https?://)?(?:[A-Za-z0-9-]+\.)*(?:facebook\.com|fb\.watch)(?:[/?#][^\s<>"'「」『』（）]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val FB_HOSTS = Regex("""^(?:[a-z0-9-]+\.)*facebook\.com$""")
    private val FBWATCH_HOSTS = Regex("""^(?:www\.)?fb\.watch$""")
    private val NUM = Regex("^[0-9]{5,}$")
    private val PFBID = Regex("^pfbid[A-Za-z0-9]{10,}$")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{3,}$")
    private val TRAIL = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '，', '。', '、')

    // ---------------- 連結 ----------------

    fun parseLink(input: String?): FacebookLink? {
        if (input.isNullOrBlank()) return null
        fromUrl(input.trim())?.let { return it }
        for (m in URL_REGEX.findAll(input)) fromUrl(m.value.trimEnd(*TRAIL))?.let { return it }
        return null
    }

    private class Parts(val host: String, val segs: List<String>, val query: Map<String, String>)

    private fun split(url: String): Parts? {
        var s = url.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        if (!s.contains("://")) s = "https://$s"
        val scheme = s.substring(0, s.indexOf("://")).lowercase()
        if (scheme != "http" && scheme != "https") return null
        val rest = s.substring(s.indexOf("://") + 3)
        val hostEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val host = rest.substring(0, hostEnd).substringAfter('@').substringBefore(':').lowercase()
        val pq = rest.substring(hostEnd).substringBefore('#')
        val path = pq.substringBefore('?')
        val query = LinkedHashMap<String, String>()
        if ('?' in pq) {
            for (kv in pq.substringAfter('?').split('&')) {
                if (kv.isEmpty()) continue
                val k = kv.substringBefore('=')
                val v = if ('=' in kv) kv.substringAfter('=') else ""
                if (k !in query) query[k] = decode(v)
            }
        }
        val segs = path.split('/').filter { it.isNotEmpty() }.map { decode(it) }
        return Parts(host, segs, query)
    }

    private fun decode(s: String) = try { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { s }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun isPostId(s: String) = NUM.matches(s) || PFBID.matches(s)

    fun fromUrl(url: String): FacebookLink? {
        val p = split(url) ?: return null
        if (FBWATCH_HOSTS.matches(p.host)) {
            val t = p.segs.firstOrNull() ?: return null
            if (t == "login" || !TOKEN.matches(t)) return null
            return FacebookLink("https://fb.watch/$t/", FbKind.FBWATCH, null)
        }
        if (!FB_HOSTS.matches(p.host)) return null
        val segs = p.segs
        if (segs.isEmpty()) return null
        val base = "https://www.facebook.com"
        val s0 = segs[0].lowercase()
        // 登入、說明等頁面不是貼文
        if (s0 in setOf("login", "login.php", "checkpoint", "recover", "help", "policies", "plugins", "sharer", "dialog", "privacy")) return null
        // /share/p/<token>、/share/v/<token>、/share/r/<token>
        if (s0 == "share" && segs.size >= 3 && segs[1].lowercase() in setOf("p", "v", "r") && TOKEN.matches(segs[2])) {
            return FacebookLink("$base/share/${segs[1].lowercase()}/${segs[2]}/", FbKind.SHARE, null)
        }
        // /reel/<id>
        if (s0 == "reel" && segs.size >= 2 && NUM.matches(segs[1])) return FacebookLink("$base/reel/${segs[1]}/", FbKind.VIDEO, segs[1])
        // /watch/?v=<id>、/watch/<專頁>/?v=<id>
        if (s0 == "watch") {
            val v = p.query["v"]
            if (v != null && NUM.matches(v)) return FacebookLink("$base/watch/?v=$v", FbKind.VIDEO, v)
            return null
        }
        // /photo/?fbid=、/photo.php?fbid=
        if (s0 == "photo" || s0 == "photo.php") {
            val f = p.query["fbid"]
            if (f != null && NUM.matches(f)) {
                val set = p.query["set"]?.let { "&set=${enc(it)}" } ?: ""
                return FacebookLink("$base/photo.php?fbid=$f$set", FbKind.PHOTO, f)
            }
            return null
        }
        // permalink.php / story.php ?story_fbid=<id>&id=<owner>
        if (s0 == "permalink.php" || s0 == "story.php") {
            val f = p.query["story_fbid"] ?: return null
            val owner = p.query["id"]
            if (!isPostId(f)) return null
            val q = "story_fbid=${enc(f)}" + (if (owner != null && owner.isNotEmpty()) "&id=${enc(owner)}" else "")
            return FacebookLink("$base/$s0?$q", FbKind.PERMALINK, if (NUM.matches(f)) f else null)
        }
        // /<專頁>/posts/<id>、/<專頁>/posts/<slug>/<id>、/<專頁>/videos/…、/<專頁>/photos/…
        for (i in 1 until segs.size) {
            val k = segs[i].lowercase()
            if (k != "posts" && k != "videos" && k != "photos") continue
            val tail = segs.drop(i + 1)
            if (tail.isEmpty()) return null
            // 最後一段是 id（/<專頁>/posts/<slug>/<id>）；若最後一段不是 id 就不認得
            val last = tail.last()
            val owner = segs.subList(0, i).joinToString("/")
            // /<專頁>/photos/a.<相簿>/<id>、/<專頁>/photos/<相簿名>/<id>
            if (k == "photos") {
                if (!NUM.matches(last)) return null
                return FacebookLink("$base/$owner/photos/$last/", FbKind.PHOTO, last)
            }
            if (!isPostId(last)) return null
            val kind = if (k == "posts") FbKind.POST else FbKind.VIDEO
            val id = if (NUM.matches(last)) last else null
            // 去掉文字 slug：embed 的 href 若是 /posts/<slug>/<id> 會回「貼文已無法取得」
            return FacebookLink("$base/$owner/$k/$last/", kind, id)
        }
        return null
    }

    /** 是否為登入頁網址。 */
    fun isLoginUrl(url: String): Boolean {
        val p = split(url) ?: return false
        if (p.host.startsWith("login.")) return true
        val s0 = p.segs.firstOrNull()?.lowercase() ?: return false
        return s0 == "login" || s0 == "login.php" || s0 == "checkpoint"
    }

    // ---------------- embed ----------------

    /** plugins/post.php 的網址；href 會去掉文字 slug（[FacebookLink.url] 已正規化）。 */
    fun embedUrl(link: FacebookLink): String =
        "https://www.facebook.com/plugins/post.php?href=${enc(link.url)}&show_text=false&width=500"

    private val EMBEDDED_POST = Regex(""""embedded_post","S:_I(\d+):(\d+):""")
    private val VIDEO_ID = Regex(""""video_id":"(\d+)"""")
    private val MORE = Regex("""class="_52db">\s*(?:\+|還有\s*)?(\d+)\s*(?:張|more)?\s*<""")
    private val ANCHOR = Regex("""<a\b[^>]*\bhref="([^"]*)"[^>]*>""", RegexOption.IGNORE_CASE)
    private val IMG = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SRC = Regex("""\bsrc="([^"]+)"""")
    private val CLASS = Regex("""\bclass="([^"]*)"""")

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&#038;", "&").replace("&quot;", "\"")

    /** 取出所有 `<script type="application/ld+json">` 區塊：(起始位置, 內容)。用 indexOf 掃描，避免大頁面正規表示式遞迴過深。 */
    private fun ldJsonBlocks(h: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        val lower = h.lowercase()
        var i = 0
        while (true) {
            val start = lower.indexOf("<script", i)
            if (start < 0) break
            val open = lower.indexOf('>', start)
            if (open < 0) break
            val tag = lower.substring(start, open)
            val end = lower.indexOf("</script", open)
            if (end < 0) break
            if ("application/ld+json" in tag) out.add(start to h.substring(open + 1, end))
            i = end + 8
        }
        return out
    }

    fun parseEmbed(html: String): FacebookEmbed {
        val h = html.replace("\\/", "/")
        val items = ArrayList<Pair<Int, FbMedia>>()
        // 多圖：ld+json 的 ImageObject（依出現順序）
        val ldFiles = HashSet<String>()
        for ((ldPos, ldBody) in ldJsonBlocks(h)) {
            val j = MiniJson.parseOrNull(ldBody) as? Map<*, *> ?: continue
            val imgs = when (val im = j["image"]) {
                is List<*> -> im
                is Map<*, *> -> listOf(im)
                else -> emptyList<Any?>()
            }
            for (x in imgs) {
                val o = x as? Map<*, *> ?: continue
                if (o["@type"] != "ImageObject") continue
                val u = (o["contentUrl"] as? String) ?: continue
                if (!u.startsWith("http")) continue
                if (!ldFiles.add(fileKey(u))) continue
                items.add(ldPos to FbMedia(MediaKind.IMAGE, u))
            }
        }
        // 影片：videoData 的 hd_src（沒有則 sd_src）
        val vpos = h.indexOf("<video")
        val hd = jsonString(h, "hd_src")
        val sd = jsonString(h, "sd_src")
        val video = hd ?: sd
        if (video != null && video.startsWith("http")) {
            items.add((if (vpos >= 0) vpos else h.indexOf("\"hd_src\"").let { if (it < 0) h.indexOf("\"sd_src\"") else it }) to
                FbMedia(MediaKind.VIDEO, video, videoPoster(h)))
        }
        // 單張：內容圖 <a href="…photo.php?fbid=…"><img>
        if (ldFiles.isEmpty() && video == null) {
            singleContentImage(h)?.let { items.add(it) }
        }
        items.sortBy { it.first }
        val ep = EMBEDDED_POST.find(h)
        val more = MORE.find(h)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val text = visibleText(h)
        val unavailable = text.contains("貼文已無法取得") || text.contains("post is no longer available")
        val copyright = video == null && (text.contains("因此無法嵌入") || text.contains("can't be embedded") || text.contains("can’t be embedded"))
        return FacebookEmbed(
            media = items.map { it.second },
            postId = ep?.groupValues?.get(2),
            ownerId = ep?.groupValues?.get(1),
            videoId = VIDEO_ID.find(h)?.groupValues?.get(1),
            moreCount = more,
            unavailable = unavailable,
            copyrightBlocked = copyright,
        )
    }

    /** 去掉 <script>／<style> 區塊（用 indexOf，避免正規表示式在大頁面上遞迴過深造成 StackOverflow）。 */
    private fun dropBlocks(h: String, tag: String): String {
        val sb = StringBuilder()
        val lower = h.lowercase()
        var i = 0
        while (true) {
            val start = lower.indexOf("<$tag", i)
            if (start < 0) { sb.append(h, i, h.length); break }
            sb.append(h, i, start)
            val end = lower.indexOf("</$tag", start)
            if (end < 0) break
            val gt = lower.indexOf('>', end)
            i = if (gt < 0) h.length else gt + 1
        }
        return sb.toString()
    }

    private fun visibleText(h: String): String {
        val b = h.indexOf("<body")
        var body = h.substring(if (b < 0) 0 else b)
        body = dropBlocks(body, "script")
        body = dropBlocks(body, "style")
        // 去標籤
        val sb = StringBuilder(body.length)
        var inTag = false
        for (c in body) {
            if (c == '<') { inTag = true; sb.append(' ') }
            else if (c == '>') { inTag = false }
            else if (!inTag) sb.append(c)
        }
        return unescape(sb.toString()).split(Regex("\\s+")).joinToString(" ")
    }

    /** JSON 字串欄位 `"key":"…"`（`\/` 已先還原；略過 null 與重複出現的值）。 */
    private fun jsonString(h: String, key: String): String? {
        for (m in Regex(""""$key":"((?:[^"\\]|\\.)*)"""").findAll(h)) {
            val raw = m.groupValues[1]
            val v = (MiniJson.parseOrNull("\"$raw\"") as? String) ?: raw
            if (v.startsWith("http")) return v
        }
        return null
    }

    /** 影片播放器旁的封面圖（`<video>` 後面的 `<img class="…_3fnw…">`）。 */
    private fun videoPoster(h: String): String? {
        val v = h.indexOf("<video")
        if (v < 0) return null
        for (m in IMG.findAll(h, v)) {
            val cls = CLASS.find(m.value)?.groupValues?.get(1) ?: ""
            if ("_3fnw" !in cls.split(' ')) continue
            val src = SRC.find(m.value)?.groupValues?.get(1)?.let { unescape(it) } ?: continue
            if (src.startsWith("http") && "scontent" in src) return src
        }
        return null
    }

    private fun singleContentImage(h: String): Pair<Int, FbMedia>? {
        val body0 = h.indexOf("<body").coerceAtLeast(0)
        for (a in ANCHOR.findAll(h, body0)) {
            val href = unescape(a.groupValues[1])
            if (!Regex("""/photo(\.php)?/?\?[^"]*fbid=\d+""").containsMatchIn(href)) continue
            // 錨點內的第一張圖
            val close = h.indexOf("</a>", a.range.last).let { if (it < 0) h.length else it }
            val img = IMG.find(h, a.range.last)?.takeIf { it.range.first < close } ?: continue
            val src = SRC.find(img.value)?.groupValues?.get(1)?.let { unescape(it) } ?: continue
            if (src.startsWith("http") && "scontent" in src) return img.range.first to FbMedia(MediaKind.IMAGE, src)
        }
        // 備援：內容圖 class 含 _1p6f
        for (img in IMG.findAll(h, body0)) {
            val cls = CLASS.find(img.value)?.groupValues?.get(1) ?: ""
            if ("_1p6f" !in cls.split(' ')) continue
            val src = SRC.find(img.value)?.groupValues?.get(1)?.let { unescape(it) } ?: continue
            if (src.startsWith("http") && "scontent" in src) return img.range.first to FbMedia(MediaKind.IMAGE, src)
        }
        return null
    }

    /** 圖片檔名（不含網域與參數），用來判斷兩張圖是不是同一張。 */
    fun fileKey(url: String): String = url.substringBefore('?').substringAfterLast('/')

    // ---------------- 貼文頁 og:image ----------------

    /** 貼文頁 og:image（原樣）。 */
    fun ogImage(pageHtml: String): String? {
        for (m in Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(pageHtml)) {
            val t = m.value
            if (!Regex("""(?:property|name)\s*=\s*"og:image"""", RegexOption.IGNORE_CASE).containsMatchIn(t)) continue
            if (Regex("""(?:property|name)\s*=\s*"og:image:""", RegexOption.IGNORE_CASE).containsMatchIn(t)) continue
            val c = Regex("""content\s*=\s*"([^"]*)"""").find(t)?.groupValues?.get(1) ?: continue
            val u = unescape(c)
            if (u.startsWith("http")) return u
        }
        return null
    }

    /** 拿掉 og:image 網址中的 `ctp` 參數 → 原尺寸。其他參數不動（改了會 400/403）。 */
    fun removeCtp(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val base = url.substring(0, q)
        val params = url.substring(q + 1).split('&').filter { it.isNotEmpty() && it.substringBefore('=') != "ctp" }
        return if (params.isEmpty()) base else base + "?" + params.joinToString("&")
    }

    /** 讀原尺寸 og:image 用的貼文頁網址：優先用 embed 給的數字貼文 ID。 */
    fun postPageUrl(embed: FacebookEmbed, link: FacebookLink): String? {
        if (embed.postId != null && embed.ownerId != null) return "https://www.facebook.com/${embed.ownerId}/posts/${embed.postId}/"
        if (link.kind == FbKind.POST) return link.url
        return null
    }
}

/** FB 流程需要的網路動作（正式環境是 [YouTubeClient]；測試可用 fixture 或本機伺服器）。 */
interface FacebookSource {
    /** 只跟隨轉址、不下載內容；最多 [maxRedirects] 次轉址，遇到登入頁就停。 */
    fun followRedirects(url: String, maxRedirects: Int): FbRedirectResult
    /** GET 頁面內容（HTML）。 */
    fun fetchPage(url: String): String
}

/**
 * FB 抓取流程（實驗性）：
 * 1. 分享短連結 `/share/…`、`fb.watch`：先跟隨轉址（上限 [MAX_REDIRECTS]）；登入頁／超過上限 → 登入牆。
 * 2. 讀官方 embed `plugins/post.php?href=<正規化網址>`：影片（hd_src／sd_src）、多圖（ld+json）、單張內容圖。
 * 3. 有圖片時讀貼文頁 og:image（拿掉 ctp）當原尺寸：單張直接用；多圖時只有 og:image 與第 1 張是同一個檔案才替換第 1 張。
 */
object FacebookLoader {
    const val MAX_REDIRECTS = 5

    fun load(link: FacebookLink, src: FacebookSource): FacebookResult {
        var l = link
        if (l.needsResolve) {
            val r = src.followRedirects(l.url, MAX_REDIRECTS)
            if (r.networkError) throw java.io.IOException("network")
            if (r.loginWall || isLoginUrl(r.finalUrl)) return FacebookResult(emptyList(), "", failure = FbFailure.LOGIN_WALL)
            val resolved = FacebookParser.fromUrl(r.finalUrl)
            if (resolved == null || resolved.needsResolve) return FacebookResult(emptyList(), "", failure = FbFailure.LOGIN_WALL)
            l = resolved
        }
        val embed = FacebookParser.parseEmbed(src.fetchPage(FacebookParser.embedUrl(l)))
        val id = when {
            l.kind == FbKind.VIDEO && l.id != null -> l.id
            embed.videoId != null && embed.media.isNotEmpty() && embed.media.all { it.kind == MediaKind.VIDEO } -> embed.videoId
            embed.postId != null -> embed.postId
            else -> l.id
        }
        val prefix = id?.let { "fb_$it" } ?: ""
        if (embed.media.isEmpty()) {
            val f = when {
                embed.copyrightBlocked -> FbFailure.COPYRIGHT
                embed.unavailable -> FbFailure.UNAVAILABLE
                else -> FbFailure.NO_MEDIA
            }
            return FacebookResult(emptyList(), prefix, failure = f)
        }
        val media = embed.media.toMutableList()
        val imageIdx = media.indices.filter { media[it].kind == MediaKind.IMAGE }
        if (imageIdx.isNotEmpty()) {
            val page = FacebookParser.postPageUrl(embed, l)
            val og = page?.let {
                try { FacebookParser.ogImage(src.fetchPage(it)) } catch (_: java.io.IOException) { null }
            }?.let { FacebookParser.removeCtp(it) }
            if (og != null) {
                val first = imageIdx.first()
                val same = FacebookParser.fileKey(og) == FacebookParser.fileKey(media[first].url)
                if (imageIdx.size == 1 || (first == 0 && same)) media[first] = FbMedia(MediaKind.IMAGE, og)
            }
        }
        val out = media.mapIndexed { i, m ->
            val n = i + 1
            val host = m.url.substringAfter("://").substringBefore('/')
            if (m.kind == MediaKind.VIDEO) PostImage("${prefix}_$n", host, m.poster, m.poster, MediaKind.VIDEO, m.url)
            else PostImage("${prefix}_$n", host, m.url, m.url)
        }
        return FacebookResult(out, prefix, embed.moreCount)
    }

    private fun isLoginUrl(u: String) = FacebookParser.isLoginUrl(u)
}
