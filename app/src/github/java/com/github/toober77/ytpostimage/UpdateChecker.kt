package com.github.toober77.ytpostimage

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** GitHub 最新 release 的資訊（v1.9.0）。 */
data class ReleaseInfo(val tag: String, val apkUrl: String?, val apkSize: Long, val body: String?) {
    /** 顯示用版本號，例如 v1.9.0。 */
    val display: String get() = "v" + UpdateChecker.stripV(tag)
}

/**
 * 靜默檢查更新（v1.9.0）：版本比較、解析 GitHub latest release、24 小時節流、下載 APK。
 * 任何錯誤都安靜處理（呼叫端不顯示錯誤）。
 */
object UpdateChecker {
    const val LATEST_URL = "https://api.github.com/repos/toober77/YTPostImage/releases/latest"
    const val USER_AGENT = "YTPostImage/1.9"
    const val DAY_MS = 24L * 60 * 60 * 1000

    /** 測試可替換 latest release 網址。 */
    @Volatile var latestUrl: String = LATEST_URL

    /** 進行中的 APK 下載連線；取消時關閉以立刻中斷讀取。 */
    @Volatile private var activeConn: HttpURLConnection? = null
    @Volatile private var activeIn: java.io.InputStream? = null

    fun cancelActiveDownload() {
        try { activeIn?.close() } catch (_: Throwable) {}
        try { activeConn?.disconnect() } catch (_: Throwable) {}
    }

    fun stripV(s: String): String = s.trim().let { if (it.startsWith("v") || it.startsWith("V")) it.substring(1) else it }

    /** 解析版本號為數字段（major, minor, patch…）；無法解析回傳 null。忽略 `-`／`+` 之後的後綴。 */
    fun parseVersion(s: String?): List<Int>? {
        if (s == null) return null
        val core = stripV(s).substringBefore('-').substringBefore('+').trim()
        if (core.isEmpty()) return null
        val parts = core.split('.')
        val nums = parts.map { it.toIntOrNull() ?: return null }
        return nums
    }

    /** 數字比較：1.10.0 > 1.9.0。無法解析的視為相等（不會誤判有新版）。 */
    fun compare(a: String?, b: String?): Int {
        val pa = parseVersion(a) ?: return 0
        val pb = parseVersion(b) ?: return 0
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    fun isNewer(latest: String?, current: String): Boolean = compare(latest, current) > 0

    /** 解析 GitHub release JSON；格式不對回傳 null。APK 取 assets 中第一個檔名以 .apk 結尾的。 */
    fun parseRelease(json: String): ReleaseInfo? {
        val o = MiniJson.obj(MiniJson.parseOrNull(json)) ?: return null
        val tag = (o["tag_name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (parseVersion(tag) == null) return null
        var url: String? = null
        var size = -1L
        for (a in MiniJson.arr(o["assets"]).orEmpty()) {
            val ao = MiniJson.obj(a) ?: continue
            val name = ao["name"] as? String ?: continue
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val u = ao["browser_download_url"] as? String ?: continue
            if (!u.startsWith("https://") && !u.startsWith("http://")) continue
            url = u
            size = (ao["size"] as? Double)?.toLong() ?: -1L
            break
        }
        return ReleaseInfo(tag, url, size, o["body"] as? String)
    }

    /** 24 小時節流：從未檢查過、或距離上次 >= 24 小時（時鐘倒退也允許檢查）。 */
    fun shouldAutoCheck(lastCheckMs: Long, nowMs: Long): Boolean {
        if (lastCheckMs <= 0L) return true
        if (nowMs < lastCheckMs) return true
        return nowMs - lastCheckMs >= DAY_MS
    }

    /** 向 GitHub 查最新 release；失敗丟出例外（呼叫端安靜處理）。 */
    fun fetchLatest(): ReleaseInfo {
        val c = URL(latestUrl).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", USER_AGENT)
            val code = c.responseCode
            if (code != 200) throw IOException("HTTP $code")
            val text = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseRelease(text) ?: throw IOException("bad release json")
        } finally {
            c.disconnect()
        }
    }

    // ---------------- 快取（SharedPreferences） ----------------

    private const val PREFS = "updates"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lastCheckMs(ctx: Context): Long = prefs(ctx).getLong("last_check", 0L)
    fun setLastCheckMs(ctx: Context, t: Long) { prefs(ctx).edit().putLong("last_check", t).apply() }

    fun cachedRelease(ctx: Context): ReleaseInfo? {
        val p = prefs(ctx)
        val tag = p.getString("tag", null) ?: return null
        return ReleaseInfo(tag, p.getString("apk_url", null), p.getLong("apk_size", -1L), p.getString("body", null))
    }

    fun cacheRelease(ctx: Context, r: ReleaseInfo) {
        prefs(ctx).edit().putString("tag", r.tag).putString("apk_url", r.apkUrl)
            .putLong("apk_size", r.apkSize).putString("body", r.body).apply()
    }

    /** 等待安裝權限的 APK（去設定頁後回來用）。 */
    fun pendingApk(ctx: Context): File? = prefs(ctx).getString("pending_apk", null)?.let { File(it) }?.takeIf { it.isFile }
    fun setPendingApk(ctx: Context, f: File?) { prefs(ctx).edit().putString("pending_apk", f?.absolutePath).apply() }

    // ---------------- APK 下載 ----------------

    fun updatesDir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }

    fun apkFileName(tag: String) = "YTPostImage-" + stripV(tag).replace(Regex("[^A-Za-z0-9._-]"), "_").let { "v$it" } + ".apk"

    /** 清掉 updates 資料夾中的舊 APK／半成品（保留 [keep]）。 */
    fun cleanStale(ctx: Context, keep: File? = pendingApk(ctx)) {
        updatesDir(ctx).listFiles()?.forEach { f ->
            if (keep == null || f.absolutePath != keep.absolutePath) f.delete()
        }
    }

    /**
     * 下載 APK 到 cacheDir/updates/YTPostImage-v<版本>.apk。
     * 先寫 .part，完成後改名；取消或錯誤時刪掉半成品。
     */
    fun downloadApk(ctx: Context, url: String, tag: String, isCancelled: () -> Boolean, onProgress: (Long, Long) -> Unit): File {
        val target = File(updatesDir(ctx), apkFileName(tag))
        cleanStale(ctx, keep = null)
        val part = File(updatesDir(ctx), target.name + ".part")
        var c: HttpURLConnection? = null
        try {
            var u = url
            var conn: HttpURLConnection
            var hops = 0
            while (true) {
                conn = URL(u).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", USER_AGENT)
                val code = conn.responseCode
                if (code in 300..399 && hops < 5) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("redirect without location")
                    conn.disconnect()
                    u = URL(URL(u), loc).toString()
                    hops++
                    continue
                }
                if (code != 200) throw IOException("HTTP $code")
                break
            }
            c = conn
            activeConn = conn
            val total = conn.contentLengthLong
            var read = 0L
            conn.inputStream.also { activeIn = it }.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw SaveCancelledException()
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress(read, total)
                    }
                }
            }
            if (isCancelled()) throw SaveCancelledException()
            if (total > 0 && read != total) throw IOException("incomplete download")
            if (read <= 0) throw IOException("empty download")
            if (!part.renameTo(target)) throw IOException("rename failed")
            return target
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            try { c?.disconnect() } catch (_: Throwable) {}
            activeConn = null
            activeIn = null
        }
    }
}
