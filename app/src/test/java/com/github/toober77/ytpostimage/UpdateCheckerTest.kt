package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.9.0：版本比較、GitHub latest release JSON 解析、24 小時節流。 */
class UpdateCheckerTest {
    @Test fun comparesNumericVersions() {
        assertTrue(UpdateChecker.compare("1.10.0", "1.9.0") > 0)
        assertTrue(UpdateChecker.compare("1.9.0", "1.10.0") < 0)
        assertEquals(0, UpdateChecker.compare("1.9.0", "1.9.0"))
        assertTrue(UpdateChecker.compare("2.0.0", "1.99.99") > 0)
        assertTrue(UpdateChecker.compare("1.9.1", "1.9.0") > 0)
        assertEquals(0, UpdateChecker.compare("1.9", "1.9.0"))
    }

    @Test fun stripsLeadingV() {
        assertEquals(0, UpdateChecker.compare("v1.9.0", "1.9.0"))
        assertEquals(0, UpdateChecker.compare("V1.9.0", "v1.9.0"))
        assertTrue(UpdateChecker.isNewer("v1.10.0", "1.9.0"))
        assertFalse(UpdateChecker.isNewer("v1.9.0", "1.9.0"))
        assertFalse(UpdateChecker.isNewer("v1.8.0", "1.9.0"))
    }

    @Test fun unparsableVersionsAreNotNewer() {
        assertNull(UpdateChecker.parseVersion("abc"))
        assertNull(UpdateChecker.parseVersion(""))
        assertFalse(UpdateChecker.isNewer("latest", "1.9.0"))
        assertFalse(UpdateChecker.isNewer(null, "1.9.0"))
    }

    private fun release(assets: String, tag: String = "v1.10.0") = """
        {"tag_name":"$tag","name":"YTPostImage $tag","body":"說明","assets":[$assets]}
    """.trimIndent()

    @Test fun parsesReleaseAndPicksApkAsset() {
        val json = release("""
            {"name":"notes.txt","browser_download_url":"https://github.com/x/notes.txt","size":10},
            {"name":"YTPostImage-v1.10.0.apk","browser_download_url":"https://github.com/toober77/YTPostImage/releases/download/v1.10.0/YTPostImage-v1.10.0.apk","size":293541}
        """)
        val r = UpdateChecker.parseRelease(json)!!
        assertEquals("v1.10.0", r.tag)
        assertEquals("v1.10.0", r.display)
        assertEquals("https://github.com/toober77/YTPostImage/releases/download/v1.10.0/YTPostImage-v1.10.0.apk", r.apkUrl)
        assertEquals(293541L, r.apkSize)
        assertEquals("說明", r.body)
    }

    @Test fun missingApkAssetGivesNullUrl() {
        val r = UpdateChecker.parseRelease(release("""{"name":"src.zip","browser_download_url":"https://github.com/x/src.zip","size":1}"""))!!
        assertEquals("v1.10.0", r.tag)
        assertNull(r.apkUrl)
        val empty = UpdateChecker.parseRelease(release(""))!!
        assertNull(empty.apkUrl)
    }

    @Test fun malformedJsonReturnsNull() {
        assertNull(UpdateChecker.parseRelease("{not json"))
        assertNull(UpdateChecker.parseRelease(""))
        assertNull(UpdateChecker.parseRelease("[]"))
        assertNull(UpdateChecker.parseRelease("""{"message":"API rate limit exceeded"}"""))
        assertNull(UpdateChecker.parseRelease("""{"tag_name":"nightly","assets":[]}"""))
    }

    @Test fun throttleIs24Hours() {
        val day = UpdateChecker.DAY_MS
        val now = 1_800_000_000_000L
        assertTrue(UpdateChecker.shouldAutoCheck(0L, now))
        assertFalse(UpdateChecker.shouldAutoCheck(now - day + 1, now))
        assertFalse(UpdateChecker.shouldAutoCheck(now - 60_000, now))
        assertTrue(UpdateChecker.shouldAutoCheck(now - day, now))
        assertTrue(UpdateChecker.shouldAutoCheck(now - 3 * day, now))
        assertTrue("clock went backwards", UpdateChecker.shouldAutoCheck(now + day, now))
    }

    @Test fun apkFileNameIsSafe() {
        assertEquals("YTPostImage-v1.10.0.apk", UpdateChecker.apkFileName("v1.10.0"))
        assertEquals("YTPostImage-v1.10.0.apk", UpdateChecker.apkFileName("1.10.0"))
        assertFalse(UpdateChecker.apkFileName("../x").contains("/"))
    }
}
