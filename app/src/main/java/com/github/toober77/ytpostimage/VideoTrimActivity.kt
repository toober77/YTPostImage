package com.github.toober77.ytpostimage

import android.app.Activity
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/**
 * 影片裁切編輯器（v1.8.0；v1.10.0 改為連續裁切）：先把影片下載到快取，雙把手可停在任意時間；
 * 兩把手中間可點擊／拖曳白色播放指針調整預覽進度，播放只播 [起點, 終點]。
 * 「完成」只把裁切設定存進 [EditStore]，按「儲存」時才用 Media3 Transformer 精準裁切。
 */
class VideoTrimActivity : Activity(), TextureView.SurfaceTextureListener {
    companion object {
        const val EXTRA_ID = "id"
        private const val COL_BG = 0xFF121212.toInt()
        private const val COL_TEXT = 0xFFE6E6E6.toInt()
        private const val COL_SUB = 0xFFAAAAAA.toInt()
        private const val COL_ACCENT = 0xFFEF5350.toInt()
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var img: PostImage
    private lateinit var texture: TextureView
    private lateinit var loadingBox: LinearLayout
    private lateinit var loadingText: TextView
    private lateinit var message: TextView
    private lateinit var range: TrimRangeView
    private lateinit var timeText: TextView
    private lateinit var infoText: TextView
    private lateinit var playBtn: Button
    private lateinit var doneBtn: Button

    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var file: File? = null
    private var durationUs = 0L
    private var ready = false
    @Volatile private var cancelled = false
    private var ctl: TransferControl? = null
    private var previewing = false
    /** 目前預覽指針位置（微秒）。 */
    private var playheadUs = 0L

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBarInsets.enableEdgeToEdge(this)
        val id = intent.getStringExtra(EXTRA_ID) ?: run { finish(); return }
        val found = EditStore.image(id) ?: run { finish(); return }
        img = found
        buildUi()
        startLoad()
    }

    private fun flatButton(text: String, onClick: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        this.text = text
        setTextColor(COL_TEXT)
        textSize = 14f
        minWidth = 0; minimumWidth = 0
        minHeight = 0; minimumHeight = dp(40)
        setPadding(dp(10), 0, dp(10), 0)
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(COL_BG) }
        SystemBarInsets.pad(root)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        top.addView(flatButton(getString(R.string.cancel)) { cancelAndFinish() })
        top.addView(TextView(this).apply {
            text = getString(R.string.trim_title); setTextColor(COL_TEXT); textSize = 16f; gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        doneBtn = flatButton(getString(R.string.done)) { finishWithTrim() }.apply { setTextColor(COL_ACCENT); isEnabled = false }
        top.addView(doneBtn)
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        texture = TextureView(this).apply { surfaceTextureListener = this@VideoTrimActivity }
        frame.addView(texture, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        loadingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        loadingBox.addView(ProgressBar(this).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        loadingText = TextView(this).apply { text = getString(R.string.trim_loading); setTextColor(COL_SUB); textSize = 14f; setPadding(0, dp(8), 0, 0) }
        loadingBox.addView(loadingText, LinearLayout.LayoutParams(-2, -2))
        frame.addView(loadingBox, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))

        message = TextView(this).apply {
            setTextColor(0xFFFFB74D.toInt()); textSize = 13f; setPadding(dp(16), dp(6), dp(16), 0); visibility = View.GONE
        }
        root.addView(message, LinearLayout.LayoutParams(-1, -2))

        timeText = TextView(this).apply {
            setTextColor(COL_TEXT); textSize = 15f; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(2)); text = ""
            tag = "trim_time"
        }
        root.addView(timeText, LinearLayout.LayoutParams(-1, -2))

        range = TrimRangeView(this).apply {
            tag = "trim_range"
            isEnabled = false
            onRangeChanged = { which, t, _ -> onHandle(which, t) }
            onPlayheadChanged = { t, _ -> onPlayhead(t) }
        }
        root.addView(range, LinearLayout.LayoutParams(-1, dp(72)).apply { leftMargin = dp(12); rightMargin = dp(12) })

        infoText = TextView(this).apply { setTextColor(COL_SUB); textSize = 12f; gravity = Gravity.CENTER }
        root.addView(infoText, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dp(8), dp(4), dp(8), dp(8)) }
        playBtn = flatButton("▶ " + getString(R.string.trim_play)) { togglePreview() }.apply { isEnabled = false }
        row.addView(playBtn, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(flatButton(getString(R.string.trim_reset)) { resetRange() }.apply { tag = "trim_reset" }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    // ---------------- 載入 ----------------

    private fun startLoad() {
        val url = img.videoUrl
        if (url == null) { showError(getString(R.string.trim_load_failed)); return }
        io.execute {
            try {
                var f = EditStore.cachedVideo(img.id)
                if (f == null) {
                    val c = TransferControl(SaveEngine.stallMs, Long.MAX_VALUE, { cancelled }) { read, total ->
                        if (total > 0) ui.post { if (!isDestroyed) loadingText.text = getString(R.string.trim_loading_pct, ((read * 100) / total).toInt().coerceIn(0, 100)) }
                    }
                    ctl = c
                    f = VideoCache.getOrDownload(this, img.id, url, c)
                }
                if (cancelled) return@execute
                val dur = try { VideoTrimmer.durationReader(f) } catch (_: Throwable) { 0L }
                ui.post { if (!isDestroyed && !cancelled) onLoaded(f, dur) }
            } catch (e: Throwable) {
                ui.post { if (!isDestroyed && !cancelled) showError(getString(R.string.trim_load_failed)) }
            }
        }
    }

    private fun onLoaded(f: File, dur: Long) {
        file = f
        durationUs = dur.coerceAtLeast(0L)
        infoText.text = getString(R.string.trim_hint)
        if (durationUs > 0L) applyDuration(durationUs)
        openPlayer(f)
    }

    /** 已知長度後設定時間軸並還原先前儲存的裁切。 */
    private fun applyDuration(dur: Long) {
        durationUs = dur
        val prev = EditStore.getTrim(img.id)
        val s = prev?.startUs ?: 0L
        val e = prev?.endUs ?: dur
        range.setDuration(dur, s, e)
        range.isEnabled = true
        playheadUs = range.startUs
        // 讀到長度就能按「完成」（不必等播放器準備好）
        ready = true
        doneBtn.isEnabled = true
        updateTimeText()
    }

    private fun openPlayer(f: File) {
        val sf = surface ?: return
        if (player != null) return
        try {
            val mp = MediaPlayer()
            mp.setSurface(sf)
            mp.setDataSource(f.absolutePath)
            mp.setOnPreparedListener {
                prepared = true
                if (durationUs <= 0L && it.duration > 0) applyDuration(it.duration * 1000L)
                loadingBox.visibility = View.GONE
                playBtn.isEnabled = true
                fitVideo(it.videoWidth, it.videoHeight)
                seekTo(range.startUs)
                range.setPlayhead(range.startUs)
                updateTimeText()
            }
            mp.setOnErrorListener { _, _, _ -> loadingBox.visibility = View.GONE; true }
            mp.prepareAsync()
            player = mp
        } catch (_: Throwable) {
            loadingBox.visibility = View.GONE
        }
    }

    private fun fitVideo(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0) return
        val parent = texture.parent as? FrameLayout ?: return
        val rw = parent.width; val rh = parent.height
        if (rw <= 0 || rh <= 0) { parent.post { fitVideo(vw, vh) }; return }
        val scale = minOf(rw.toDouble() / vw, rh.toDouble() / vh)
        texture.layoutParams = FrameLayout.LayoutParams((vw * scale).toInt(), (vh * scale).toInt(), Gravity.CENTER)
    }

    private fun showError(msg: String) {
        loadingBox.visibility = View.GONE
        message.text = msg
        message.setTextColor(0xFFFF8A80.toInt())
        message.visibility = View.VISIBLE
    }

    // ---------------- 操作 ----------------

    private fun seekTo(us: Long) {
        val mp = player ?: return
        if (!prepared) return
        try {
            // 連續裁切：跳到最接近的畫面（minSdk 28，一定支援）
            mp.seekTo(us / 1000L, MediaPlayer.SEEK_CLOSEST)
        } catch (_: Throwable) {}
    }

    private fun onHandle(which: Int, t: Long) {
        stopPreview()
        // 指針跟著被拖的把手，預覽顯示該把手位置的畫面
        playheadUs = t
        range.setPlayhead(t)
        seekTo(t)
        updateTimeText()
    }

    private fun onPlayhead(t: Long) {
        stopPreview()
        playheadUs = t
        seekTo(t)
        updateTimeText()
    }

    private fun updateTimeText() {
        timeText.text = TrimMath.rangeText(range.startUs, range.endUs)
    }

    private val previewTick = object : Runnable {
        override fun run() {
            val mp = player ?: return
            if (!previewing) return
            val endMs = range.endUs / 1000L
            val pos = try { mp.currentPosition.toLong() } catch (_: Throwable) { 0L }
            if (pos >= endMs - 25) {
                // 到終點：停在終點
                try { mp.pause() } catch (_: Throwable) {}
                previewing = false
                updatePlayLabel()
                seekTo(range.endUs)
                playheadUs = range.endUs
                range.setPlayhead(range.endUs)
                return
            }
            playheadUs = TrimMath.clampPlayhead(pos * 1000L, range.startUs, range.endUs)
            range.setPlayhead(playheadUs)
            ui.postDelayed(this, 33)
        }
    }

    private fun togglePreview() {
        val mp = player ?: return
        if (!prepared) return
        if (previewing) { stopPreview(); return }
        try {
            // 只播 [起點, 終點]：指針在區間內（離終點至少 50ms）就從指針開始，否則從起點開始
            val p = TrimMath.clampPlayhead(playheadUs, range.startUs, range.endUs)
            if (p >= range.startUs && p < range.endUs - 50_000L && playheadUs == p) {
                seekTo(p)
            } else {
                seekTo(range.startUs)
                playheadUs = range.startUs
                range.setPlayhead(range.startUs)
            }
            mp.start()
            previewing = true
            ui.post(previewTick)
        } catch (_: Throwable) {}
        updatePlayLabel()
    }

    private fun stopPreview() {
        if (previewing) {
            try { player?.pause() } catch (_: Throwable) {}
            previewing = false
        }
        ui.removeCallbacks(previewTick)
        updatePlayLabel()
    }

    private fun updatePlayLabel() {
        playBtn.text = if (previewing) "❚❚ " + getString(R.string.trim_pause) else "▶ " + getString(R.string.trim_play)
    }

    private fun resetRange() {
        if (!ready && file == null) return
        stopPreview()
        range.setRange(0, durationUs)
        playheadUs = 0L
        range.setPlayhead(0L)
        // 只重設畫面上的把手；按「完成」才會清掉已儲存的裁切，按「取消」則保留
        seekTo(0L)
        updateTimeText()
    }

    private fun finishWithTrim() {
        if (file == null) return
        val s = range.startUs
        val e = range.endUs
        EditStore.setTrim(img.id, TrimSpec(s, e, durationUs, file?.absolutePath))
        setResult(RESULT_OK)
        finish()
    }

    private fun cancelAndFinish() {
        cancelled = true
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        cancelled = true
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        stopPreview()
    }

    override fun onDestroy() {
        cancelled = true
        ui.removeCallbacks(previewTick)
        try { player?.release() } catch (_: Throwable) {}
        player = null
        io.shutdownNow()
        super.onDestroy()
    }

    // ---------------- TextureView ----------------

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        surface = Surface(st)
        file?.let { openPlayer(it) }
    }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        try { player?.setSurface(null) } catch (_: Throwable) {}
        surface?.release()
        surface = null
        return true
    }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    // ---------------- 測試 ----------------
    internal fun rangeForTest() = range
    internal fun timeTextForTest() = timeText.text.toString()
    internal fun durationForTest() = durationUs
    internal fun playheadForTest() = playheadUs
    internal fun infoTextForTest() = infoText.text.toString()
    internal fun messageForTest() = message.text.toString()
    internal fun doneEnabledForTest() = doneBtn.isEnabled
    internal fun resetForTest() = resetRange()
    internal fun doneForTest() = finishWithTrim()
    /** 測試截圖用：Robolectric 不會準備 MediaPlayer，手動隱藏載入中提示。 */
    internal fun hideLoadingForTest() { loadingBox.visibility = View.GONE }
}
