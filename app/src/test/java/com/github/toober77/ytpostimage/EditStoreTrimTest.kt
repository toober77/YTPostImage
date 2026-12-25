package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** v1.8.0：EditStore 的影片裁切設定儲存／還原／重設，以及影片快取。 */
class EditStoreTrimTest {
    @Before fun reset() { EditStore.clear() }

    @Test fun saveRestoreAndResetTrim() {
        val id = "ig_v1"
        assertNull(EditStore.getTrim(id))
        EditStore.setTrim(id, TrimSpec(2_000_000, 8_000_000, 12_000_000, "/tmp/x.mp4"))
        val t = EditStore.getTrim(id)!!
        assertEquals(2_000_000L, t.startUs)
        assertEquals(8_000_000L, t.endUs)
        assertEquals(12_000_000L, t.durationUs)
        assertEquals("/tmp/x.mp4", t.cachePath)
        assertTrue(EditStore.hasTrim(id))
        // 重設（完整範圍）→ 清除裁切
        EditStore.setTrim(id, TrimSpec(0, 12_000_000, 12_000_000))
        assertNull(EditStore.getTrim(id))
        assertFalse(EditStore.hasTrim(id))
        EditStore.setTrim(id, TrimSpec(1, 2, 3))
        EditStore.setTrim(id, null)
        assertNull(EditStore.getTrim(id))
    }

    @Test fun trimsArePerVideo() {
        EditStore.setTrim("a", TrimSpec(1_000_000, 5_000_000, 9_000_000))
        EditStore.setTrim("b", TrimSpec(0, 3_000_000, 9_000_000))
        assertEquals(1_000_000L, EditStore.getTrim("a")!!.startUs)
        assertEquals(3_000_000L, EditStore.getTrim("b")!!.endUs)
    }

    @Test fun videoCacheReuseAndCleanupOnNewPost() {
        val f = File.createTempFile("vid", ".mp4").apply { writeBytes(ByteArray(100)) }
        EditStore.setCachedVideo("v", f)
        EditStore.setTrim("v", TrimSpec(1_000_000, 2_000_000, 3_000_000, f.absolutePath))
        assertEquals(f, EditStore.cachedVideo("v"))
        // 載入新貼文
        EditStore.clear()
        assertNull(EditStore.cachedVideo("v"))
        assertNull(EditStore.getTrim("v"))
        assertFalse("cache file deleted", f.exists())
    }

    @Test fun emptyCacheFileIsNotReused() {
        val f = File.createTempFile("vid", ".mp4")
        EditStore.setCachedVideo("v", f)
        assertNull(EditStore.cachedVideo("v"))
        f.delete()
    }
}
