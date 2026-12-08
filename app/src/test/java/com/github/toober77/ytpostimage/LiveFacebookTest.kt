package com.github.toober77.ytpostimage

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 連真實 Facebook 的實測（v1.6.0）：連結解析 →（分享連結先跟隨轉址）→ embed → 貼文頁 og:image → 下載媒體，
 * 圖片用 ffprobe 看尺寸、影片讀檔頭算解析度徽章並與完整下載的 ffprobe 比對。
 * 預設略過；執行方式：`YTPOST_LIVE_FB="<連結>,…" ./gradlew testDebugUnitTest --tests '*LiveFacebookTest' -i`
 */
class LiveFacebookTest {
    private fun ffprobe(f: File): String {
        val p = ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height", "-of", "csv=p=0", f.absolutePath)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        return out
    }

    private fun badgeOf(fp: String): String? {
        val parts = fp.split(',').mapNotNull { it.trim().toIntOrNull() }
        return if (parts.size >= 2) Mp4Info.badgeLabel(Mp4Info.VideoSize(parts[0], parts[1], false)) else null
    }

    @Test fun live() {
        val list = (System.getenv("YTPOST_LIVE_FB") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        assumeTrue(list.isNotEmpty())
        val outDir = File(System.getenv("YTPOST_LIVE_OUT") ?: "/workspace/fb-v16/live-check").apply { mkdirs() }
        for (raw in list) {
            try {
                val link = LinkParser.parse(raw)
                if (link !is Link.Facebook) { println("LIVE FB not-fb: $raw -> $link"); continue }
                println("LIVE FB in=$raw kind=${link.link.kind} normalized=${link.link.url}")
                val r = FacebookLoader.load(link.link, FacebookClientSource)
                println("LIVE FB   prefix=${r.filePrefix} failure=${r.failure} items=${r.media.size} kinds=${r.media.map { it.kind }} more=${r.moreCount}")
                for ((i, m) in r.media.withIndex()) {
                    val idx = i + 1
                    if (m.isVideo) {
                        val head = YouTubeClient.fetchHead(m.videoUrl!!)
                        val size = Mp4Info.parseVideoSize(head)
                        val badge = Mp4Info.badgeLabel(size)
                        val f = File(outDir, ImageSaver.fileName(r.filePrefix, idx, "mp4"))
                        f.outputStream().use { YouTubeClient.downloadTo(m.videoUrl!!, it) }
                        val fp = ffprobe(f)
                        println("LIVE FB   #$idx VIDEO ${f.name} head=${head.size}B parsed=${size?.width}x${size?.height} badge=$badge | ffprobe=$fp badge=${badgeOf(fp)} match=${badge == badgeOf(fp)} cover=${m.hasCover}")
                    } else {
                        val d = YouTubeClient.downloadImage(m)
                        val f = File(outDir, ImageSaver.fileName(r.filePrefix, idx, d.extension))
                        f.writeBytes(d.bytes)
                        println("LIVE FB   #$idx IMAGE ${f.name} ${d.contentType} ${d.bytes.size}B ${ffprobe(f)} ctp=${d.url.contains("ctp=")} p960=${d.url.contains("p960x960")}")
                    }
                }
            } catch (e: Exception) {
                println("LIVE FB ERROR $raw: $e")
            }
            Thread.sleep(2500)
        }
    }
}
