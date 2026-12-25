package com.github.toober77.ytpostimage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 一個要儲存的項目。[index] 是它在貼文中的索引（檔名序號＝index+1）；[edit] 是按下儲存當下的編輯狀態快照。 */
class SaveItem(val index: Int, val image: PostImage, val edit: EditState?, /** 影片裁切快照（v1.8.0）。 */ val trim: TrimSpec? = null)

/** 一次儲存工作（v1.7.0）。放在行程內的 [SaveJobs]，不經 Intent 傳遞。 */
class SaveJob(val id: Long, val prefix: String, val items: List<SaveItem>, val fromShare: Boolean)

/** 單一檔案的結果。 */
data class FileOutcome(
    val index: Int,
    val name: String,
    val video: Boolean,
    val saved: Boolean,
    /** 失敗原因；中斷而未處理的為 null 且 saved=false 且 notAttempted。 */
    val reason: FailReason?,
    val notAttempted: Boolean = false,
)

/** 一次儲存工作的結果。 */
data class SaveResult(
    val jobId: Long,
    val prefix: String,
    val cancelled: Boolean,
    val files: List<FileOutcome>,
    val lowRes: Int,
    val finishedAt: Long = System.currentTimeMillis(),
) {
    val savedCount get() = files.count { it.saved }
    val savedVideos get() = files.count { it.saved && it.video }
    val failed get() = files.filter { !it.saved && !it.notAttempted }
    val failedCount get() = failed.size
    val timeoutCount get() = failed.count { it.reason == FailReason.TIMEOUT }
    val allOk get() = !cancelled && failedCount == 0 && files.all { it.saved }
}

object SaveJobs {
    private val jobs = HashMap<Long, SaveJob>()
    private var seq = System.currentTimeMillis()
    @Synchronized fun put(job: SaveJob) { jobs[job.id] = job }
    @Synchronized fun get(id: Long): SaveJob? = jobs[id]
    @Synchronized fun remove(id: Long) { jobs.remove(id) }
    @Synchronized fun nextId(): Long = ++seq
}

/** 最後一次儲存結果的持久化（小 JSON 檔），讓結果通知在原本的畫面結束後仍能顯示結果。 */
object SaveResultStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_save_result.json")

    @Synchronized fun save(ctx: Context, r: SaveResult) {
        val o = JSONObject()
        o.put("jobId", r.jobId)
        o.put("prefix", r.prefix)
        o.put("cancelled", r.cancelled)
        o.put("lowRes", r.lowRes)
        o.put("finishedAt", r.finishedAt)
        val arr = JSONArray()
        for (f in r.files) {
            arr.put(JSONObject().apply {
                put("index", f.index); put("name", f.name); put("video", f.video); put("saved", f.saved)
                put("reason", f.reason?.name ?: JSONObject.NULL); put("notAttempted", f.notAttempted)
            })
        }
        o.put("files", arr)
        val tmp = File(ctx.filesDir, "last_save_result.json.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file(ctx))) { file(ctx).writeText(o.toString()); tmp.delete() }
    }

    @Synchronized fun load(ctx: Context): SaveResult? = try {
        val f = file(ctx)
        if (!f.exists()) null else fromJson(f.readText())
    } catch (_: Exception) { null }

    fun fromJson(text: String): SaveResult {
        val o = JSONObject(text)
        val arr = o.getJSONArray("files")
        val files = ArrayList<FileOutcome>()
        for (i in 0 until arr.length()) {
            val x = arr.getJSONObject(i)
            val reason = if (x.isNull("reason")) null else FailReason.valueOf(x.getString("reason"))
            files.add(FileOutcome(x.getInt("index"), x.getString("name"), x.getBoolean("video"), x.getBoolean("saved"), reason, x.optBoolean("notAttempted")))
        }
        return SaveResult(o.getLong("jobId"), o.optString("prefix"), o.getBoolean("cancelled"), files, o.optInt("lowRes"), o.optLong("finishedAt"))
    }
}
