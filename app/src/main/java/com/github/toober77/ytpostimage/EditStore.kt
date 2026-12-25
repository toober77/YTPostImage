package com.github.toober77.ytpostimage

/** 行程內共用：每張圖的編輯狀態，以及已下載的原圖位元組（避免編輯／儲存時重複下載）。 */
object EditStore {
    private val images = HashMap<String, PostImage>()
    private val edits = HashMap<String, EditState>()
    private val editedThumbs = HashMap<String, android.graphics.Bitmap>()
    private val originals = object : LinkedHashMap<String, DownloadedImage>(8, 0.75f, true) {}
    private var originalBytes = 0L
    private const val MAX_CACHE = 96L * 1024 * 1024

    // ---- 影片裁切（v1.8.0）----
    private val trims = HashMap<String, TrimSpec>()
    /** 已下載到 App 快取的影片檔（影片 id → 檔案）。 */
    private val videoFiles = HashMap<String, java.io.File>()

    @Synchronized fun getTrim(id: String): TrimSpec? = trims[id]
    @Synchronized fun setTrim(id: String, t: TrimSpec?) { if (t == null || !t.isTrimmed) trims.remove(id) else trims[id] = t }
    @Synchronized fun hasTrim(id: String) = trims.containsKey(id)

    /** 已快取且存在的影片檔；沒有回傳 null。 */
    @Synchronized fun cachedVideo(id: String): java.io.File? = videoFiles[id]?.takeIf { it.isFile && it.length() > 0 }
    @Synchronized fun setCachedVideo(id: String, f: java.io.File) { videoFiles[id] = f }

    /** 目前記錄的影片快取檔路徑（含裁切設定記住的路徑）；啟動清理用來判斷哪些檔案還在使用。 */
    @Synchronized fun cachedVideoPaths(): Set<String> {
        val s = HashSet<String>()
        videoFiles.values.forEach { s.add(it.absolutePath) }
        trims.values.forEach { t -> t.cachePath?.let { s.add(it) } }
        return s
    }

    /** 刪除所有影片快取檔（載入新貼文時呼叫）。 */
    @Synchronized fun clearVideoCache() {
        videoFiles.values.forEach { try { it.delete() } catch (_: Throwable) {} }
        videoFiles.clear()
        trims.clear()
    }

    /** 目前顯示的圖片（編輯器用 id 取回完整資訊，IG 圖片需要簽章網址）。 */
    @Synchronized fun registerImages(list: List<PostImage>) { images.clear(); list.forEach { images[it.id] = it } }
    @Synchronized fun image(id: String): PostImage? = images[id]

    @Synchronized fun getEdit(id: String): EditState? = edits[id]
    /** 設定（或清除）編輯狀態；[thumb] 是套用編輯後的縮圖預覽（用降採樣預覽圖產生）。 */
    @Synchronized fun setEdit(id: String, st: EditState?, thumb: android.graphics.Bitmap? = null) {
        if (st == null) {
            edits.remove(id)
            editedThumbs.remove(id)
        } else {
            edits[id] = st
            if (thumb != null) editedThumbs[id] = thumb else editedThumbs.remove(id)
        }
    }
    @Synchronized fun getEditedThumb(id: String): android.graphics.Bitmap? = editedThumbs[id]
    @Synchronized fun hasEdit(id: String) = edits.containsKey(id)

    @Synchronized fun clear() {
        edits.clear()
        editedThumbs.clear()
        images.clear()
        originals.clear()
        originalBytes = 0
        clearVideoCache()
    }

    @Synchronized private fun cached(id: String) = originals[id]

    @Synchronized private fun put(id: String, d: DownloadedImage) {
        if (d.bytes.size > MAX_CACHE) return
        originals.put(id, d)?.let { originalBytes -= it.bytes.size }
        originalBytes += d.bytes.size
        val it = originals.entries.iterator()
        while (originalBytes > MAX_CACHE && it.hasNext()) {
            val e = it.next()
            if (e.key == id) continue
            originalBytes -= e.value.bytes.size
            it.remove()
        }
    }

    /** 測試用：直接放入原圖快取（不經網路）。 */
    internal fun seedOriginal(id: String, d: DownloadedImage) = put(id, d)

    /** 只取快取中的原圖（沒有回傳 null），不下載（v1.7.0 背景儲存用）。 */
    fun cachedOriginal(id: String): DownloadedImage? = cached(id)

    /** 把下載好的原圖放進快取（v1.7.0）。 */
    fun cacheOriginal(id: String, d: DownloadedImage) = put(id, d)

    /** 取得原圖（`=d`）：先看快取，沒有才下載。 */
    fun original(img: PostImage, cache: Boolean = true): DownloadedImage {
        cached(img.id)?.let { return it }
        val d = YouTubeClient.downloadImage(img)
        if (cache) put(img.id, d)
        return d
    }
}
