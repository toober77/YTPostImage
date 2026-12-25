package com.github.toober77.ytpostimage

import android.app.Application

/** App 行程啟動（每個行程只會執行一次，早於任何 Activity／Service）。 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 在背景清掉上次行程留在 cacheDir/video_trim 的影片暫存檔（不影響這次行程使用中的檔案）
        VideoCache.startStartupCleanup(this)
    }
}
