package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

/** Facebook（v1.6.0，實驗性）連結解析與 embed／貼文頁解析，使用 /workspace/fb-test 的實測頁面 fixture。 */
class FacebookParserTest {
    private fun fixture(name: String): String =
        GZIPInputStream(javaClass.classLoader!!.getResourceAsStream(name)!!).bufferedReader().readText()

    private fun fb(url: String) = LinkParser.parse(url) as? Link.Facebook

    // ---------------- 連結 ----------------

    @Test fun postLinks() {
        val a = fb("https://www.facebook.com/SanooMobile/posts/1441260238013005/")!!
        assertEquals(FbKind.POST, a.link.kind)
        assertEquals("https://www.facebook.com/SanooMobile/posts/1441260238013005/", a.link.url)
        assertEquals("fb_1441260238013005", a.filePrefix)
        // pfbid：沒有數字 id
        val p = fb("https://www.facebook.com/NASA/posts/pfbid06dQ3AbwtMVtGMtsaKjTBYgMpdP4KbXapkTPFCuQwVYLeVoCRSgzd3vnfZzR3nkwAl")!!
        assertEquals(FbKind.POST, p.link.kind)
        assertNull(p.link.id)
        assertEquals("", p.filePrefix)
    }

    @Test fun slugIsStripped() {
        val s = fb("https://www.facebook.com/natgeo/posts/the-bavarian-alps-in-germany-stretch-across-deep-valleys-as-a-climber-pauses-to-/1507018487462243/")!!
        assertEquals("https://www.facebook.com/natgeo/posts/1507018487462243/", s.link.url)
        assertEquals("fb_1507018487462243", s.filePrefix)
        assertEquals(
            "https://www.facebook.com/plugins/post.php?href=https%3A%2F%2Fwww.facebook.com%2Fnatgeo%2Fposts%2F1507018487462243%2F&show_text=false&width=500",
            FacebookParser.embedUrl(s.link)
        )
        val v = fb("https://www.facebook.com/NASA/videos/artemis-ii-moon-mission-complete/2144422086394464/")!!
        assertEquals("https://www.facebook.com/NASA/videos/2144422086394464/", v.link.url)
        assertEquals(FbKind.VIDEO, v.link.kind)
    }

    @Test fun mobileAndWebHostsNormalizeToWww() {
        for (h in listOf("m.facebook.com", "web.facebook.com", "mbasic.facebook.com", "facebook.com")) {
            val l = fb("https://$h/natgeo/posts/1507018487462243/?_rdc=1&_rdr")!!
            assertEquals(h, "https://www.facebook.com/natgeo/posts/1507018487462243/", l.link.url)
        }
    }

    @Test fun videoLinks() {
        assertEquals("fb_1056346190744779", fb("https://www.facebook.com/reel/1056346190744779/")!!.filePrefix)
        val w = fb("https://www.facebook.com/watch/?v=2144422086394464")!!
        assertEquals(FbKind.VIDEO, w.link.kind)
        assertEquals("https://www.facebook.com/watch/?v=2144422086394464", w.link.url)
    }

    @Test fun photoAndPermalinkLinks() {
        val p = fb("https://www.facebook.com/photo/?fbid=1638200237675346&set=a.416661013162614")!!
        assertEquals(FbKind.PHOTO, p.link.kind)
        assertEquals("https://www.facebook.com/photo.php?fbid=1638200237675346&set=a.416661013162614", p.link.url)
        assertEquals(FbKind.PHOTO, fb("https://www.facebook.com/photo.php?fbid=1638200237675346")!!.link.kind)
        assertEquals(FbKind.PHOTO, fb("https://www.facebook.com/NASA/photos/1638200237675346/")!!.link.kind)
        val pl = fb("https://www.facebook.com/permalink.php?story_fbid=1638200251008678&id=100044561550831")!!
        assertEquals(FbKind.PERMALINK, pl.link.kind)
        assertEquals("fb_1638200251008678", pl.filePrefix)
        assertEquals(FbKind.PERMALINK, fb("https://www.facebook.com/story.php?story_fbid=1638200251008678&id=100044561550831")!!.link.kind)
    }

    @Test fun shareLinksAndFbWatch() {
        // FB app 分享的文字
        val s = fb("來看看這則貼文！ https://www.facebook.com/share/p/1E8RhjH7dD/")!!
        assertEquals(FbKind.SHARE, s.link.kind)
        assertTrue(s.link.needsResolve)
        assertEquals("https://www.facebook.com/share/p/1E8RhjH7dD/", LinkParser.extractUrl("來看看這則貼文！ https://www.facebook.com/share/p/1E8RhjH7dD/"))
        assertEquals(FbKind.SHARE, fb("https://www.facebook.com/share/r/1HPFRYGzo5/")!!.link.kind)
        assertEquals(FbKind.SHARE, fb("https://m.facebook.com/share/v/1EqkWPhJmr/?mibextid=wwXIfr")!!.link.kind)
        val w = fb("https://fb.watch/7zK5NDl3Dw/")!!
        assertEquals(FbKind.FBWATCH, w.link.kind)
        assertTrue(w.link.needsResolve)
    }

    @Test fun invalidLinks() {
        assertNull(FacebookParser.parseLink("https://www.facebook.com/"))
        assertNull(FacebookParser.parseLink("https://www.facebook.com/login/?next=x"))
        assertNull(FacebookParser.parseLink("https://www.facebook.com/natgeo"))
        assertNull(FacebookParser.parseLink("https://notfacebook.com/a/posts/123456/"))
        // 其他平台不受影響
        assertTrue(LinkParser.parse("https://www.threads.com/share/abc123/") is Link.Threads)
        assertTrue(LinkParser.parse("https://www.instagram.com/p/C_lb34cSmob/") is Link.Instagram)
    }

    // ---------------- embed 解析 ----------------

    @Test fun singlePhotoEmbed() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_single_natgeo.html.gz"))
        assertEquals(1, e.media.size)
        assertEquals(MediaKind.IMAGE, e.media[0].kind)
        assertEquals("1507018487462243", e.postId)
        assertEquals("100044623170418", e.ownerId)
        assertEquals(0, e.moreCount)
    }

    @Test fun multiPhotoFive() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_multi5_sanoo.html.gz"))
        assertEquals(5, e.media.size)
        assertTrue(e.media.all { it.kind == MediaKind.IMAGE })
        assertEquals("1441260238013005", e.postId)
        assertEquals(0, e.moreCount)
        // 順序＝ld+json 順序
        assertTrue(e.media[0].url.contains("1441260021346360"))
        assertTrue(e.media[4].url.contains("1441260221346340"))
    }

    @Test fun multiPhotoSevenShowsFivePlusTwo() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_multi7_david.html.gz"))
        assertEquals(5, e.media.size)
        assertEquals(2, e.moreCount)
        assertEquals("122093211663582890", e.postId)
    }

    @Test fun videoAndReelEmbeds() {
        for (f in listOf("fb_embed_video_nasa.html.gz", "fb_embed_reel_nasa.html.gz")) {
            val e = FacebookParser.parseEmbed(fixture(f))
            assertEquals(f, 1, e.media.size)
            assertEquals(f, MediaKind.VIDEO, e.media[0].kind)
            assertTrue(f, e.media[0].url.contains(".mp4"))
            assertNotNull(f, e.media[0].poster)
        }
        assertEquals("2144422086394464", FacebookParser.parseEmbed(fixture("fb_embed_video_nasa.html.gz")).videoId)
        assertEquals("1056346190744779", FacebookParser.parseEmbed(fixture("fb_embed_reel_nasa.html.gz")).videoId)
    }

    @Test fun copyrightBlockedVideo() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_copyright_reel.html.gz"))
        assertTrue(e.media.isEmpty())
        assertTrue(e.copyrightBlocked)
    }

    @Test fun unavailablePost() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_unavailable_slug.html.gz"))
        assertTrue(e.media.isEmpty())
        assertTrue(e.unavailable)
    }

    @Test fun photoLinkEmbedRevealsParentPost() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_photo_nasa.html.gz"))
        assertEquals(1, e.media.size)
        assertEquals("1638200251008678", e.postId)
        val e2 = FacebookParser.parseEmbed(fixture("fb_embed_photo2nd_david.html.gz"))
        assertEquals(5, e2.media.size)
        assertEquals("122093211663582890", e2.postId)
    }

    @Test fun pfbidEmbedGivesNumericPostId() {
        val e = FacebookParser.parseEmbed(fixture("fb_embed_pfbid_natgeo.html.gz"))
        assertEquals("1472528030911289", e.postId)
    }

    @Test fun ogImageWithoutCtp() {
        val og = FacebookParser.ogImage(fixture("fb_page_single_natgeo.html.gz"))!!
        assertTrue(og.contains("ctp=p600x600"))
        val o = FacebookParser.removeCtp(og)
        assertFalse(o.contains("ctp="))
        assertTrue(o.contains("cstp=mx2048x1362"))
        assertTrue(o.contains("stp=dst-jpg_tt6"))
        assertEquals("https://x/a.jpg?stp=1&b=2", FacebookParser.removeCtp("https://x/a.jpg?stp=1&ctp=p600x600&b=2"))
    }

    // ---------------- 整體流程（fixture 當來源） ----------------

    private class FixtureSource(
        val pages: Map<String, String>,
        val redirects: Map<String, FbRedirectResult> = emptyMap(),
    ) : FacebookSource {
        val fetched = ArrayList<String>()
        override fun followRedirects(url: String, maxRedirects: Int) = redirects[url] ?: FbRedirectResult(url, 0, false)
        override fun fetchPage(url: String): String { fetched.add(url); return pages[url] ?: throw java.io.IOException("no fixture for $url") }
    }

    private fun embed(href: String) = FacebookParser.embedUrl(FacebookLink(href, FbKind.POST, null))

    @Test fun loadSinglePhotoUsesOriginalOgImage() {
        val src = FixtureSource(mapOf(
            embed("https://www.facebook.com/natgeo/posts/1507018487462243/") to fixture("fb_embed_single_natgeo.html.gz"),
            "https://www.facebook.com/100044623170418/posts/1507018487462243/" to fixture("fb_page_single_natgeo.html.gz"),
        ))
        val r = FacebookLoader.load(FacebookParser.parseLink("https://www.facebook.com/natgeo/posts/1507018487462243/")!!, src)
        assertNull(r.failure)
        assertEquals(1, r.media.size)
        assertEquals("fb_1507018487462243", r.filePrefix)
        assertFalse(r.media[0].originalUrl.contains("ctp="))
    }

    @Test fun loadMultiPhotoReplacesFirstWithOriginal() {
        val src = FixtureSource(mapOf(
            embed("https://www.facebook.com/SanooMobile/posts/1441260238013005/") to fixture("fb_embed_multi5_sanoo.html.gz"),
            "https://www.facebook.com/100063871279811/posts/1441260238013005/" to fixture("fb_page_multi5_sanoo.html.gz"),
        ))
        val r = FacebookLoader.load(FacebookParser.parseLink("https://www.facebook.com/SanooMobile/posts/1441260238013005/")!!, src)
        assertEquals(5, r.media.size)
        assertFalse(r.media[0].originalUrl.contains("ctp="))
        assertTrue(r.media[0].originalUrl.contains("cstp="))
        assertTrue(r.media[1].originalUrl.contains("p960x960"))
        assertEquals("fb_1441260238013005", r.filePrefix)
        assertEquals(0, r.moreCount)
    }

    @Test fun loadSevenPhotoPostNotesRemaining() {
        val src = FixtureSource(mapOf(
            embed("https://www.facebook.com/61597486700923/posts/122093211663582890/") to fixture("fb_embed_multi7_david.html.gz"),
            "https://www.facebook.com/61597486700923/posts/122093211663582890/" to fixture("fb_page_multi7_david.html.gz"),
        ))
        val r = FacebookLoader.load(FacebookParser.parseLink("https://www.facebook.com/61597486700923/posts/122093211663582890/")!!, src)
        assertEquals(5, r.media.size)
        assertEquals(2, r.moreCount)
        assertFalse(r.media[0].originalUrl.contains("ctp="))
    }

    @Test fun loadVideoUsesVideoId() {
        val src = FixtureSource(mapOf(
            embed("https://www.facebook.com/reel/1056346190744779/") to fixture("fb_embed_reel_nasa.html.gz"),
        ))
        val r = FacebookLoader.load(FacebookParser.parseLink("https://www.facebook.com/reel/1056346190744779/")!!, src)
        assertNull(r.failure)
        assertEquals(1, r.media.size)
        assertTrue(r.media[0].isVideo)
        assertEquals("fb_1056346190744779", r.filePrefix)
        // 影片不會去讀貼文頁
        assertEquals(1, src.fetched.size)
    }

    @Test fun loadCopyrightAndUnavailable() {
        val c = FixtureSource(mapOf(embed("https://www.facebook.com/reel/1615766389592808/") to fixture("fb_embed_copyright_reel.html.gz")))
        assertEquals(FbFailure.COPYRIGHT, FacebookLoader.load(FacebookParser.parseLink("https://www.facebook.com/reel/1615766389592808/")!!, c).failure)
        val u = FixtureSource(mapOf(embed("https://www.facebook.com/natgeo/posts/1507018487462243/") to fixture("fb_embed_unavailable_slug.html.gz")))
        assertEquals(FbFailure.UNAVAILABLE, FacebookLoader.load(FacebookParser.parseLink("https://www.facebook.com/natgeo/posts/1507018487462243/")!!, u).failure)
    }

    @Test fun loadShareLinkFollowsRedirect() {
        val share = "https://www.facebook.com/share/p/1E8RhjH7dD/"
        val src = FixtureSource(
            mapOf(
                embed("https://www.facebook.com/natgeo/posts/pfbid02PmxB8zaTQUsm4yQHQv9nzWYTeCSdzc4M8QvALpwmG5jgZrbfBrZcACa9QWcjabbbl/") to fixture("fb_embed_pfbid_natgeo.html.gz"),
                "https://www.facebook.com/100044623170418/posts/1472528030911289/" to fixture("fb_page_single_natgeo.html.gz"),
            ),
            mapOf(share to FbRedirectResult("https://www.facebook.com/natgeo/posts/pfbid02PmxB8zaTQUsm4yQHQv9nzWYTeCSdzc4M8QvALpwmG5jgZrbfBrZcACa9QWcjabbbl?rdid=x", 1, false)),
        )
        val r = FacebookLoader.load(FacebookParser.parseLink(share)!!, src)
        assertNull(r.failure)
        assertEquals(1, r.media.size)
        // pfbid → embed 內的數字貼文 ID
        assertEquals("fb_1472528030911289", r.filePrefix)
    }

    @Test fun loadShareLinkToLoginWall() {
        val share = "https://www.facebook.com/share/v/1G8q5xfaey/"
        val src = FixtureSource(emptyMap(), mapOf(share to FbRedirectResult("https://www.facebook.com/login/?next=https%3A%2F%2Fwww.facebook.com%2Fstory.php", 2, true)))
        assertEquals(FbFailure.LOGIN_WALL, FacebookLoader.load(FacebookParser.parseLink(share)!!, src).failure)
        val w = "https://fb.watch/7zK5NDl3Dw/"
        val src2 = FixtureSource(emptyMap(), mapOf(w to FbRedirectResult("https://www.fb.watch/login/?next=x", 6, true)))
        assertEquals(FbFailure.LOGIN_WALL, FacebookLoader.load(FacebookParser.parseLink(w)!!, src2).failure)
    }

    @Test fun loadPhotoLinkUsesParentPost() {
        val photo = "https://www.facebook.com/photo.php?fbid=1638200237675346"
        val src = FixtureSource(mapOf(
            embed(photo) to fixture("fb_embed_photo_nasa.html.gz"),
            "https://www.facebook.com/100044561550831/posts/1638200251008678/" to fixture("fb_page_nasa_pfbid.html.gz"),
        ))
        val r = FacebookLoader.load(FacebookParser.parseLink(photo)!!, src)
        assertNull(r.failure)
        assertEquals(1, r.media.size)
        assertEquals("fb_1638200251008678", r.filePrefix)
        assertFalse(r.media[0].originalUrl.contains("ctp="))
    }
}

/** 轉址跟隨（本機伺服器模擬 FB 分享短連結與 fb.watch 的登入轉址迴圈）。 */
class FacebookRedirectTest {
    @Test fun shareRedirectToPost() {
        val srv = TinyHttpServer(mapOf("/natgeo/posts/123456/" to ("text/html" to "ok".toByteArray())))
        try {
            srv.redirects["/share/p/abc/"] = "/natgeo/posts/123456/?rdid=x"
            val r = YouTubeClient.followFacebookRedirects(srv.url("/share/p/abc/"), 5)
            assertFalse(r.loginWall)
            assertEquals(1, r.redirects)
            assertTrue(r.finalUrl.endsWith("/natgeo/posts/123456/?rdid=x"))
        } finally { srv.stop() }
    }

    @Test fun shareRedirectToLogin() {
        val srv = TinyHttpServer(mapOf("/login/" to ("text/html" to "login".toByteArray())))
        try {
            srv.redirects["/share/v/abc/"] = "/story.php?story_fbid=1&id=2"
            srv.redirects["/story.php"] = "/login/?next=story"
            val r = YouTubeClient.followFacebookRedirects(srv.url("/share/v/abc/"), 5)
            assertTrue(r.loginWall)
            assertEquals(2, r.redirects)
        } finally { srv.stop() }
    }

    @Test fun fbWatchLoopIsCapped() {
        val srv = TinyHttpServer(emptyMap())
        try {
            srv.redirects["/7zK5NDl3Dw/"] = "/login/?next=a"
            srv.redirects["/login/"] = "/login/?next=b"
            val r = YouTubeClient.followFacebookRedirects(srv.url("/7zK5NDl3Dw/"), 5)
            assertTrue(r.loginWall)
            // 第一個轉址就到登入頁，不必跑到上限
            assertEquals(1, r.redirects)
            assertTrue((srv.hits["/login/"] ?: 0) <= 1)
        } finally { srv.stop() }
    }

    @Test fun nonLoginLoopHitsCap() {
        val srv = TinyHttpServer(emptyMap())
        try {
            srv.redirects["/a/"] = "/b/"
            srv.redirects["/b/"] = "/a/"
            val r = YouTubeClient.followFacebookRedirects(srv.url("/a/"), 5)
            assertTrue(r.loginWall)
            assertEquals(6, r.redirects)
        } finally { srv.stop() }
    }
}
