package com.github.toober77.ytpostimage

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 純 Kotlin 的 MP4 檔頭解析：從檔案開頭（moov 在前的 progressive mp4）讀出影片軌的顯示尺寸。
 * 尺寸取 `tkhd` 的 width/height（16.16 定點數）；若為 0 則改用 `stsd` 內 visual sample entry 的 width/height。
 * 若 `tkhd` 的轉換矩陣表示旋轉 90°／270°，寬高互換（得到實際顯示的尺寸）。
 */
object Mp4Info {
    data class VideoSize(val width: Int, val height: Int, val rotated: Boolean)

    private class Box(val type: String, val start: Int, val headerSize: Int, val size: Long) {
        val contentStart get() = start + headerSize
        val end get() = start + size
    }

    private fun u32(d: ByteArray, o: Int): Long =
        ((d[o].toLong() and 0xFF) shl 24) or ((d[o + 1].toLong() and 0xFF) shl 16) or
            ((d[o + 2].toLong() and 0xFF) shl 8) or (d[o + 3].toLong() and 0xFF)

    private fun u64(d: ByteArray, o: Int): Long = (u32(d, o) shl 32) or u32(d, o + 4)
    private fun u16(d: ByteArray, o: Int): Int = ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)
    private fun i32(d: ByteArray, o: Int): Int = u32(d, o).toInt()

    /** 列出 [start, end) 之間的同層 box；資料不完整時停在最後一個完整的 box。 */
    private fun boxes(d: ByteArray, start: Int, end: Int): List<Box> {
        val out = ArrayList<Box>()
        var o = start
        val limit = minOf(end, d.size)
        while (o + 8 <= limit) {
            var size = u32(d, o)
            var hdr = 8
            if (size == 1L) {
                if (o + 16 > limit) break
                size = u64(d, o + 8); hdr = 16
            } else if (size == 0L) {
                size = (limit - o).toLong()
            }
            if (size < hdr) break
            val type = String(d, o + 4, 4, Charsets.ISO_8859_1)
            out.add(Box(type, o, hdr, size))
            o += size.toInt()
        }
        return out
    }

    private fun children(d: ByteArray, b: Box) = boxes(d, b.contentStart, minOf(b.end, d.size.toLong()).toInt())

    /** 解析影片尺寸；找不到（例如 moov 不在已讀取的範圍內）回傳 null。 */
    fun parseVideoSize(d: ByteArray): VideoSize? {
        val moov = boxes(d, 0, d.size).firstOrNull { it.type == "moov" } ?: return null
        for (trak in children(d, moov).filter { it.type == "trak" }) {
            val kids = children(d, trak)
            val tkhd = kids.firstOrNull { it.type == "tkhd" } ?: continue
            val mdia = kids.firstOrNull { it.type == "mdia" } ?: continue
            val mdiaKids = children(d, mdia)
            val hdlr = mdiaKids.firstOrNull { it.type == "hdlr" } ?: continue
            // hdlr：FullBox(4) + pre_defined(4) + handler_type(4)
            val hOff = hdlr.contentStart + 8
            if (hOff + 4 > d.size) continue
            if (String(d, hOff, 4, Charsets.ISO_8859_1) != "vide") continue

            val t = tkhdInfo(d, tkhd)
            var w = t?.first ?: 0.0
            var h = t?.second ?: 0.0
            if (w <= 0 || h <= 0) {
                val stsd = stsdSize(d, mdiaKids)
                if (stsd != null) { w = stsd.first.toDouble(); h = stsd.second.toDouble() }
            }
            if (w <= 0 || h <= 0) continue
            val rotated = t?.third ?: false
            val wi = w.roundToInt(); val hi = h.roundToInt()
            return if (rotated) VideoSize(hi, wi, true) else VideoSize(wi, hi, false)
        }
        return null
    }

    /** 回傳 (width, height, 是否旋轉 90°/270°)。 */
    private fun tkhdInfo(d: ByteArray, tkhd: Box): Triple<Double, Double, Boolean>? {
        val c = tkhd.contentStart
        if (c + 4 > d.size) return null
        val version = d[c].toInt() and 0xFF
        // FullBox(4) 之後：v0: creation4 mod4 track4 reserved4 duration4；v1: 8 8 4 4 8（多 12）
        // 再接 reserved(8) + layer(2) alternate_group(2) volume(2) reserved(2) = 16 → 矩陣在 +4+20+16
        val m = c + 4 + 36 + (if (version == 1) 12 else 0)
        if (m + 44 > d.size) return null
        val a = i32(d, m) / 65536.0
        val b = i32(d, m + 4) / 65536.0
        val cc = i32(d, m + 12) / 65536.0
        val dd = i32(d, m + 16) / 65536.0
        val w = u32(d, m + 36) / 65536.0
        val h = u32(d, m + 40) / 65536.0
        val rotated = abs(a) < 0.01 && abs(dd) < 0.01 && (abs(b) > 0.99 || abs(cc) > 0.99)
        return Triple(w, h, rotated)
    }

    /** stsd 第一個 visual sample entry 的 width/height（uint16）。 */
    private fun stsdSize(d: ByteArray, mdiaKids: List<Box>): Pair<Int, Int>? {
        val minf = mdiaKids.firstOrNull { it.type == "minf" } ?: return null
        val stbl = children(d, minf).firstOrNull { it.type == "stbl" } ?: return null
        val stsd = children(d, stbl).firstOrNull { it.type == "stsd" } ?: return null
        // stsd：FullBox(4) + entry_count(4) + SampleEntry
        val se = stsd.contentStart + 8
        if (se + 36 > d.size) return null
        // VisualSampleEntry：SampleEntry(8 + 6 reserved + 2 dri) + 2 pre + 2 reserved + 12 pre_defined + 2 width + 2 height
        val p = se + 8 + 6 + 2 + 2 + 2 + 12
        if (p + 4 > d.size) return null
        return u16(d, p) to u16(d, p + 2)
    }

    private val STANDARD = intArrayOf(144, 240, 270, 360, 480, 540, 576, 720, 1080, 1440, 2160)

    /**
     * 預覽徽章文字：短邊 + "p"。短邊與常見解析度相差 ≤ 4 px 時改用常見值（718 → 720p），否則照實顯示（608 → 608p）。
     * 尺寸不明回傳 null（不顯示徽章）。
     */
    fun badgeLabel(size: VideoSize?): String? {
        if (size == null || size.width <= 0 || size.height <= 0) return null
        val short = minOf(size.width, size.height)
        val std = STANDARD.minByOrNull { abs(it - short) }!!
        val v = if (abs(std - short) <= 4) std else short
        return "${v}p"
    }
}
