package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

class ThreadsParserTest {
    private fun fixture(name: String): String =
        GZIPInputStream(javaClass.classLoader!!.getResourceAsStream(name)!!).use { String(it.readBytes(), Charsets.UTF_8) }

    // ---------- 連結 ----------
    @Test fun postLinks() {
        val c = "Dgi2_IrmEQ4"
        assertEquals(c, ThreadsParser.parseLink("https://www.threads.com/@natgeo/post/$c")?.code)
        assertEquals(c, ThreadsParser.parseLink("https://www.threads.net/@natgeo/post/$c")?.code)
        assertEquals(c, ThreadsParser.parseLink("threads.com/@natgeo/post/$c/")?.code)
        assertEquals(c, ThreadsParser.parseLink("https://www.threads.com/@natgeo/post/$c/some-slug-text?xmt=AQG0abc")?.code)
        assertEquals(c, ThreadsParser.parseLink("https://www.threads.com/%40natgeo/post/$c")?.code)
        assertEquals(c, ThreadsParser.parseLink("https://www.threads.com/t/$c")?.code)
        assertEquals(c, ThreadsParser.parseLink("https://www.threads.com/@natgeo/post/$c/embed")?.code)
        assertEquals("DgkxAf6kdRo", ThreadsParser.parseLink("看這篇 https://www.threads.com/@natgeo/post/DgkxAf6kdRo 。")?.code)
    }

    @Test fun shareLinks() {
        val l = ThreadsParser.parseLink("https://www.threads.com/share/FFTcRYbBm/")!!
        assertTrue(l.isShare)
        assertNull(l.code)
        assertEquals("https://www.threads.com/share/FFTcRYbBm", l.shareUrl)
        val n = ThreadsParser.parseLink("https://www.threads.net/share/FFTcRYbBm?x=1")!!
        assertTrue(n.isShare)
        assertEquals("https://www.threads.com/share/FFTcRYbBm", n.shareUrl)
        assertTrue(LinkParser.parse("Threads 分享 https://www.threads.com/share/FFTcRYbBm") is Link.Threads)
    }

    @Test fun invalidLinks() {
        assertNull(ThreadsParser.parseLink("https://www.threads.com/@natgeo"))
        assertNull(ThreadsParser.parseLink("https://www.threads.com/"))
        assertNull(ThreadsParser.parseLink("https://notthreads.com/@a/post/Dgi2_IrmEQ4"))
        assertNull(ThreadsParser.parseLink("https://www.instagram.com/p/Dgi2_IrmEQ4/"))
        assertNull(ThreadsParser.parseLink(null))
    }

    @Test fun platformAndPrefix() {
        val t = LinkParser.parse("https://www.threads.net/@natgeo/post/Dgi2_IrmEQ4?xmt=1")
        assertTrue(t is Link.Threads)
        assertEquals("th_Dgi2_IrmEQ4", t!!.filePrefix)
        assertEquals("https://www.threads.com/t/Dgi2_IrmEQ4", t.canonicalUrl)
        assertEquals("th_Dgi2_IrmEQ4_2.mp4", ImageSaver.fileName(t.filePrefix, 2, "mp4"))
        assertEquals("https://www.threads.com/@x/post/Dgi2_IrmEQ4/embed", (t as Link.Threads).link.embedUrl)
        // YouTube / IG 不受影響
        assertTrue(LinkParser.parse("https://www.youtube.com/post/UgkxruCFoMbuqHeiXLzDnT2c3GPDomU4aju5") is Link.YouTube)
        assertTrue(LinkParser.parse("https://www.instagram.com/p/DA4eKVWJTTT/") is Link.Instagram)
    }

    // ---------- embed 解析 ----------
    @Test fun singleImage() {
        val r = ThreadsParser.parse(fixture("th_single_Dgi2_IrmEQ4.html.gz"), "Dgi2_IrmEQ4")
        assertTrue(r.targetFound)
        assertEquals(1, r.media.size)
        assertFalse(r.media[0].isVideo)
        assertTrue(r.media[0].originalUrl.contains("scontent"))
        assertEquals("th_Dgi2_IrmEQ4_1", r.media[0].id)
    }

    @Test fun carouselFourImages() {
        val r = ThreadsParser.parse(fixture("th_carousel_DEqF7k-o2UD.html.gz"), "DEqF7k-o2UD")
        assertEquals(4, r.media.size)
        assertTrue(r.media.none { it.isVideo })
        assertEquals(4, r.media.map { it.originalUrl.substringBefore('?') }.distinct().size)
    }

    @Test fun mixedCarouselKeepsOrder() {
        val r = ThreadsParser.parse(fixture("th_mixed_DWO52_igL3r.html.gz"), "DWO52_igL3r")
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.VIDEO, MediaKind.IMAGE), r.media.map { it.kind })
        assertTrue(r.media[0].videoUrl!!.contains(".mp4"))
        assertTrue(r.media[1].videoUrl!!.contains(".mp4"))
    }

    @Test fun singleVideo() {
        val r = ThreadsParser.parse(fixture("th_video_DcT2YaUDaGM.html.gz"), "DcT2YaUDaGM")
        assertEquals(1, r.media.size)
        assertTrue(r.media[0].isVideo)
        assertTrue(r.media[0].videoUrl!!.startsWith("https://"))
    }

    @Test fun textOnlyReplyDoesNotTakeParentMedia() {
        val r = ThreadsParser.parse(fixture("th_reply_textonly_DUZhNgnEVzF.html.gz"), "DUZhNgnEVzF")
        assertTrue("target block exists", r.targetFound)
        assertEquals("parent's 10 images must not be taken", 0, r.media.size)
    }

    @Test fun replyWithOwnCarouselTakesOnlyOwnThree() {
        val r = ThreadsParser.parse(fixture("th_reply_carousel_C7HvMWQpjJk.html.gz"), "C7HvMWQpjJk")
        assertTrue(r.targetFound)
        assertEquals(3, r.media.size)
    }

    @Test fun quotedPostIsExcluded() {
        val r = ThreadsParser.parse(fixture("th_quote_DgnEnc-jRvA.html.gz"), "DgnEnc-jRvA")
        assertTrue(r.targetFound)
        assertEquals(0, r.media.size)
    }

    @Test fun unavailablePost() {
        val r = ThreadsParser.parse(fixture("th_unavailable.html.gz"), "DfxRiPZIXJo")
        assertFalse(r.targetFound)
        assertEquals(0, r.media.size)
    }

    @Test fun avatarsExcluded() {
        val html = """<body><div class="OuterContainer OuterContainerFull"><div class="AvatarContainer"><img class="img" src="https://scontent.cdninstagram.com/avatar.jpg"/></div>
            <div class="BodyContainerNoThreadLine"><div class="LinkAttachmentOuterContainer"><div class="LinkAttachmentImage" style="background-image: url(https://external.fbcdn.net/x.jpg)"></div></div></div></div></body>"""
        val r = ThreadsParser.parse(html, "X")
        assertTrue(r.targetFound)
        assertEquals(0, r.media.size)
    }
}
