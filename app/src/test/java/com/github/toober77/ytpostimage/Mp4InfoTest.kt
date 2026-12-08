package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

class Mp4InfoTest {
    private fun fixture(name: String): ByteArray =
        GZIPInputStream(javaClass.classLoader!!.getResourceAsStream(name)!!).use { it.readBytes() }

    @Test fun threadsVideo720x1280() {
        val s = Mp4Info.parseVideoSize(fixture("mp4_threads_720x1280.bin.gz"))!!
        assertEquals(720, s.width); assertEquals(1280, s.height)
        assertEquals("720p", Mp4Info.badgeLabel(s))
    }

    @Test fun ig718RoundsTo720p() {
        val s = Mp4Info.parseVideoSize(fixture("mp4_ig_718x1276.bin.gz"))!!
        assertEquals(718, s.width); assertEquals(1276, s.height)
        assertEquals("720p", Mp4Info.badgeLabel(s))
    }

    @Test fun ig608Stays608p() {
        val s = Mp4Info.parseVideoSize(fixture("mp4_ig_608x1080.bin.gz"))!!
        assertEquals(608, s.width)
        assertEquals("608p", Mp4Info.badgeLabel(s))
    }

    @Test fun rotatedSwapsDimensions() {
        val a = Mp4Info.parseVideoSize(fixture("mp4_rot90_640x360.bin.gz"))!!
        assertTrue(a.rotated)
        assertEquals(360, a.width); assertEquals(640, a.height)
        assertEquals("360p", Mp4Info.badgeLabel(a))
        val b = Mp4Info.parseVideoSize(fixture("mp4_rot270_640x360.bin.gz"))!!
        assertTrue(b.rotated)
        assertEquals(360, b.width); assertEquals(640, b.height)
    }

    @Test fun truncatedOrGarbageIsUnknown() {
        assertNull(Mp4Info.parseVideoSize(ByteArray(0)))
        assertNull(Mp4Info.parseVideoSize("not an mp4 file at all".toByteArray()))
        val d = fixture("mp4_threads_720x1280.bin.gz")
        // 只拿到 ftyp + 一點點 moov：不能誤判
        assertNull(Mp4Info.parseVideoSize(d.copyOf(200)))
        assertNull(Mp4Info.badgeLabel(null))
    }

    @Test fun labels() {
        fun l(w: Int, h: Int) = Mp4Info.badgeLabel(Mp4Info.VideoSize(w, h, false))
        assertEquals("720p", l(1280, 720))
        assertEquals("720p", l(720, 1280))
        assertEquals("360p", l(360, 450))
        assertEquals("720p", l(718, 1276))
        assertEquals("608p", l(608, 1080))
        assertEquals("1080p", l(1080, 1920))
        assertEquals("540p", l(540, 960))
        assertEquals("480p", l(854, 480))
        assertFalse(l(0, 0) != null)
    }
}
