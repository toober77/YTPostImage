package com.github.toober77.ytpostimage

import android.app.Activity
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Build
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
 * 影片裁切編輯器（v1.8.0）：先把影片下載到快取，掃描關鍵幀，雙把手吸附到關鍵幀。
 * 「完成」只把裁切設定存進 [EditStore]，按「儲存」時才真正無損裁切。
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
    private var points: List<Long> = listOf(0L, 0L)
    private var durationUs = 0L
    private var ready = false
    @Volatile private var cancelled = false
    private var ctl: TransferControl? = null
    private var previewing = false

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
            onHandleChanged = { which, idx, _ -> onHandle(which, idx) }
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
                ui.post { if (!isDestroyed) loadingText.text = getString(R.string.trim_scanning) }
                val scan = try { VideoTrimmer.scanKeyframes(f.absolutePath) } catch (_: Throwable) { KeyframeScan(emptyList(), 0L, false) }
                ui.post { if (!isDestroyed && !cancelled) onLoaded(f, scan) }
            } catch (e: Throwable) {
                ui.post { if (!isDestroyed && !cancelled) showError(getString(R.string.trim_load_failed)) }
            }
        }
    }

    private fun onLoaded(f: File, scan: KeyframeScan) {
        file = f
        var dur = scan.durationUs
        durationUs = dur
        points = TrimMath.snapPoints(if (scan.syncFound) scan.keyframesUs else emptyList(), dur)
        if (!scan.syncFound) {
            message.text = getString(R.string.trim_no_keyframes)
            message.visibility = View.VISIBLE
        } else {
            infoText.text = getString(R.string.trim_keyframes_n, scan.keyframesUs.size)
        }
        // 還原先前儲存的裁切
        val prev = EditStore.getTrim(img.id)
        var s = 0
        var e = points.size - 1
        if (prev != null) {
            s = TrimMath.snapStart(points, prev.startUs, points.size - 1)
            e = TrimMath.snapEnd(points, prev.endUs, s)
        }
        range.setPoints(points, s, e)
        range.isEnabled = true
        // 掃描完成就能按「完成」（不必等播放器準備好）
        ready = true
        doneBtn.isEnabled = true
        updateTimeText()
        openPlayer(f)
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
                if (durationUs <= 0L) {
                    durationUs = it.duration * 1000L
                    points = TrimMath.snapPoints(points.dropLast(1), durationUs)
                    range.setPoints(points, range.startIndex, points.size - 1)
                }
                loadingBox.visibility = View.GONE
                playBtn.isEnabled = true
                fitVideo(it.videoWidth, it.videoHeight)
                seekTo(points[range.startIndex])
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
            val ms = us / 1000L
            if (Build.VERSION.SDK_INT >= 26) {
                mp.seekTo(ms, if (us >= durationUs) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC)
            } else mp.seekTo(ms.toInt())
        } catch (_: Throwable) {}
    }

    private fun onHandle(which: Int, idx: Int) {
        stopPreview()
        seekTo(points[idx])
        updateTimeText()
    }

    private fun updateTimeText() {
        val s = points[range.startIndex]
        val e = points[range.endIndex]
        timeText.text = TrimMath.rangeText(s, e)
    }

    private val previewTick = object : Runnable {
        override fun run() {
            val mp = player ?: return
            if (!previewing) return
            val endMs = points[range.endIndex] / 1000L
            val pos = try { mp.currentPosition.toLong() } catch (_: Throwable) { 0L }
            if (pos >= endMs - 20) {
                // 到終點：停在終點
                try { mp.pause() } catch (_: Throwable) {}
                previewing = false
                updatePlayLabel()
                seekTo(points[range.endIndex])
                return
            }
            ui.postDelayed(this, 40)
        }
    }

    private fun togglePreview() {
        val mp = player ?: return
        if (!prepared) return
        if (previewing) { stopPreview(); return }
        try {
            val posUs = mp.currentPosition * 1000L
            if (posUs < points[range.startIndex] || posUs >= points[range.endIndex] - 20_000L) seekTo(points[range.startIndex])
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
        range.setRange(0, points.size - 1)
        // 只重設畫面上的把手；按「完成」才會清掉已儲存的裁切，按「取消」則保留
        seekTo(points[0])
        updateTimeText()
    }

    private fun finishWithTrim() {
        if (file == null) return
        val s = points[range.startIndex]
        val e = points[range.endIndex]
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
    internal fun pointsForTest() = points
    internal fun messageForTest() = message.text.toString()
    internal fun doneEnabledForTest() = doneBtn.isEnabled
    internal fun resetForTest() = resetRange()
    internal fun doneForTest() = finishWithTrim()
    /** 測試截圖用：Robolectric 不會準備 MediaPlayer，手動隱藏載入中提示。 */
    internal fun hideLoadingForTest() { loadingBox.visibility = View.GONE }
}
