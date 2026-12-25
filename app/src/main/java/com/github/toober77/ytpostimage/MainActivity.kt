package com.github.toober77.ytpostimage

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(4)
    private val thumbCache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private lateinit var input: EditText
    private lateinit var goBtn: Button
    private lateinit var status: TextView
    private lateinit var scroll: ScrollView
    private lateinit var colLeft: LinearLayout
    private lateinit var colRight: LinearLayout
    private lateinit var selectBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var bottomBar: View

    /** 存檔檔名前綴：YouTube＝貼文 ID，IG＝ig_<shortcode>。 */
    private var filePrefix: String? = null
    private var images: List<PostImage> = emptyList()
    private var selected = BooleanArray(0)
    private var cells: List<Cell> = emptyList()
    /** 上次儲存失敗、尚未成功的圖片索引（用來顯示「重試失敗的 N 張」）。 */
    private var failedIdx: Set<Int> = emptySet()
    private var busy = false
    private var pendingSave = false
    private var fromShare = false
    // ---- 檢查更新（v1.9.0）----
    private var updateUi: UpdateUi? = null
    private lateinit var updateDot: View
    @Volatile private var autoCheckStarted = false

    // v1.7.0：背景儲存
    private var activeJobId = -1L
    private var activeJobPrefix: String? = null
    private var progressDialog: android.app.Dialog? = null
    private var dlgFile: TextView? = null
    private var dlgBytes: TextView? = null
    private var dlgBar: android.widget.ProgressBar? = null
    private var dlgCancel: Button? = null
    private var pendingNotifSave = false
    private val saveListener = SaveState.Listener { st -> onSaveState(st) }
    /** 影片解析度徽章文字（影片網址 → 「720p」）；背景讀 MP4 檔頭後更新。 */
    private val videoLabels = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** 每次顯示新貼文 +1，避免舊貼文的解析度結果套到新貼文。 */
    private var loadGen = 0

    private companion object {
        const val COL_BG = 0xFF121212.toInt()
        const val COL_TEXT = 0xFFE6E6E6.toInt()
        const val COL_SUB = 0xFFAAAAAA.toInt()
        const val COL_ERR = 0xFFFF8A80.toInt()
        const val REQ_EDIT = 7
        const val GAP_DP = 4
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBarInsets.enableEdgeToEdge(this)
        buildUi()
        handleIntent(intent)
        setupUpdates(savedInstanceState)
        SaveState.addListener(saveListener)
        if (intent?.getBooleanExtra(SaveNotifications.EXTRA_SHOW_RESULT, false) == true) showPersistedResult()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        if (intent.getBooleanExtra(SaveNotifications.EXTRA_SHOW_RESULT, false)) showPersistedResult()
    }

    override fun onDestroy() {
        super.onDestroy()
        SaveState.removeListener(saveListener)
        dismissProgressDialog()
        io.shutdownNow()
        framePool.shutdownNow()
        updateUi?.shutdown()
    }

    override fun onResume() {
        super.onResume()
        // 從編輯器回來：更新縮圖（編輯後的樣子）與徽章
        if (cells.isNotEmpty()) { cells.forEach { it.bind() }; scheduleRelayout() }
        SaveState.mainVisible = true
        SaveNotifications.cancelResult(this)
        updateUi?.onResume()
        // 轉螢幕、退到背景再回來：重新接上進度對話框或補處理結果
        onSaveState(SaveState.state)
    }

    override fun onPause() {
        super.onPause()
        SaveState.mainVisible = false
        // 對話框不跨畫面保留；回來時 onResume 會重新顯示
        dismissProgressDialog()
    }

    // ---------------- UI ----------------

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        // edge-to-edge：系統列＋缺口＋鍵盤（輸入框在上方；鍵盤打開時底部按鈕仍要在鍵盤上方）
        SystemBarInsets.pad(root, includeIme = true)
        // 上列：左邊（輸入框＋提示），右邊（貼上並抓圖）
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        input = EditText(this).apply {
            hint = getString(R.string.input_hint)
            setHintTextColor(COL_SUB)
            setTextColor(COL_TEXT)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
            textSize = 14f
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    startFetch(text.toString())
                    true
                } else false
            }
        }
        left.addView(input, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply {
            textSize = 13f
            maxLines = 4
            setTextColor(COL_SUB)
            setPadding(dp(4), 0, dp(4), dp(2))
            text = getString(R.string.hint_idle)
        }
        left.addView(status, LinearLayout.LayoutParams(-1, -2))
        top.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        goBtn = Button(this).apply {
            text = getString(R.string.paste_and_fetch)
            textSize = 14f
            minHeight = 0; minimumHeight = dp(44)
            minWidth = 0; minimumWidth = dp(72)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { pasteAndFetch() }
        }
        top.addView(goBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        // v1.9.0：右上角低調的「檢查更新」按鈕，有新版時顯示小紅點
        val upd = FrameLayout(this).apply {
            contentDescription = getString(R.string.update_button)
            isClickable = true
            isFocusable = true
            tag = "update_button"
            setOnClickListener { updateUi?.showDialog() }
        }
        upd.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_update)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        updateDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF1744.toInt()); setStroke(dp(1), COL_BG) }
            visibility = View.GONE
            tag = "update_dot"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        upd.addView(updateDot, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP or Gravity.END).apply { topMargin = dp(6); rightMargin = dp(6) })
        top.addView(upd, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(2) })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        // 兩欄瀑布流（各欄獨立堆疊，依高度分配）
        scroll = ScrollView(this).apply { isFillViewport = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(GAP_DP), 0, dp(GAP_DP)) }
        colLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        colRight = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cols.addView(colLeft, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(GAP_DP / 2) })
        cols.addView(colRight, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(GAP_DP / 2) })
        scroll.addView(cols, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        selectBtn = Button(this).apply { minHeight = 0; minimumHeight = dp(44); setOnClickListener { toggleAll() } }
        saveBtn = Button(this).apply { minHeight = 0; minimumHeight = dp(44); setOnClickListener { startSave() } }
        bar.addView(selectBtn, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(saveBtn, LinearLayout.LayoutParams(0, -2, 1.4f))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        bottomBar = bar
        setContentView(root)
    }

    private fun setStatus(msg: String, error: Boolean = false) {
        status.text = msg
        status.setTextColor(if (error) COL_ERR else COL_SUB)
    }

    private fun setBusy(b: Boolean) {
        busy = b
        goBtn.isEnabled = !b
        selectBtn.isEnabled = !b
        refreshBar()
    }

    private fun refreshBar() {
        val n = selected.count { it }
        val retry = failedIdx.isNotEmpty() && selected.indices.filter { selected[it] }.toSet() == failedIdx
        saveBtn.text = if (retry) getString(R.string.retry_n, n) else getString(R.string.save_n, n)
        saveBtn.isEnabled = !busy && n > 0
        selectBtn.text = getString(if (n == selected.size) R.string.select_none else R.string.select_all)
        bottomBar.visibility = if (images.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun toggle(pos: Int) {
        if (busy || pos !in selected.indices) return
        selected[pos] = !selected[pos]
        cells[pos].bind()
        refreshBar()
    }

    private fun toggleAll() {
        val all = selected.all { it }
        selected.fill(!all)
        cells.forEach { it.bind() }
        refreshBar()
    }

    // ---------------- 瀑布流縮圖 ----------------

    private fun rebuildCells() {
        colLeft.removeAllViews()
        colRight.removeAllViews()
        cells = images.indices.map { Cell(this, it) }
        cells.forEach { it.bind() }
        relayout()
        cells.forEach { it.loadThumb() }
    }

    private val relayoutRunnable = Runnable { relayout() }
    private fun scheduleRelayout() { ui.removeCallbacks(relayoutRunnable); ui.postDelayed(relayoutRunnable, 120) }

    /** 依各圖「高/寬」比，依序放進目前較矮的那一欄；圖片載入後比例改變會重新分配。 */
    private fun relayout() {
        colLeft.removeAllViews()
        colRight.removeAllViews()
        var hl = 0.0
        var hr = 0.0
        for (c in cells) {
            val lp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(GAP_DP) }
            if (hl <= hr) { colLeft.addView(c, lp); hl += c.aspect } else { colRight.addView(c, lp); hr += c.aspect }
        }
    }

    /** 目前該顯示的縮圖：有編輯結果就用編輯後的，否則是原圖縮圖。 */
    private fun bitmapFor(pos: Int): Bitmap? {
        val img = images[pos]
        if (img.isVideo) {
            if (img.hasCover) thumbCache.get(img.thumbUrl)?.let { return it }
            return img.videoUrl?.let { thumbCache.get(frameKey(it)) }
        }
        return EditStore.getEditedThumb(img.id) ?: thumbCache.get(img.thumbUrl)
    }

    /** 測試用：塞入縮圖快取（不經網路）。 */
    internal fun seedThumb(img: PostImage, bmp: Bitmap) { thumbCache.put(img.thumbUrl, bmp) }

    private inner class Cell(ctx: Context, val pos: Int) : FrameLayout(ctx) {
        /** 高 / 寬；圖片載入前先假設 4:3 直式。 */
        var aspect = 4.0 / 3
        val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF2A2A2A.toInt()) }
        val dim = View(ctx).apply { setBackgroundColor(0x99121212.toInt()) }
        val check = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()); setStroke(dp(2), Color.WHITE) }
        }
        val badge = TextView(ctx).apply {
            text = getString(R.string.badge_edited)
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(0xCCEF5350.toInt()) }
            visibility = View.GONE
        }
        val edit = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_edit)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = getString(R.string.edit)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC1E1E1E.toInt()); setStroke(dp(1), 0x55FFFFFF) }
            setOnClickListener { if (images.getOrNull(pos)?.isVideo == true) openTrimEditor(pos) else openEditor(pos) }
        }
        /**
         * 影片縮圖中央的播放按鈕（只有影片顯示）。可點：開啟 App 內預覽播放器，且不會切換選取。
         * 觸控範圍 64dp（圖示圓 52dp）。
         */
        val play = PlayBadge(ctx).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.play_video)
            setOnClickListener { openPlayer(pos) }
        }
        /** 影片解析度徽章（左下角，例如「720p」）；只在影片且已知解析度時顯示。 */
        val resBadge = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(0xCC000000.toInt()) }
            visibility = View.GONE
            tag = "video_res_badge"
        }

        init {
            addView(image, LayoutParams(-1, -1))
            addView(dim, LayoutParams(-1, -1))
            addView(check, LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            addView(badge, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            addView(edit, LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            addView(play, LayoutParams(dp(64), dp(64), Gravity.CENTER))
            addView(resBadge, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            setOnClickListener { toggle(pos) }
        }

        fun bind() {
            val on = selected.getOrElse(pos) { false }
            check.text = if (on) "✓" else ""
            (check.background as GradientDrawable).setColor(if (on) 0xFFD32F2F.toInt() else 0x99000000.toInt())
            dim.visibility = if (on) View.GONE else View.VISIBLE
            val video = images[pos].isVideo
            val trim = if (video) EditStore.getTrim(images[pos].id) else null
            if (trim != null) badge.text = getString(R.string.badge_trimmed, TrimMath.formatSeconds(trim.lengthUs))
            else badge.text = getString(R.string.badge_edited)
            badge.visibility = if ((!video && EditStore.hasEdit(images[pos].id)) || trim != null) View.VISIBLE else View.GONE
            // 影片左下角已有解析度徽章：已裁切徽章改放左上角，避免重疊
            (badge.layoutParams as LayoutParams).let { lp ->
                val g = if (video) Gravity.TOP or Gravity.START else Gravity.BOTTOM or Gravity.START
                if (lp.gravity != g) { lp.gravity = g; badge.layoutParams = lp }
            }
            // 影片：右下角也有編輯（裁切）鈕，中央保留播放圖示（v1.8.0）
            edit.visibility = View.VISIBLE
            edit.contentDescription = getString(R.string.edit)
            play.visibility = if (video) View.VISIBLE else View.GONE
            val label = if (video) images[pos].videoUrl?.let { videoLabels[it] } else null
            resBadge.text = label ?: ""
            resBadge.visibility = if (label != null) View.VISIBLE else View.GONE
            val bmp = bitmapFor(pos)
            if (bmp != null) {
                image.setImageBitmap(bmp)
                val a = bmp.height.toDouble() / bmp.width
                if (kotlin.math.abs(a - aspect) > 1e-3) { aspect = a; requestLayout() }
            }
        }

        fun loadThumb() {
            val img = images[pos]
            if (img.isVideo && !img.hasCover) { loadFirstFrame(img); return }
            val url = img.thumbUrl
            if (img.isVideo) { loadVideoCover(img, url); return }
            if (thumbCache.get(url) != null) { bind(); return }
            val targetW = resources.displayMetrics.widthPixels / 2
            io.execute {
                try {
                    val data = YouTubeClient.downloadBytes(url)
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, o)
                    var sample = 1
                    while (o.outWidth / (sample * 2) >= targetW) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                        ?: return@execute
                    thumbCache.put(url, bmp)
                    ui.post { if (!isDestroyed && cells.getOrNull(pos) === this) { bind(); scheduleRelayout() } }
                } catch (_: Throwable) {
                }
            }
        }

        /** IG 影片封面：下載失敗時改抓影片第一幀。 */
        private fun loadVideoCover(img: PostImage, url: String) {
            if (thumbCache.get(url) != null) { bind(); return }
            val targetW = resources.displayMetrics.widthPixels / 2
            io.execute {
                val bmp = try {
                    val data = YouTubeClient.downloadBytes(url)
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, o)
                    var sample = 1
                    while (o.outWidth / (sample * 2) >= targetW) sample *= 2
                    BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                } catch (_: Throwable) { null }
                if (bmp != null) {
                    thumbCache.put(url, bmp)
                    ui.post { if (!isDestroyed && cells.getOrNull(pos) === this) { bind(); scheduleRelayout() } }
                } else {
                    loadFirstFrame(img)
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = (w * aspect).toInt().coerceAtLeast(dp(80))
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }

    private fun showImages(imgs: List<PostImage>) {
        images = imgs
        loadGen++
        EditStore.registerImages(imgs)
        selected = BooleanArray(imgs.size) { true }
        failedIdx = emptySet()
        rebuildCells()
        refreshBar()
    }

    /** 測試用：不經網路直接顯示一組圖片。 */
    internal fun showImagesForTest(imgs: List<PostImage>, id: String) {
        filePrefix = id
        setStatus(foundText(imgs))
        showImages(imgs)
    }

    /** 測試用：設定狀態列文字。 */
    internal fun setStatusForTest(msg: String, error: Boolean = false) = setStatus(msg, error)
    /** 測試用：設定輸入框文字。 */
    internal fun setInputForTest(text: String) { input.setText(text) }

    /** 測試用：顯示一組項目並在背景讀影片解析度。 */
    internal fun showImagesAndProbeForTest(imgs: List<PostImage>, id: String) {
        showImagesForTest(imgs, id)
        probeVideoResolutions()
    }
    /** 測試用：直接設定某影片網址的解析度徽章文字。 */
    internal fun seedVideoLabel(videoUrl: String, label: String) { videoLabels[videoUrl] = label; cells.forEach { it.bind() } }

    /** 測試用：第 pos 格的影片解析度徽章文字；沒顯示回傳 null。 */
    internal fun videoBadgeForTest(pos: Int): String? =
        cells.getOrNull(pos)?.resBadge?.takeIf { it.visibility == View.VISIBLE }?.text?.toString()

    /** 測試用：第 pos 格的播放按鈕。 */
    internal fun playButtonForTest(pos: Int): View? = cells.getOrNull(pos)?.play
    /** 測試用：第 pos 格是否被勾選。 */
    internal fun isSelectedForTest(pos: Int) = selected.getOrElse(pos) { false }
    /** 測試用：第 pos 格目前顯示的縮圖。 */
    internal fun cellImageForTest(pos: Int): Bitmap? = bitmapFor(pos)
    /** 測試用：觸發第 pos 格載入縮圖。 */
    internal fun loadThumbForTest(pos: Int) { cells[pos].loadThumb() }

    internal fun cellAspectForTest(pos: Int) = cells[pos].aspect
    internal fun cellBitmapForTest(pos: Int): Bitmap? = bitmapFor(pos)

    // ---------------- 檢查更新（v1.9.0） ----------------

    private fun setupUpdates(saved: Bundle?) {
        val u = UpdateUi(this)
        updateUi = u
        u.onChanged = { refreshUpdateDot() }
        refreshUpdateDot()
        // 只在第一次建立時清理舊的更新 APK（轉螢幕重建不刪，避免刪掉等待安裝的檔案）
        if (saved == null && UpdateChecker.pendingApk(this) == null) { try { UpdateChecker.cleanStale(this, keep = null) } catch (_: Throwable) {} }
        // 從分享進入時不檢查更新；只有一般開啟主畫面才在背景靜默檢查（每天最多一次）
        val shared = intent?.action == Intent.ACTION_SEND || fromShare
        if (!shared && !autoCheckStarted && UpdateChecker.shouldAutoCheck(UpdateChecker.lastCheckMs(this), System.currentTimeMillis())) {
            autoCheckStarted = true
            io.execute {
                // 記錄嘗試時間：失敗也等 24 小時再試，避免一直重試
                UpdateChecker.setLastCheckMs(this, System.currentTimeMillis())
                val r = try { UpdateChecker.fetchLatest() } catch (_: Throwable) { null }
                if (r != null) UpdateChecker.cacheRelease(this, r)
                ui.post { if (!isDestroyed) refreshUpdateDot() }
            }
        }
    }

    private fun refreshUpdateDot() {
        if (!::updateDot.isInitialized) return
        updateDot.visibility = if (updateUi?.hasUpdate() == true) View.VISIBLE else View.GONE
    }

    internal fun updateDotVisibleForTest() = ::updateDot.isInitialized && updateDot.visibility == View.VISIBLE
    internal fun updateUiForTest() = updateUi

    // ---------------- 輸入來源 ----------------

    private fun handleIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            if (text != null) {
                fromShare = true
                val url = LinkParser.extractUrl(text) ?: text.trim()
                input.setText(url)
                startFetch(text)
            }
        }
    }

    /** 讀剪貼簿 → 填入輸入框 → 立刻抓圖；剪貼簿沒有貼文連結時改用輸入框現有內容。 */
    private fun pasteAndFetch() {
        if (busy) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!clip.isNullOrBlank() && LinkParser.parse(clip) != null) {
            input.setText(LinkParser.extractUrl(clip) ?: clip.trim())
            input.setSelection(input.text.length)
            startFetch(clip)
            return
        }
        val typed = input.text.toString()
        if (typed.isNotBlank()) {
            startFetch(typed)
        } else if (clip.isNullOrBlank()) {
            setStatus(getString(R.string.err_clipboard_empty), true)
        } else {
            setStatus(getString(R.string.err_invalid_link), true)
        }
    }

    // ---------------- 抓圖 ----------------

    private fun startFetch(raw: String) {
        if (busy) return
        val link = LinkParser.parse(raw)
        if (link == null) {
            setStatus(getString(R.string.err_invalid_link), true)
            return
        }
        input.setText(link.canonicalUrl)
        filePrefix = link.filePrefix
        EditStore.clear()
        showImages(emptyList())
        setBusy(true)
        setStatus(
            getString(
                when (link) {
                    is Link.Instagram -> R.string.fetching_ig
                    is Link.Threads -> R.string.fetching_threads
                    is Link.Facebook -> R.string.fetching_fb
                    else -> R.string.fetching
                }
            )
        )
        io.execute {
            // Pair<成功結果, 訊息>；成功時訊息（可為 null）附加在「找到 N 個」後面
            var note: String? = null
            var prefix: String? = link.filePrefix
            var shownUrl: String? = null
            // 解析後的平台（Threads 短連結會在這裡換成正式貼文）；錯誤訊息依平台決定
            var platform: Link = link
            var fbResult: Pair<List<PostImage>?, String?>? = null
            val result: Pair<List<PostImage>?, String?> = try {
                var lnk: Link = link
                if (lnk is Link.Threads && lnk.link.isShare) {
                    // Threads app 的分享短連結：先跟隨轉址得到 /@user/post/<code>
                    val resolved = ThreadsParser.parseLink(YouTubeClient.resolveRedirect(lnk.link.shareUrl!!))
                    if (resolved?.code == null) throw ShareLinkException()
                    lnk = Link.Threads(resolved)
                    platform = lnk
                    prefix = lnk.filePrefix
                    shownUrl = resolved.canonicalUrl
                }
                if (lnk is Link.Facebook) {
                    val r = FacebookLoader.load(lnk.link, FacebookClientSource)
                    prefix = r.filePrefix
                    fbResult = when (r.failure) {
                        null -> {
                            if (r.moreCount > 0) note = getString(R.string.fb_more, r.media.count { !it.isVideo }, r.moreCount)
                            r.media to null
                        }
                        FbFailure.LOGIN_WALL -> null to getString(R.string.err_fb_login)
                        FbFailure.COPYRIGHT -> null to getString(R.string.err_fb_copyright)
                        FbFailure.UNAVAILABLE -> null to getString(R.string.err_fb_unavailable)
                        FbFailure.NO_MEDIA -> null to getString(R.string.err_fb_no_media)
                    }
                }
                fbResult ?: when (lnk) {
                    is Link.YouTube -> {
                        val html = YouTubeClient.fetchHtml(lnk.canonicalUrl)
                        val imgs = PostParser.parseImages(html, lnk.postId)
                        if (imgs.isEmpty()) null to getString(R.string.err_no_images) else imgs to null
                    }
                    is Link.Instagram -> {
                        val html = YouTubeClient.fetchInstagramEmbed(lnk.link)
                        val r = InstagramParser.parse(html, lnk.link)
                        when {
                            r.images.isNotEmpty() -> {
                                if (r.skippedVideos > 0) note = getString(R.string.ig_skipped_videos, r.skippedVideos)
                                r.images to null
                            }
                            r.isVideoPost || r.skippedVideos > 0 -> null to getString(R.string.err_ig_video)
                            else -> null to getString(R.string.err_ig_blocked)
                        }
                    }
                    is Link.Facebook -> null to getString(R.string.err_fb_no_media) // 不會到這裡（上面已處理）
                    is Link.Threads -> {
                        val tl = lnk.link
                        val html = YouTubeClient.fetchThreadsEmbed(tl)
                        val r = ThreadsParser.parse(html, tl.code!!)
                        when {
                            r.media.isNotEmpty() -> r.media to null
                            r.targetFound -> null to getString(R.string.err_threads_no_media)
                            else -> null to getString(R.string.err_threads_unavailable)
                        }
                    }
                }
            } catch (e: ShareLinkException) {
                null to getString(R.string.err_threads_share)
            } catch (e: ConsentException) {
                null to getString(R.string.err_consent)
            } catch (e: HttpStatusException) {
                when {
                    platform is Link.Instagram -> null to getString(R.string.err_ig_blocked)
                    platform is Link.Threads && (platform as Link.Threads).link.isShare -> null to getString(R.string.err_threads_share)
                    platform is Link.Threads -> null to getString(R.string.err_threads_unavailable)
                    platform is Link.Facebook -> null to getString(R.string.err_fb_unavailable)
                    e.code == 404 || e.code == 410 -> null to getString(R.string.err_not_found)
                    else -> null to getString(R.string.err_http, e.code)
                }
            } catch (e: IOException) {
                null to getString(R.string.err_network)
            } catch (e: Exception) {
                null to getString(
                    when (platform) {
                        is Link.Instagram -> R.string.err_ig_blocked
                        is Link.Threads -> R.string.err_threads_parse
                        is Link.Facebook -> R.string.err_fb_unavailable
                        else -> R.string.err_parse
                    }
                )
            }
            ui.post {
                if (isDestroyed) return@post
                setBusy(false)
                if (!prefix.isNullOrEmpty()) filePrefix = prefix
                shownUrl?.let { input.setText(it) }
                val imgs = result.first
                if (imgs == null) {
                    setStatus(result.second ?: "", true)
                } else {
                    setStatus(foundText(imgs) + (note ?: ""))
                    showImages(imgs)
                    probeVideoResolutions()
                }
            }
        }
    }

    /** 「找到 …」：只有圖片時沿用「找到 N 張」；含影片時改用「N 個」。 */
    private fun foundText(imgs: List<PostImage>): String {
        val videos = imgs.count { it.isVideo }
        if (videos == 0) return getString(R.string.found_n, imgs.size)
        val pics = imgs.size - videos
        val body = if (pics == 0) getString(R.string.found_videos, videos) else getString(R.string.found_pics_videos, pics, videos)
        return body + getString(R.string.found_suffix)
    }

    /**
     * 背景讀取每個影片檔開頭（HTTP Range 256KB），解析 MP4 檔頭得到實際檔案的顯示尺寸，更新縮圖左下角的解析度徽章。
     * 讀不到就不顯示徽章（不顯示錯誤數字）。
     */
    private fun probeVideoResolutions() {
        val gen = loadGen
        val urls = images.filter { it.isVideo }.mapNotNull { it.videoUrl }.distinct()
        for (u in urls) {
            if (videoLabels.containsKey(u)) continue
            io.execute {
                val label = try {
                    Mp4Info.badgeLabel(Mp4Info.parseVideoSize(YouTubeClient.fetchHead(u)))
                } catch (_: Throwable) {
                    null
                } ?: retrieverLabel(u)
                if (label != null) {
                    videoLabels[u] = label
                    ui.post {
                        if (!isDestroyed && gen == loadGen) cells.forEach { it.bind() }
                    }
                }
            }
        }
    }

    /** 備援：用 MediaMetadataRetriever 讀遠端影片的寬高與旋轉。 */
    private fun retrieverLabel(url: String): String? {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(url, HashMap())
            val w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val rot = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val size = if (rot == 90 || rot == 270) Mp4Info.VideoSize(h, w, true) else Mp4Info.VideoSize(w, h, false)
            Mp4Info.badgeLabel(size)
        } catch (_: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    // ---------------- 儲存 ----------------

    private fun startSave() {
        if (busy || selected.none { it }) return
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSave = true
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            return
        }
        if (SaveNotifications.shouldAskPermission(this)) {
            // Android 13+：第一次儲存時請求通知權限一次（拒絕後不再詢問）
            SaveNotifications.markPermissionAsked(this)
            pendingNotifSave = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            return
        }
        doSave()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && pendingSave) {
            pendingSave = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) doSave()
            else setStatus(getString(R.string.err_permission), true)
        }
        if (requestCode == 2 && pendingNotifSave) {
            // 通知權限被拒也照樣儲存（只是看不到進度／結果通知）
            pendingNotifSave = false
            doSave()
        }
    }

    /** 儲存進度文字；影片下載中若知道總大小，附上「已下載 x / y MB」。 */
    private fun progressText(n: Int, total: Int, read: Long, totalBytes: Long): String {
        val base = getString(R.string.saving, n, total)
        fun mb(b: Long) = "%.1f".format(b / 1048576.0)
        return if (totalBytes > 0) base + getString(R.string.saving_bytes_total, mb(read), mb(totalBytes))
        else if (read > 0) base + getString(R.string.saving_bytes, mb(read)) else base
    }

    /** 全部成功的訊息：依存到的位置說明（圖片→圖片/YTPostImage，影片→影片/YTPostImage）。 */
    private fun savedMessage(ok: Int, videos: Int): String = when {
        videos == 0 -> getString(R.string.saved_n, ok)
        videos == ok -> getString(R.string.saved_videos_only, ok)
        else -> getString(R.string.saved_mixed, ok - videos, videos)
    }

    private fun reasonText(r: FailReason) = getString(
        when (r) {
            FailReason.NETWORK -> R.string.reason_network
            FailReason.DOWNLOAD -> R.string.reason_download
            FailReason.MEMORY -> R.string.reason_memory
            FailReason.EDIT -> R.string.reason_edit
            FailReason.STORAGE -> R.string.reason_storage
            FailReason.TIMEOUT -> R.string.reason_timeout
        }
    )

    private fun doSave() {
        val id = filePrefix ?: return
        val picks = images.indices.filter { selected[it] }
        if (picks.isEmpty() || SaveState.isRunning) return
        val items = picks.map { i -> SaveItem(i, images[i], if (images[i].isVideo) null else EditStore.getEdit(images[i].id), if (images[i].isVideo) EditStore.getTrim(images[i].id) else null) }
        val job = SaveJob(SaveJobs.nextId(), id, items, fromShare)
        activeJobId = job.id
        activeJobPrefix = id
        setBusy(true)
        setStatus(getString(R.string.saving, 1, picks.size))
        if (!SaveService.start(this, job)) {
            activeJobId = -1
            setBusy(false)
            setStatus(getString(R.string.err_permission), true)
        } else {
            showProgressDialog()
        }
    }

    // ---------------- v1.7.0：進度對話框與結果 ----------------

    private fun onSaveState(st: SaveState.State) {
        if (isDestroyed) return
        when (st) {
            is SaveState.State.Idle -> {}
            is SaveState.State.Running -> {
                // 畫面被系統回收後重新開啟：接回進行中的工作
                if (activeJobId == -1L && !busy) { activeJobId = st.jobId; setBusy(true) }
                if (st.jobId != activeJobId) return
                if (!busy) setBusy(true)
                updateProgressDialog(st)
            }
            is SaveState.State.Done -> {
                if (activeJobId == -1L && !busy && st.result.prefix == filePrefix) activeJobId = st.result.jobId
                if (st.result.jobId != activeJobId) return
                activeJobId = -1
                SaveState.clearDone(st.result.jobId)
                dismissProgressDialog()
                applyResult(st.result)
            }
        }
    }

    private fun showProgressDialog() {
        if (progressDialog?.isShowing == true || isFinishing || isDestroyed) return
        if (!lifecycleResumed()) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(12))
            background = GradientDrawable().apply { setColor(0xFF1E1E1E.toInt()); cornerRadius = dp(16).toFloat() }
        }
        box.addView(TextView(this).apply {
            text = getString(R.string.dlg_title); textSize = 18f; setTextColor(COL_TEXT)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        dlgFile = TextView(this).apply {
            textSize = 14f; setTextColor(COL_TEXT); setPadding(0, dp(12), 0, dp(6)); text = getString(R.string.dlg_preparing)
        }
        box.addView(dlgFile)
        dlgBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true; max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(0xFFEF5350.toInt())
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFFEF5350.toInt())
        }
        box.addView(dlgBar, LinearLayout.LayoutParams(-1, dp(6)))
        dlgBytes = TextView(this).apply { textSize = 13f; setTextColor(COL_SUB); setPadding(0, dp(6), 0, dp(8)); text = "" }
        box.addView(dlgBytes)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        dlgCancel = Button(this).apply {
            text = getString(R.string.dlg_cancel); setTextColor(0xFFEF5350.toInt())
            background = null; minHeight = 0; minimumHeight = dp(44)
            setOnClickListener {
                SaveService.cancel(this@MainActivity)
                isEnabled = false
                text = getString(R.string.dlg_cancelling)
            }
        }
        row.addView(dlgCancel, LinearLayout.LayoutParams(-2, -2))
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
        val d = android.app.Dialog(this)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(box)
        d.setCancelable(false)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), -2)
        d.show()
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), -2)
        progressDialog = d
        val st = SaveState.state
        if (st is SaveState.State.Running) updateProgressDialog(st)
    }

    private fun lifecycleResumed() = SaveState.mainVisible

    private fun updateProgressDialog(st: SaveState.State.Running) {
        if (progressDialog?.isShowing != true) { if (SaveState.mainVisible) showProgressDialog(); if (progressDialog?.isShowing != true) return }
        val p = st.progress
        if (p != null) {
            dlgFile?.text = getString(R.string.dlg_file, p.n, p.total, p.name)
            dlgBytes?.text = when {
                p.editing -> getString(R.string.dlg_editing)
                p.totalBytes > 0 -> getString(R.string.dlg_bytes_total, fmtSize(p.bytes), fmtSize(p.totalBytes), p.percent)
                else -> getString(R.string.dlg_bytes, fmtSize(p.bytes))
            }
            dlgBar?.let { b ->
                if (p.totalBytes > 0) { b.isIndeterminate = false; b.progress = p.percent } else b.isIndeterminate = true
            }
            if (!st.cancelling) setStatus(getString(R.string.saving, p.n, p.total))
        }
        if (st.cancelling) {
            dlgCancel?.isEnabled = false
            dlgCancel?.text = getString(R.string.dlg_cancelling)
        }
    }

    private fun fmtSize(b: Long) = if (b >= 1048576) "%.1f MB".format(b / 1048576.0) else "%.0f KB".format(b / 1024.0)

    private fun dismissProgressDialog() {
        try { progressDialog?.dismiss() } catch (_: Throwable) {}
        progressDialog = null
        dlgFile = null; dlgBytes = null; dlgBar = null; dlgCancel = null
    }

    /** 測試用：目前是否顯示進度對話框。 */
    internal fun progressDialogShowingForTest() = progressDialog?.isShowing == true

    private fun applyResult(r: SaveResult) {
        val sameList = activeJobPrefix != null && activeJobPrefix == filePrefix && r.files.all { it.index in images.indices }
        val okIdx = r.files.filter { it.saved }.map { it.index }
        val failed = r.files.filter { !it.saved && !it.notAttempted }
        if (sameList) {
            okIdx.forEach { selected[it] = false }
            // 失敗與中斷未處理的保持勾選，方便直接重試
            failedIdx = failed.map { it.index }.toSet()
            cells.forEach { it.bind() }
        }
        setBusy(false)
        when {
            r.cancelled -> {
                val saved = r.files.filter { it.saved }.joinToString("、") { it.name }.ifEmpty { getString(R.string.none) }
                val rest = r.files.filter { !it.saved }.joinToString("、") {
                    if (it.notAttempted) it.name else "${it.name}（${reasonText(it.reason ?: FailReason.DOWNLOAD)}）"
                }.ifEmpty { getString(R.string.none) }
                setStatus(getString(R.string.cancelled_detail, r.savedCount, saved, rest), true)
            }
            r.failedCount == 0 -> {
                var msg = savedMessage(okIdx.size, r.savedVideos)
                if (r.lowRes > 0) msg += getString(R.string.saved_lowres, r.lowRes)
                setStatus(msg)
                // 全部成功：立刻關閉（分享進來的只關自己，避免把 YouTube／IG 的 task 一起移除）；在背景時也關閉，回來不會再出現
                if (isDestroyed || isFinishing) return
                if (fromShare) finish() else finishAndRemoveTask()
            }
            else -> {
                val reasons = failed.mapNotNull { it.reason }.distinct().joinToString("、") { reasonText(it) }
                var msg = getString(R.string.saved_partial, r.savedCount, r.failedCount, reasons, failed.size)
                if (r.timeoutCount > 0) msg += "（" + getString(R.string.timeout_n, r.timeoutCount) + "）"
                setStatus(msg, true)
            }
        }
        // toast 由服務以 applicationContext 顯示（前景、背景都會跳）
    }

    /** 從結果通知開啟：顯示上次儲存每個檔案的結果。 */
    private fun showPersistedResult() {
        val r = SaveResultStore.load(this) ?: return
        SaveNotifications.cancelResult(this)
        val lines = ArrayList<String>()
        lines.add(SaveNotifications.resultTitle(this, r))
        for (f in r.files) {
            lines.add(
                when {
                    f.saved -> getString(R.string.last_result_saved, f.name)
                    f.notAttempted -> getString(R.string.last_result_skipped, f.name)
                    else -> getString(R.string.last_result_failed, f.name, reasonText(f.reason ?: FailReason.DOWNLOAD))
                }
            )
        }
        val text = lines.joinToString("\n")
        if (!SaveState.isRunning) setStatus(text, r.failedCount > 0 || r.cancelled)
        val tv = TextView(this).apply {
            this.text = text; textSize = 14f; setTextColor(COL_TEXT); setPadding(dp(20), dp(12), dp(20), dp(4))
            setTextIsSelectable(true)
        }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.last_result_title)
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ---------------- 編輯 ----------------

    /** 開啟 App 內影片預覽播放器（不影響選取狀態）。 */
    private fun openPlayer(pos: Int) {
        val img = images.getOrNull(pos) ?: return
        val vu = img.videoUrl ?: return
        if (!img.isVideo) return
        startActivity(Intent(this, VideoPlayerActivity::class.java).putExtra(VideoPlayerActivity.EXTRA_URL, vu))
    }

    /** 開啟影片裁切編輯器（v1.8.0）。 */
    private fun openTrimEditor(pos: Int) {
        if (busy || pos !in images.indices) return
        val img = images[pos]
        if (!img.isVideo || img.videoUrl == null) return
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, VideoTrimActivity::class.java).putExtra(VideoTrimActivity.EXTRA_ID, img.id), REQ_EDIT)
    }

    // ---------------- 影片第一幀縮圖 ----------------

    /** 測試可替換的第一幀來源。 */
    internal var frameProvider: FrameProvider = RetrieverFrameProvider
    /** 同時最多 2 個第一幀擷取。 */
    private val framePool = Executors.newFixedThreadPool(2)
    private val frameInFlight = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun frameKey(videoUrl: String) = "frame:$videoUrl"

    private fun loadFirstFrame(img: PostImage) {
        val vu = img.videoUrl ?: return
        val key = frameKey(vu)
        if (thumbCache.get(key) != null) { cells.forEach { if (images.getOrNull(it.pos) === img) it.bind() }; return }
        if (!frameInFlight.add(key)) return
        val gen = loadGen
        val maxSide = (resources.displayMetrics.widthPixels / 2).coerceAtLeast(240)
        try {
            framePool.execute {
                val bmp = try { frameProvider.firstFrame(vu, maxSide) } catch (_: Throwable) { null }
                frameInFlight.remove(key)
                if (bmp != null) {
                    thumbCache.put(key, bmp)
                    ui.post {
                        if (!isDestroyed && gen == loadGen) {
                            cells.forEach { c -> if (images.getOrNull(c.pos)?.videoUrl == vu) c.bind() }
                            scheduleRelayout()
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            frameInFlight.remove(key)
        }
    }

    private fun openEditor(pos: Int) {
        if (busy || pos !in images.indices) return
        val img = images[pos]
        if (img.isVideo) return
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(this, EditActivity::class.java)
                .putExtra(EditActivity.EXTRA_ID, img.id).putExtra(EditActivity.EXTRA_HOST, img.host),
            REQ_EDIT
        )
    }
}

/** 影片縮圖上的播放圖示：半透明黑圓＋白色三角形。 */
private class PlayBadge(ctx: Context) : View(ctx) {
    private val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    private val fg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val tri = android.graphics.Path()
    override fun onDraw(canvas: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        // 圖示圓維持 52dp，外圈是透明的觸控範圍（整個 view 64dp）
        val r = minOf(minOf(w, h) / 2f, 26f * resources.displayMetrics.density)
        canvas.drawCircle(w / 2f, h / 2f, r, bg)
        tri.reset()
        tri.moveTo(w / 2f - r * 0.20f, h / 2f - r * 0.40f)
        tri.lineTo(w / 2f - r * 0.20f, h / 2f + r * 0.40f)
        tri.lineTo(w / 2f + r * 0.44f, h / 2f)
        tri.close()
        canvas.drawPath(tri, fg)
    }
}
