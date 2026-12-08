package com.github.toober77.ytpostimage

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 連真實 Threads／IG 的實測（v1.5.0）：解析 embed → 對每個影片只讀檔頭 256KB 算解析度徽章 → 下載完整影片用 ffprobe 比對。
 * 預設略過；執行方式：`YTPOST_LIVE_THREADS="<連結>,…" [YTPOST_LIVE_IG=…] ./gradlew testDebugUnitTest --tests '*LiveThreadsTest' -i`
 */
class LiveThreadsTest {
    private fun ffprobe(f: File): String {
        val p = ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height", "-of", "csv=p=0", f.absolutePath)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        return out
    }

    private fun check(raw: String, outDir: File) {
        var link = LinkParser.parse(raw) ?: error("bad link $raw")
        if (link is Link.Threads && link.link.isShare) {
            val finalUrl = YouTubeClient.resolveRedirect(link.link.shareUrl!!)
            val r = ThreadsParser.parseLink(finalUrl)
            println("LIVE share $raw -> $finalUrl (code=${r?.code})")
            if (r?.code == null) return
            link = Link.Threads(r)
        }
        val media: List<PostImage>
        when (link) {
            is Link.Threads -> {
                val r = ThreadsParser.parse(YouTubeClient.fetchThreadsEmbed(link.link), link.link.code!!)
                println("LIVE Threads ${link.canonicalUrl} targetFound=${r.targetFound} items=${r.media.size} kinds=${r.media.map { it.kind }}")
                media = r.media
            }
            is Link.Instagram -> {
                val r = InstagramParser.parse(YouTubeClient.fetchInstagramEmbed(link.link), link.link)
                println("LIVE IG ${link.canonicalUrl} items=${r.images.size} kinds=${r.images.map { it.kind }}")
                media = r.images
            }
            else -> { println("LIVE skip $raw"); return }
        }
        for ((i, m) in media.withIndex()) {
            val name = ImageSaver.fileName(link.filePrefix, i + 1, if (m.isVideo) "mp4" else "jpg")
            if (m.isVideo) {
                val t0 = System.currentTimeMillis()
                val head = YouTubeClient.fetchHead(m.videoUrl!!)
                val size = Mp4Info.parseVideoSize(head)
                val badge = Mp4Info.badgeLabel(size)
                val f = File(outDir, name)
                f.outputStream().use { YouTubeClient.downloadTo(m.videoUrl!!, it) }
                val fp = ffprobe(f)
                val fpParts = fp.split(',').mapNotNull { it.trim().toIntOrNull() }
                val fpBadge = if (fpParts.size >= 2) Mp4Info.badgeLabel(Mp4Info.VideoSize(fpParts[0], fpParts[1], false)) else null
                println("LIVE   #$name VIDEO head=${head.size}B parsed=${size?.width}x${size?.height} rotated=${size?.rotated} badge=$badge | ffprobe=$fp badge=$fpBadge match=${badge == fpBadge} (${System.currentTimeMillis() - t0}ms incl. full download)")
            } else {
                val d = YouTubeClient.downloadImage(m)
                println("LIVE   #$name IMAGE ${d.contentType} ${d.bytes.size}B")
            }
        }
    }

    @Test fun live() {
        val links = (System.getenv("YTPOST_LIVE_THREADS") ?: "") + "," + (System.getenv("YTPOST_LIVE_IG") ?: "")
        val list = links.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        assumeTrue(list.isNotEmpty())
        val outDir = File(System.getenv("YTPOST_LIVE_OUT") ?: "/workspace/threads-test/live-v150").apply { mkdirs() }
        for (l in list) {
            try { check(l, outDir) } catch (e: Exception) { println("LIVE ERROR $l: $e") }
            Thread.sleep(2000)
        }
    }
}
