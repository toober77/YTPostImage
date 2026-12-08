package com.github.toober77.ytpostimage

/** Threads 連結。[code] 為貼文代碼；若是 app 分享的短連結 `/share/<token>`，[code] 為 null、[shareUrl] 為短連結（需先跟隨轉址）。 */
data class ThreadsLink(val code: String?, val shareUrl: String? = null) {
    val isShare: Boolean get() = code == null
    val canonicalUrl: String get() = if (code != null) "https://www.threads.com/t/$code" else shareUrl!!
    /** 官方 embed 頁；使用者名稱寫什麼都可以（實測 @x 也可）。 */
    val embedUrl: String get() = "https://www.threads.com/@x/post/$code/embed"
}

/** Threads embed 解析結果。[targetFound]：頁面中有沒有目標貼文區塊（沒有＝貼文不存在／已刪除）。 */
data class ThreadsResult(val media: List<PostImage>, val targetFound: Boolean)

/**
 * 純 Kotlin 的 Threads 解析（實驗性）：讀官方 embed 頁 `/@x/post/<code>/embed` 的 HTML。
 * embed 頁若是「回覆」或串文續篇，會把上方的原貼文／前一篇一起顯示在前面：
 * - 上方貼文：`<div class="OuterContainer …">`（沒有 OuterContainerFull）
 * - 目標貼文：`<div class="OuterContainer OuterContainerFull …">`
 * - 引用貼文：目標貼文內巢狀的 `<div class="OuterContainer … OuterContainerQuotePost">`
 * 只取目標貼文區塊，並排除其中的引用貼文；媒體只收 `SoloMediaContainer`／`MediaScrollImageContainer` 內的
 * `<img>` 與 `<video><source>`（依文件順序），頭像、社群標籤圖示、連結預覽圖都不收。
 */
object ThreadsParser {
    private val URL_REGEX = Regex(
        """(?<![A-Za-z0-9@.-])(?:https?://)?(?:[A-Za-z0-9-]+\.)*threads\.(?:com|net)(?:[/?#][^\s<>"'「」『』（）]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val TH_HOSTS = Regex("""^(?:[a-z0-9-]+\.)*threads\.(?:com|net)$""")
    private val CODE = Regex("^[A-Za-z0-9_-]{6,}$")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{3,}$")
    private val TRAIL = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '，', '。', '、')

    /** 從輸入（網址或夾雜其他字的分享文字）取出 Threads 貼文連結；不是 Threads 連結回傳 null。 */
    fun parseLink(input: String?): ThreadsLink? {
        if (input.isNullOrBlank()) return null
        fromUrl(input.trim())?.let { return it }
        for (m in URL_REGEX.findAll(input)) fromUrl(m.value.trimEnd(*TRAIL))?.let { return it }
        return null
    }

    fun fromUrl(url: String): ThreadsLink? {
        var s = url.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        if (!s.contains("://")) s = "https://$s"
        val rest = s.substring(s.indexOf("://") + 3)
        val hostEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val host = rest.substring(0, hostEnd).substringAfter('@').substringBefore(':').lowercase()
        if (!TH_HOSTS.matches(host)) return null
        val path = rest.substring(hostEnd).substringBefore('#').substringBefore('?')
        val segs = path.split('/').filter { it.isNotEmpty() }.map {
            try { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { it }
        }
        if (segs.isEmpty()) return null
        // /share/<token>
        if (segs[0] == "share" && segs.size >= 2 && TOKEN.matches(segs[1])) {
            return ThreadsLink(null, "https://www.threads.com/share/${segs[1]}")
        }
        // /t/<code>
        if (segs[0] == "t" && segs.size >= 2 && CODE.matches(segs[1])) return ThreadsLink(segs[1])
        // /@user/post/<code>[/<slug>][/embed]
        if (segs[0].startsWith("@") && segs.size >= 3 && segs[1] == "post" && CODE.matches(segs[2])) return ThreadsLink(segs[2])
        return null
    }

    // ---------------- embed HTML ----------------

    private class Node(val tag: String, val classes: Set<String>, val attrs: String, val parent: Node?) {
        val children = ArrayList<Node>()
        val isOuter get() = "OuterContainer" in classes
        fun ancestors(): Sequence<Node> = generateSequence(parent) { it.parent }
        fun hasAncestorClass(c: String) = ancestors().any { c in it.classes }
    }

    private val TAG = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9]*)\b([^>]*)>""")
    private val VOID = setOf("img", "br", "hr", "input", "meta", "link", "source", "area", "base", "col", "embed", "param", "track", "wbr")
    private val CLASS = Regex("""\bclass="([^"]*)"""")
    private val SRC = Regex("""\bsrc="([^"]+)"""")
    private val DROP_BLOCKS = Regex("""<(script|style|svg|noscript)\b[^>]*>.*?</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    private fun buildTree(html: String): Node {
        val root = Node("#root", emptySet(), "", null)
        var cur = root
        val cleaned = DROP_BLOCKS.replace(html, "")
        for (m in TAG.findAll(cleaned)) {
            val closing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            val attrs = m.groupValues[3]
            if (tag in VOID) {
                if (!closing) cur.children.add(Node(tag, classesOf(attrs), attrs, cur))
                continue
            }
            if (!closing) {
                val n = Node(tag, classesOf(attrs), attrs, cur)
                cur.children.add(n)
                if (!attrs.trimEnd().endsWith("/")) cur = n
            } else {
                // 往上找相同標籤的開啟節點（容忍未關閉的標籤）
                var p: Node? = cur
                while (p != null && p.tag != tag) p = p.parent
                if (p != null && p.parent != null) cur = p.parent
            }
        }
        return root
    }

    private fun classesOf(attrs: String): Set<String> =
        CLASS.find(attrs)?.groupValues?.get(1)?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    private fun walk(n: Node): Sequence<Node> = sequence {
        yield(n)
        for (c in n.children) yieldAll(walk(c))
    }

    fun parse(html: String, code: String): ThreadsResult {
        val root = buildTree(html)
        val outers = walk(root).filter { it.tag == "div" && it.isOuter }.toList()
        // 最上層的貼文區塊：祖先中沒有其他 OuterContainer
        val top = outers.filter { o -> o.ancestors().none { it.isOuter } }
        val targets = top.filter { "OuterContainerFull" in it.classes && "OuterContainerQuotePost" !in it.classes }
        val target = targets.lastOrNull() ?: return ThreadsResult(emptyList(), false)
        val out = ArrayList<PostImage>()
        var n = 0
        for (node in walk(target)) {
            if (node === target) continue
            // 排除引用貼文
            if (node.ancestors().any { "OuterContainerQuotePost" in it.classes || "QuotePostContainer" in it.classes }) continue
            val inMedia = node.ancestors().any { "SoloMediaContainer" in it.classes || "MediaScrollImageContainer" in it.classes }
            if (!inMedia) continue
            // <source> 由外層 <video> 處理
            if (node.tag == "source") continue
            when (node.tag) {
                "img" -> {
                    val u = SRC.find(node.attrs)?.groupValues?.get(1)?.let { InstagramParser.htmlUnescape(it) } ?: continue
                    if (!u.startsWith("http") || "static.cdninstagram.com" in u) continue
                    n++
                    out.add(PostImage("th_${code}_$n", hostOf(u), u, null))
                }
                "video" -> {
                    val src = node.children.firstOrNull { it.tag == "source" && SRC.containsMatchIn(it.attrs) }
                        ?.let { SRC.find(it.attrs)!!.groupValues[1] }
                        ?: SRC.find(node.attrs)?.groupValues?.get(1)
                    val u = src?.let { InstagramParser.htmlUnescape(it) } ?: continue
                    if (!u.startsWith("http")) continue
                    n++
                    out.add(PostImage("th_${code}_$n", hostOf(u), null, null, MediaKind.VIDEO, u))
                }
            }
        }
        return ThreadsResult(out, true)
    }

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/')
}
