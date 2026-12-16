package com.github.toober77.ytpostimage

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException

/** 使用者按了「中斷」。 */
class SaveCancelledException : IOException("save cancelled")

/** 下載停滯（一段時間沒有收到任何資料）或超過整體時間上限。 */
class StallException(msg: String = "stalled") : IOException(msg)

/**
 * 下載控制（v1.7.0）：中斷、停滯偵測、整體時間上限與位元組進度。
 *
 * - 連線逾時 15 秒。受控下載把單次讀取等待設為最多 1 秒（[pollMs]），讀取會定期返回，
 *   藉此檢查使用者是否中斷、是否已 [stallMs]（預設 30 秒）沒收到任何資料、是否超過整體截止時間。
 *   不能靠關閉串流喚醒卡住的讀取：JDK 的 HttpInputStream.close() 會先把剩下的內容讀完，停滯時會一起卡住。
 * - 不使用 wake lock。
 */
class TransferControl(
    val stallMs: Long = 30_000L,
    /** 整體截止時間（epoch ms）；[Long.MAX_VALUE] 表示不限。 */
    @Volatile var deadlineMs: Long = Long.MAX_VALUE,
    private val isCancelled: () -> Boolean = { false },
    private val onProgress: ((Long, Long) -> Unit)? = null,
) {
    @Volatile private var lastActivity = System.currentTimeMillis()

    /** 單次讀取的等待上限（毫秒）。 */
    val pollMs: Int get() = stallMs.coerceIn(200L, 1000L).toInt()

    fun attach(c: HttpURLConnection) { lastActivity = System.currentTimeMillis() }
    fun detach() {}
    fun attachStream(s: InputStream) {}
    fun start() {}
    fun close() {}

    fun check() {
        if (isCancelled()) throw SaveCancelledException()
        val now = System.currentTimeMillis()
        if (now > deadlineMs) throw StallException("job time limit")
        if (now - lastActivity > stallMs) throw StallException()
    }

    fun progress(read: Long, total: Long) {
        lastActivity = System.currentTimeMillis()
        onProgress?.invoke(read, total)
    }

    /** 讀取；單次等待逾時時檢查中斷／停滯，未超過就繼續等。 */
    fun read(i: InputStream, buf: ByteArray): Int {
        while (true) {
            check()
            try {
                val n = i.read(buf)
                if (n > 0) lastActivity = System.currentTimeMillis()
                return n
            } catch (e: SocketTimeoutException) {
                check()
            }
        }
    }

    /** 把因中斷／停滯而造成的 IO 例外轉成對應的例外。 */
    fun rethrow(e: IOException): Nothing {
        if (isCancelled()) throw SaveCancelledException()
        if (e is StallException) throw e
        if (System.currentTimeMillis() > deadlineMs) throw StallException("job time limit")
        if (e is SocketTimeoutException) throw StallException("read timeout")
        check()
        throw e
    }
}
