package com.github.toober77.ytpostimage

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView

/**
 * 影片預覽播放器（v1.5.1）：直接串流播放影片網址（IG／Threads 的簽章 mp4）。
 * 播放／暫停、拖拉進度、關閉；載入中顯示轉圈，播放失敗顯示中文錯誤。深色主題。
 */
class VideoPlayerActivity : Activity() {
    private lateinit var video: VideoView
    private lateinit var spinner: ProgressBar
    private lateinit var loadingBox: LinearLayout
    private lateinit var error: TextView
    private lateinit var playPause: TextView
    private lateinit var seek: SeekBar
    private lateinit var time: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var prepared = false
    private var userSeeking = false
    private var resumeAfterPause = false
    private var resumePosition = 0
    /** 準備好後是否自動播放（從背景回來時，若原本暫停就不自動播放）。 */
    private var startWhenPrepared = true

    /** 已儲存的裁切（v1.10.0）：只播 [trimStartMs, trimEndMs]。 */
    private var trimmed = false
    private var trimStartMs = 0
    private var trimEndMs = 0
    private var localFile: java.io.File? = null
    private var mediaPlayer: MediaPlayer? = null
    internal var sourceForTest: String = ""
        private set

    companion object {
        const val EXTRA_URL = "video_url"
        const val EXTRA_ID = "video_id"
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)
        val id = intent.getStringExtra(EXTRA_ID)
        val trim = id?.let { EditStore.getTrim(it) }?.takeIf { !it.isFull && it.endUs > it.startUs }
        if (trim != null && id != null) {
            trimmed = true
            trimStartMs = (trim.startUs / 1000L).toInt().coerceAtLeast(0)
            trimEndMs = (trim.endUs / 1000L).toInt()
            resumePosition = trimStartMs
            val cached = EditStore.cachedVideo(id)
                ?: trim.cachePath?.let { java.io.File(it) }?.takeIf { it.isFile && it.length() > 0 }
            localFile = cached
        }
        SystemBarInsets.enableEdgeToEdge(this)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        // 控制項（關閉、播放／暫停、進度、時間）放在獨立的覆蓋層，依系統列 insets 加 padding，避免被狀態列／導航列蓋住；
        // 影片本身維持滿版（黑底）。
        val controls = FrameLayout(this).apply { tag = "player_controls" }

        video = VideoView(this)
        root.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        spinner = ProgressBar(this).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }
        loadingBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        loadingBox.addView(spinner, LinearLayout.LayoutParams(dp(56), dp(56)))
        loadingBox.addView(TextView(this).apply {
            text = getString(R.string.player_loading)
            setTextColor(0xFFCCCCCC.toInt())
            textSize = 14f
            setPadding(0, dp(8), 0, 0)
        }, LinearLayout.LayoutParams(-2, -2))
        root.addView(loadingBox, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        error = TextView(this).apply {
            text = getString(R.string.player_error)
            setTextColor(0xFFFF8A80.toInt())
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            visibility = View.GONE
        }
        root.addView(error, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))

        val close = TextView(this).apply {
            text = "✕"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.player_close)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
            setOnClickListener { finish() }
        }
        controls.addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START).apply { setMargins(dp(12), dp(12), 0, 0) })

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(0xCC1E1E1E.toInt()) }
        }
        playPause = TextView(this).apply {
            text = "❚❚"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.player_play_pause)
            setOnClickListener { togglePlay() }
        }
        bar.addView(playPause, LinearLayout.LayoutParams(dp(48), dp(48)))
        seek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && prepared) updateTime(progressToMs(progress), video.duration)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { userSeeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userSeeking = false
                    if (prepared) seekVideo(progressToMs(sb?.progress ?: 0))
                }
            })
        }
        bar.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
        time = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; text = "0:00 / 0:00" }
        bar.addView(time, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        controls.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(16)) })
        root.addView(controls, FrameLayout.LayoutParams(-1, -1))
        SystemBarInsets.pad(controls)

        setContentView(root)

        if (url.isNullOrBlank()) { showError(); return }
        video.setOnPreparedListener { mp ->
            mediaPlayer = mp
            prepared = true
            loadingBox.visibility = View.GONE
            mp.isLooping = false
            // 依影片比例調整 VideoView 大小（置中、保留黑邊）
            fitVideo(mp.videoWidth, mp.videoHeight)
            if (trimmed) {
                val dur = video.duration
                if (dur > 0) {
                    trimStartMs = trimStartMs.coerceIn(0, dur)
                    trimEndMs = trimEndMs.coerceIn(trimStartMs, dur)
                }
                if (trimEndMs <= trimStartMs) trimmed = false
            }
            if (trimmed) {
                seekVideo(resumePosition.coerceIn(trimStartMs, trimEndMs))
            } else if (resumePosition > 0) video.seekTo(resumePosition)
            if (startWhenPrepared) video.start()
            updatePlayIcon()
            ui.post(tick)
        }
        video.setOnCompletionListener {
            updatePlayIcon(); seek.progress = seek.max
            if (trimmed) updateTime(trimEndMs, video.duration)
        }
        video.setOnErrorListener { _, _, _ -> showError(); true }
        video.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> if (prepared) loadingBox.visibility = View.VISIBLE
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> loadingBox.visibility = View.GONE
            }
            false
        }
        try {
            val local = localFile
            if (local != null) {
                // 已裁切且有編輯器下載的快取：直接播本地檔
                sourceForTest = local.absolutePath
                video.setVideoPath(local.absolutePath)
            } else {
                // 帶上與下載相同的誠實 UA
                sourceForTest = url
                video.setVideoURI(Uri.parse(url), mapOf("User-Agent" to YouTubeClient.IG_USER_AGENT))
            }
        } catch (_: Throwable) {
            showError()
        }
    }


    private val tick = object : Runnable {
        override fun run() {
            if (prepared && !userSeeking) {
                val pos = video.currentPosition
                if (trimmed && pos >= trimEndMs - 30 && video.isPlaying) {
                    // 到裁切終點：暫停並停在終點
                    video.pause()
                    seekVideo(trimEndMs)
                    seek.progress = seek.max
                    updateTime(trimEndMs, video.duration)
                    updatePlayIcon()
                } else if (trimmed) {
                    val span = (trimEndMs - trimStartMs).coerceAtLeast(1)
                    val rel = (pos - trimStartMs).coerceIn(0, span)
                    seek.progress = (rel.toLong() * seek.max / span).toInt()
                    updateTime(pos, video.duration)
                    updatePlayIcon()
                } else {
                    val dur = video.duration
                    if (dur > 0) seek.progress = (pos.toLong() * seek.max / dur).toInt()
                    updateTime(pos, dur)
                    updatePlayIcon()
                }
            }
            ui.postDelayed(this, if (trimmed) 50 else 300)
        }
    }

    private fun seekVideo(ms: Int) {
        val mp = mediaPlayer
        if (trimmed && mp != null && Build.VERSION.SDK_INT >= 26) mp.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST) else video.seekTo(ms)
    }

    private fun progressToMs(p: Int): Int {
        if (trimmed) {
            val span = (trimEndMs - trimStartMs).coerceAtLeast(0)
            return trimStartMs + (p.toLong() * span / seek.max).toInt()
        }
        val dur = video.duration
        return if (dur > 0) (p.toLong() * dur / seek.max).toInt() else 0
    }

    private fun updateTime(pos: Int, dur: Int) {
        if (trimmed) {
            val span = (trimEndMs - trimStartMs).coerceAtLeast(0)
            val rel = (pos - trimStartMs).coerceIn(0, span)
            fun f(ms: Int): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
            time.text = "${f(rel)} / ${f(span)}"
            return
        }
        fun f(ms: Int): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
        time.text = "${f(pos)} / ${f(dur)}"
    }

    private fun updatePlayIcon() {
        val playing = try { video.isPlaying } catch (_: Throwable) { false }
        playPause.text = if (playing) "❚❚" else "▶"
    }

    private fun fitVideo(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0) return
        val root = video.parent as? FrameLayout ?: return
        val rw = root.width; val rh = root.height
        if (rw <= 0 || rh <= 0) { root.post { fitVideo(vw, vh) }; return }
        val scale = minOf(rw.toDouble() / vw, rh.toDouble() / vh)
        video.layoutParams = FrameLayout.LayoutParams((vw * scale).toInt(), (vh * scale).toInt(), Gravity.CENTER)
    }

    private fun togglePlay() {
        if (!prepared) return
        if (video.isPlaying) video.pause() else {
            if (trimmed) {
                if (video.currentPosition >= trimEndMs - 50 || video.currentPosition < trimStartMs) seekVideo(trimStartMs)
            } else if (video.duration > 0 && video.currentPosition >= video.duration - 50) video.seekTo(0)
            video.start()
        }
        updatePlayIcon()
    }

    private fun showError() {
        loadingBox.visibility = View.GONE
        error.visibility = View.VISIBLE
    }

    override fun onPause() {
        super.onPause()
        if (prepared) {
            resumePosition = video.currentPosition
            resumeAfterPause = video.isPlaying
            video.pause()
        }
    }

    override fun onResume() {
        super.onResume()
        if (prepared && resumeAfterPause) video.start()
    }

    internal fun trimmedForTest() = trimmed
    internal fun trimWindowForTest() = trimStartMs to trimEndMs
    internal fun progressToMsForTest(p: Int) = progressToMs(p)
    internal fun timeTextForTest() = time.text.toString()
    internal fun seekBarForTest() = seek

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        mediaPlayer = null
        try { video.stopPlayback() } catch (_: Throwable) {}
        super.onDestroy()
    }
}
