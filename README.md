# YTPostImage（YouTube 社群貼文／IG／Threads／FB 貼文存圖）

分享或貼上 YouTube 社群貼文連結（**v1.3.0 起另有實驗性的 Instagram 貼文支援，v1.4.0 起 IG 也支援影片／Reels；v1.5.0 起另有實驗性的 Threads 貼文支援；v1.6.0 起另有實驗性的 Facebook 貼文支援**），一鍵把貼文**所有圖片以原尺寸**存到相簿（Pictures/YTPostImage）；IG 的影片存到「影片/YTPostImage」（Movies/YTPostImage）。不需登入、不需 API key。

## 需求
- Android 9（API 28）以上
- 需要網路連線

## 安裝
到 [Releases](https://github.com/toober77/YTPostImage/releases/latest) 下載 `YTPostImage-v1.9.0.apk` 安裝（需允許「安裝不明來源應用程式」）。

## 使用方式

整個 App 固定使用深色主題（不跟隨系統）。

**方式一：從 YouTube 分享（最快）**
1. 在 YouTube app 開啟社群貼文，按「分享」。
2. 在分享清單選 **YTPostImage**。
3. App 會自動讀取貼文並列出所有圖片縮圖（預設全選）。
4. 按「儲存 N 張」，圖片會存到「圖片/YTPostImage」。**全部存成功後 App 會自動關閉**（有任何失敗則不關，並顯示錯誤）。

**方式二：貼上連結**
1. 複製貼文連結（貼文右上 ⋮ →「複製貼文連結」）。
2. 開啟 YTPostImage，按右上角的「**貼上並抓圖**」：自動讀剪貼簿、填入輸入框並立刻開始抓圖，提示文字顯示在輸入框下方。
3. 也可以直接在輸入框手動輸入／貼上連結，按鍵盤的「前往／Enter」即開始抓圖。
4. 縮圖以**兩欄瀑布流**顯示，**保持每張圖原本的比例**（不裁成正方形），縮圖來源為 `=s1080`，比較大也比較清楚。點圖片可取消／重新選取（右上角打勾），按「全選／全不選」切換，再按「儲存」。

**儲存失敗時**：成功存好的圖會自動取消勾選，失敗的保持勾選，並說明原因（網路連線中斷／下載失敗／記憶體不足／套用編輯失敗／寫入相簿失敗）；儲存鈕會變成「重試失敗的 N 張」，不會重複存已成功的。只有**全部成功**才會自動關閉。

支援的連結格式（多餘的文字、`?si=` 之類追蹤參數都會自動忽略）：
- `https://www.youtube.com/post/<貼文ID>`
- `https://m.youtube.com/post/<貼文ID>`、`https://youtu.be/post/<貼文ID>`
- `https://www.youtube.com/channel/<頻道ID>/community?lb=<貼文ID>`、`https://www.youtube.com/@handle/community?lb=<貼文ID>`
- 直接貼貼文 ID（`Ugk…`）

## Instagram 貼文（實驗性）

v1.3.0 起可貼上或從 Instagram 分享 IG 貼文連結，App 會**自動判斷是 YouTube 還是 IG**，後續縮圖、編輯、儲存、重試、自動關閉都和 YouTube 完全相同。

- 支援的連結：`instagram.com/p/<代碼>`、`/reel/<代碼>`、`/tv/<代碼>`、`/<使用者>/p/<代碼>/`，含或不含 `www.`、`m.`，後面的 `?igsh=…` 等參數會自動忽略。
- 檔名：`ig_<代碼>_<序號>.<副檔名>`（YouTube 仍是 `<貼文ID>_<序號>.<副檔名>`），圖片存到「圖片/YTPostImage」，影片存到「影片/YTPostImage」，檔名規則相同（影片副檔名 `.mp4`）。
- 輪播貼文（多張）會抓到全部照片，通常是 1440 寬（最大約 2160×2700）的原尺寸；**輪播中的影片也會一起抓**（v1.4.0 起），順序與編號和照片一起排。
- **Reels／純影片貼文（v1.4.0 起支援，實驗性）**：從 embed 頁的 `contextJSON` 取出 `video_url` 下載 mp4。拿到的是 IG 提供的 progressive 版本（影像 H.264＋聲音 AAC 合在同一個檔案），直式 Reels 多半是 720×1280，不是 1080p。只有在頁面中找不到 `video_url` 時才會顯示找不到影片的說明。
- 影片縮圖使用封面圖並在中央顯示播放圖示，**影片沒有編輯按鈕**（裁切／旋轉只適用圖片）。
- 影片以**串流方式直接寫入相簿**（不把整檔放進記憶體），下載中會顯示已下載的 MB 數；失敗時不會留下半成品。
- 私人、已刪除或被 IG 擋下的貼文會顯示「IG 擋下來了，或這篇是私人／已刪除貼文（IG 功能為實驗性）」。
- 運作方式：讀取公開的 `https://www.instagram.com/p/<代碼>/embed/captioned/` 頁面（User-Agent 為 `YTPostImage/1.6`，不偽裝成瀏覽器或搜尋引擎），輪播從頁面內的 `contextJSON` 取出每張圖的原尺寸網址與影片的 `video_url`，單張照片讀 `<img class="EmbeddedMediaImage">`。
- ⚠️ IG 的圖片網址是**帶簽章、幾天內過期**的，所以抓完請立刻儲存（過期後重新按「貼上並抓圖」即可）。
- ⚠️ 這是**實驗性**功能：IG 可能隨時改版、限流或封鎖，導致無法使用，之後可能需要更新 App。

## Threads 貼文（實驗性）

v1.5.0 起可貼上或從 Threads app 分享 Threads 貼文連結，App 會自動判斷是 YouTube、IG 還是 Threads；縮圖、選取、儲存、重試、自動關閉都相同。

- 支援的連結：`threads.com/@使用者/post/<代碼>`、`threads.net/@使用者/post/<代碼>`（後面可接標題 slug、`?xmt=…` 等參數，會自動忽略）、`threads.com/t/<代碼>`，以及 Threads app「分享 → 複製連結」產生的短連結 `threads.com/share/<token>`（會先跟隨轉址找到正式貼文；失敗時提示改用貼文本身的連結）。
- 運作方式：讀取公開的官方 embed 頁 `https://www.threads.com/@x/post/<代碼>/embed`（User-Agent 為 `YTPostImage/1.6`，不需登入、不偽裝成瀏覽器或爬蟲）。
- **只抓這則貼文本身的媒體**：如果連結是「回覆」或串文的續篇，embed 頁會把上方的原貼文／前一篇一起顯示；App 只取目標貼文那一塊，不會抓上方貼文的圖。引用的貼文（quote）也不會抓。
- 圖片存到「圖片/YTPostImage」，影片存到「影片/YTPostImage」，檔名 `th_<代碼>_<序號>.<副檔名>`，順序與編號依貼文中的排列（圖影混合輪播也照順序）。
- 目標貼文沒有圖片或影片（例如純文字回覆）時顯示「這則 Threads 貼文沒有圖片或影片」。
- ⚠️ embed 頁提供的影片畫質不一定是最高畫質（實測有 360p、720p 等）；縮圖左下角的解析度徽章會顯示實際會存下來的影片畫質。
- ⚠️ 圖片／影片網址帶簽章、會過期（影片約 1～4 天），抓完請立刻儲存。
- ⚠️ 這是**實驗性**功能：Threads 改版可能讓解析失效。

## Facebook 貼文（實驗性，v1.6.0）

可貼上或從 Facebook app 分享 FB 貼文／影片連結，App 會自動判斷是 YouTube、IG、Threads 還是 FB；縮圖、選取、儲存、重試、自動關閉、影片播放按鈕、第一幀縮圖、解析度徽章都沿用原本的流程。

- 支援的連結：
  - 貼文：`facebook.com/<專頁>/posts/<id>`、`/<專頁>/posts/<文字slug>/<id>`（會自動去掉 slug）、pfbid 形式 `…/posts/pfbid0…`
  - 影片：`/<專頁>/videos/…/<id>`、`/reel/<id>`、`/watch/?v=<id>`
  - 相片：`/photo/?fbid=<id>`、`/photo.php?fbid=<id>`、`/<專頁>/photos/…/<id>`（透過 embed 找到所屬貼文，存的是那則貼文的圖片）
  - `permalink.php?story_fbid=…`、`story.php?story_fbid=…`
  - FB app 的分享短連結 `facebook.com/share/p|v|r/<token>` 與 `fb.watch/<token>`：先跟隨轉址（最多 5 次）；轉到登入頁或超過上限（fb.watch 未登入是登入轉址迴圈）時顯示「這個 FB 連結需要登入或不是公開貼文，無法抓取。」
  - `m.facebook.com`、`web.facebook.com`、`mbasic.facebook.com` 會改成 `www.facebook.com` 再試（m. 版未登入會被導到登入頁）。
- 運作方式：讀取官方 embed `https://www.facebook.com/plugins/post.php?href=<網址>`（User-Agent 為 `YTPostImage/1.6`，不需登入、不帶 cookie、不用 GraphQL、不偽裝成瀏覽器或爬蟲）。
  - 多圖：embed 內 ld+json 的 ImageObject，依順序；這是約 960 短邊的版本。
  - 單張／第 1 張原尺寸：再讀貼文頁的 `og:image`，只拿掉 `ctp` 參數（通常是長邊 2048）。多圖時，只有 og:image 與 embed 第 1 張是同一個圖片檔（檔名相同）才用它取代第 1 張；其他張維持 embed 的 960。
  - 影片：embed 內的 `hd_src`（progressive mp4，含聲音；沒有時用 `sd_src`）。FB embed 的 hd 最多 720p。
  - 數字貼文 ID 取自 embed 內的 `S:_I<專頁>:<貼文>`（pfbid、相片連結也因此能得到數字 ID）。
- 貼文超過 5 張時，embed 最多只列 5 張；embed 畫面上的「+N」／「還有 N 張」會被讀出來，狀態列加上「（FB 只提供前 5 張，其餘 N 張無法取得）」。
- 檔名 `fb_<id>_<序號>.<副檔名>`：圖片貼文用數字貼文 ID，影片／Reel 用影片 ID。圖片存到「圖片/YTPostImage」，影片存到「影片/YTPostImage」。
- 部分影片因版權無法嵌入，顯示「這段 FB 影片因版權限制無法嵌入，無法下載」。
- ⚠️ 相片連結（`photo/?fbid=`）會存它所屬貼文的圖片：如果那是多圖貼文，會列出該貼文可取得的所有圖片，不只那一張。
- ⚠️ 圖片／影片網址帶簽章、會過期（約 4～5 天），抓完請立刻儲存。
- ⚠️ 只支援公開貼文；私人、好友限定、社團貼文無法抓取。這是**實驗性**功能：FB 改版可能讓解析失效。

## 影片解析度徽章（v1.5.0）

IG 與 Threads 的影片縮圖左下角會顯示小徽章，例如「720p」，代表**實際會存下來的影片檔**的畫質（取短邊，例如 720×1280 與 1280×720 都是 720p；718×1276 這類只差幾 px 的會顯示 720p，608×1080 則照實顯示 608p）。
- 解析度是從影片檔本身讀出來的：在背景用 HTTP Range 只讀影片開頭 256KB（MP4 的索引 `moov` 在檔案前面），解析 `tkhd`／`stsd` 的寬高，並考慮旋轉 90°／270°；讀不到時改用系統的 MediaMetadataRetriever；都失敗就不顯示徽章。不會用網頁上的尺寸資料（可能和實際檔案不同）。
- 圖片縮圖不加徽章。

## 影片預覽播放與第一幀縮圖（v1.5.1）

- 影片縮圖中央的**播放按鈕可以點**：點了會開啟 App 內的預覽播放器，**不會**切換選取狀態。播放按鈕的觸控範圍約 64dp；點縮圖其他地方仍然是選取／取消選取；圖片右下角的編輯鈕不變。
- **預覽播放器**：深色全畫面，直接串流播放該影片網址。下方有播放／暫停、進度拖拉條、時間；左上 ✕ 關閉（返回鍵也可）。載入中顯示轉圈與「載入影片中…」，播放失敗顯示「無法播放這部影片（網址可能已過期，請回到上一頁重新抓取）。」。預覽播放不會改變選取或儲存的內容。
- **第一幀縮圖**：Threads 影片在 embed 頁沒有封面，App 會在背景從影片網址擷取第一幀（約 0.1 秒處）當縮圖，並依第一幀的比例顯示；還沒好或失敗時維持深灰底。IG 影片仍用原本的封面，封面缺少或下載失敗時也改用第一幀。同時最多擷取 2 個，結果放在原本的縮圖記憶體快取內。

## 編輯圖片（裁切／旋轉）

點縮圖**右下角的鉛筆按鈕**進入全螢幕編輯（會載入 `=d` 原尺寸圖）：
- **裁切**：拖曳裁切框移動，拖角落（自訂比例時也可拖邊）縮放。比例按鈕：**9:16**、**2:3**、**自訂**；選「自訂」時框可自由調整，也可在 `W:H` 欄位輸入比例（例如 `16:9`、`1:1`、`4/5`、`0.75`）。
- **旋轉**：`⟲ 90°`／`⟳ 90°` 按鈕，下方滑桿可 ±45° 微調（0.1° 為單位）；**歸零**會把旋轉全部回到 0°；**重設**把裁切框重設為（目前比例的）最大置中框。裁切框一定在圖片範圍內，微調角度時不會出現空白角落。
- **完成**保留編輯，**取消**放棄。完成後**縮圖會直接顯示編輯後的樣子**（連比例也一起改變），並在左下角顯示「已編輯」；再次點鉛筆可接續上次的編輯狀態。若編輯回到「沒有變更」，縮圖會恢復成原圖。
- 儲存時，有編輯的圖片會以**原圖解析度**套用旋轉＋裁切再存（JPEG 品質 95；PNG／GIF 來源存成 PNG，GIF 只取第一格）；沒編輯的圖片仍存原始位元組。檔名不變：`<貼文ID>_<序號>.<副檔名>`。
- 超大圖若記憶體不足，會自動降一級解析度並在訊息中提示。

## 影片時間裁切（v1.8.0）
- IG／Threads／FB 的影片縮圖右下角也有鉛筆按鈕，點了進入「裁切影片」編輯器；中央的播放按鈕照舊可預覽播放。已裁切的影片左上角會顯示「已裁切 N.N 秒」。
- 開啟編輯器時會先把影片下載到 App 快取（顯示下載進度，可按返回或「取消」離開）。同一支影片再次進入編輯器、以及之後按「儲存」時都會重用這個快取，不會重複下載；載入新貼文時會清掉舊的影片快取。
- 編輯器會掃描影片的關鍵幀（不解碼畫面），時間軸上畫出關鍵幀刻度。起點與終點把手只會停在關鍵幀上（終點也可以停在影片結尾），而且起點一定在終點之前。拖曳把手時預覽會立刻跳到該處的畫面。
- 「▶ 播放」只播放選取的區間，到終點就停。「重設」回到完整影片；「取消」放棄這次的調整；「完成」只記住裁切範圍，不會寫入相簿。離開後再進來會還原上次的把手位置，儲存前都可以再調整。
- 按「儲存」時才真正裁切：用 MediaExtractor＋MediaMuxer 直接複製影音資料（不重新編碼，畫質不變），保留音訊與旋轉資訊。因為是無損裁切，起點會落在所選的關鍵幀。沒裁切的影片照舊直接串流存檔（若編輯器已下載過則直接用快取）。裁切後的影片一樣存到「影片/YTPostImage」，檔名不變。
- 無損裁切的實際起點一定是關鍵幀；若影片的關鍵幀間隔很長，可選的裁切位置就比較少。

## 檢查更新（v1.9.0，只有 github 版本）
- 以下功能只包含在 GitHub Releases 發布的 `github` 版本；`play` 版本完全不含檢查更新、更新按鈕／紅點與 `REQUEST_INSTALL_PACKAGES` 權限（見「發行版本（flavors）」）。
- **不打擾**：不會自動跳出更新視窗；從其他 App 的分享選單進入時**完全不檢查**更新，不會影響抓圖與儲存。
- 從桌面圖示正常開啟主畫面時，在背景靜默查詢 GitHub 最新版本（`https://api.github.com/repos/toober77/YTPostImage/releases/latest`），每 24 小時最多一次；查詢失敗會安靜略過，不顯示錯誤。
- 發現較新版本時，只在主畫面右上角的「檢查更新」圖示顯示小紅點。點這個圖示會開啟深色的更新視窗，顯示目前版本與最新版本，並提供手動「檢查更新」；有新版時另有「下載並安裝」。
- 只有你主動按「下載並安裝」才會下載新版 APK（顯示進度，可取消，取消或失敗會刪掉半成品）。下載完成後透過 FileProvider 喚起系統安裝畫面，由你確認安裝。
- 若尚未允許 YTPostImage「安裝未知應用程式」，會先引導到系統設定開啟；開啟後回到 App 會自動繼續安裝。
- 啟動時會清掉快取中殘留的舊更新 APK。

## 運作方式
1. 把連結正規化成 `https://www.youtube.com/post/<id>`，用桌面瀏覽器的 User-Agent 與 `Accept-Language` 抓貼文頁（附 `SOCS`/`CONSENT` cookie 避開歐盟同意頁）。
2. 從頁面內貼文的 `backstageAttachment`（`backstageImageRenderer`／`postMultiImageRenderer`）取出圖片網址（`yt3.ggpht.com/<圖片ID>`），依圖片 ID 去重；排除頻道／留言者頭像。若找不到，依序退回 JSON-LD、全頁比對、`og:image`。
3. 把網址尾端的尺寸／裁切參數（例如 `=s1536-c-fcrop64=…`）換成 `=d` 取得未裁切的原圖；失敗再試 `=s0`。
4. 以 MediaStore 存到「圖片/YTPostImage」，檔名 `<貼文ID>_<序號>.<副檔名>`，副檔名依伺服器回傳的 Content-Type（jpg / png / webp / gif）。

Android 10 以上不需要任何儲存權限；Android 9 會在第一次儲存時要求「儲存空間」權限。

## 背景儲存（v1.7.0）
- 按「儲存」後，儲存工作改由前景服務（foreground service，類型 dataSync）執行，App 退到背景或切到其他 App 也會繼續存。
- 儲存中會浮出深色進度對話框：顯示「第 n/總數 個：檔名」、已下載大小／總大小與百分比（總大小未知時只顯示已下載），以及「中斷」按鈕。轉螢幕、退到背景再回來都會重新顯示。通知列也有進度通知與「中斷」動作。
- 按「中斷」：已存好的檔案保留；正在下載的半成品會清掉（刪除 MediaStore 的 pending 項目或暫存檔）。提示「已中斷，已儲存 N 個檔案」，畫面不自動關閉，狀態區列出已儲存與未儲存的檔案；未儲存的保持勾選可再存。
- 存完會用 toast 提示結果，App 在背景時也會跳。全部成功時畫面會關閉（在背景時也會關閉，回來不會再出現）。
- 網路停滯保護：連線逾時 15 秒；下載中連續 30 秒沒收到任何資料，該檔標為「下載逾時」失敗、清掉半成品並繼續下一個；單次工作最長 2 小時。不使用 wake lock。逾時的檔案會在 toast 與狀態區以「N 個逾時失敗」標示。
- 若 App 在背景時有檔案失敗（含逾時、部分成功），會另外發一則「儲存結果」通知（例如標題「已存 3 個，2 個失敗」，內文「1 個下載逾時、1 個下載失敗」），與進度通知分開，服務結束後仍保留。點通知會開啟 App 並顯示每個檔案的結果（已儲存／失敗原因／中斷未儲存）；結果存在 App 內部的小 JSON 檔，原本的畫面已關閉也能顯示。App 在前景時失敗只在畫面狀態區顯示，不發通知。
- Android 13 以上在第一次儲存時請求一次通知權限；拒絕後不再詢問，儲存照常進行，只是看不到通知（仍有 toast）。
- 新增權限：`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`POST_NOTIFICATIONS`。
- `REQUEST_INSTALL_PACKAGES`（v1.9.0，只有 `github` 版本）：只在你主動按「下載並安裝」後，用來喚起系統安裝畫面安裝新版 APK；不會自動安裝。`play` 版本沒有這個權限。

## 已知限制
- ⚠️ **這是解析 YouTube 網頁**，不是官方 API。YouTube 改版（頁面結構或圖片網址格式變動）可能讓解析失效，此時 App 會顯示「YouTube 版面已變動導致無法解析」，需要更新 App。
- 只支援公開貼文；會員專屬、已刪除或私人貼文會顯示找不到。
- YouTube 貼文只存圖片；貼文內的影片、投票不會下載。
- GIF 貼文會存成原始 GIF（檔案可能很大）。
- 歐盟地區若仍被導到同意頁，會提示先用瀏覽器開啟 YouTube 並同意。

## 自行編譯
需要 JDK 17 與 Android SDK（platform 35）。
```sh
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew testGithubDebugUnitTest testPlayDebugUnitTest
```

## 發行版本（flavors）
專案用 Gradle `productFlavors`（dimension `distribution`）分成兩個發行版本，套件名都是 `com.github.toober77.ytpostimage`（不加 `applicationIdSuffix`）：
- **`github`**（`app/src/github/`）：GitHub Releases 用。包含 App 內的 GitHub 檢查更新（靜默檢查、右上角按鈕與小紅點、下載並安裝）、更新用的 FileProvider，以及 `REQUEST_INSTALL_PACKAGES` 權限（宣告在 `app/src/github/AndroidManifest.xml`）。GitHub 更新相關測試在 `app/src/testGithub/`。
- **`play`**（`app/src/play/`）：日後上 Google Play 用。以空實作取代更新功能，完全不含自我更新程式、更新 UI、更新用 FileProvider 與 `REQUEST_INSTALL_PACKAGES` 權限。play 版本的檢查測試在 `app/src/testPlay/`。
- 共用程式在 `app/src/main/`，共用測試在 `app/src/test/`。`INTERNET` 權限兩個版本都需要（抓貼文與媒體），保留在 `app/src/main/AndroidManifest.xml`。

```sh
# GitHub Release APK（簽章後輸出 app/build/outputs/apk/github/release/app-github-release.apk）
./gradlew assembleGithubRelease
# Google Play AAB（輸出 app/build/outputs/bundle/playRelease/app-play-release.aab）
./gradlew bundlePlayRelease
# 單元測試（兩個版本）
./gradlew testGithubDebugUnitTest testPlayDebugUnitTest
```
單元測試（`app/src/test`）：
- `PostParserTest`：網址正規化、用兩份真實貼文 HTML 快照（單張、多張）測圖片擷取、尺寸後綴改寫。
- `InstagramParserTest`：IG 連結格式、平台判斷、用真實 embed 頁快照（橫向輪播、直向輪播、單張照片、Reels、單支影片、混合輪播）測解析，另有合成資料測「影片沒有 video_url 時略過」與各種跳脫格式。
- `FacebookParserTest`／`FacebookRedirectTest`：FB 連結格式（含 slug 去除、m./web. 正規化、分享短連結、fb.watch）、用真實 embed／貼文頁快照測單張、多圖（5 張、7 張只列 5 張）、影片、Reel、版權無法嵌入、貼文無法取得、相片→所屬貼文、pfbid→數字 ID；本機伺服器測轉址跟隨、登入牆與轉址上限。
- `EditMathTest`：裁切框／旋轉／比例解析等純數學。
- `SaveErrorsTest`：儲存失敗原因分類。
- `UiRobolectricTest`：用 Robolectric（NATIVE 繪圖，無頭環境）檢查主畫面（縮圖保持比例、鉛筆按鈕、點選切換）、編輯後縮圖、編輯器、旋轉＋裁切的實際像素結果、儲存後自動關閉／部分失敗後重試、IG 影片串流存到 Movies/YTPostImage（IS_PENDING、失敗刪除 pending）、混合輪播的影片縮圖（播放圖示、無編輯鈕）；截圖輸出到 `app/build/screens/`。
連真實 YouTube 的實測（預設略過）：
```sh
YTPOST_LIVE="UgkxruCFoMbuqHeiXLzDnT2c3GPDomU4aju5,Ugkx…" ./gradlew testDebugUnitTest --tests '*LiveCheckTest*' -i
```

## 簽章
`app/build.gradle.kts` 預設讀取 `/workspace/keys/ytpostimage-signing.properties`
（可用環境變數 `YTPOSTIMAGE_SIGNING_PROPS` 指定其他路徑），內容：
```
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```
也可用 `YTPOSTIMAGE_STORE_FILE`、`YTPOSTIMAGE_STORE_PASSWORD`、`YTPOSTIMAGE_KEY_ALIAS`、`YTPOSTIMAGE_KEY_PASSWORD` 環境變數。
沒有簽章設定時 release APK 會是未簽章版本。keystore 請勿提交到 repo。

## 版本
- **v1.9.0**：不打擾的 App 內檢查更新。從分享選單進入不檢查；正常開啟主畫面時背景靜默查 GitHub 最新版本（每天最多一次，失敗安靜略過），有新版只在右上角「檢查更新」圖示顯示小紅點。點圖示可看目前版本與最新版本、手動「檢查更新」，有新版時可「下載並安裝」：顯示下載進度（可取消），再喚起系統安裝畫面；未允許「安裝未知應用程式」時先引導開啟，回來後自動繼續安裝。啟動時清理殘留的舊更新 APK。
- **v1.8.0**：影片時間裁切（無損、吸附關鍵幀）。影片縮圖右下角新增鉛筆按鈕進入「裁切影片」編輯器，中央播放按鈕不變；已裁切的影片顯示「已裁切 N.N 秒」。編輯器先下載影片到快取並掃描關鍵幀，雙把手只能停在關鍵幀（終點可停在結尾），拖曳時即時預覽，可播放選取區間。「完成」只記住範圍，按「儲存」時才用 MediaExtractor＋MediaMuxer 無損裁切並保留音訊與旋轉資訊；編輯器下載的快取會在儲存時重用。
- **v1.7.0**：儲存改在前景服務執行，App 退到背景仍繼續存，存完在背景也會跳 toast。儲存中浮出進度對話框（第幾個檔案、檔名、已下載／總大小與百分比、「中斷」；中斷保留已存好的檔案並清掉半成品）。網路停滯 30 秒視為逾時失敗並繼續下一個。背景時有檔案失敗會發「儲存結果」通知，點開可看每個檔案的結果。Android 13+ 第一次儲存時請求一次通知權限。
- **v1.6.1**：修正影片預覽播放器的按鈕（關閉、播放／暫停、進度條、時間）在 Android 15 edge-to-edge 下被狀態列／導航列蓋住的問題：控制項放在獨立覆蓋層，依系統列＋螢幕缺口 insets 加 padding，影片本身維持滿版黑底。主畫面與編輯畫面改用相同方式處理系統列與鍵盤 insets（鍵盤打開時底部按鈕／自訂比例輸入框保持可見）。三個畫面都明確採 edge-to-edge，狀態列／導航列透明、圖示白色（深色主題）。
- **v1.6.0**：新增實驗性 Facebook 貼文支援（圖片＋影片／Reels；`facebook.com` 的貼文、影片、Reel、watch、相片、permalink／story、app 分享短連結 `/share/p|v|r/`、`fb.watch`；`m.`／`web.` 轉成 `www.`）。多圖取官方 embed 的 ld+json（最多 5 張，超過時提示其餘張數），單張與多圖第 1 張改用貼文頁 og:image（去掉 `ctp`）的原尺寸；影片用 embed 的 `hd_src`。檔名 `fb_<id>_<序號>`。IG／Threads／FB 的 User-Agent 統一為 `YTPostImage/1.6`。YouTube、IG、Threads 行為不變。
- **v1.5.1**：影片縮圖中央的播放按鈕改為可點，開啟 App 內預覽播放器（播放／暫停、進度條、關閉；載入中轉圈；失敗顯示中文錯誤），點播放不會切換選取。Threads 影片（以及沒有封面的 IG 影片）在背景擷取第一幀當縮圖。其他行為不變。
- **v1.5.0**：新增實驗性 Threads 貼文支援（圖片＋影片；`threads.com`／`threads.net` 的 `/@使用者/post/<代碼>`、`/t/<代碼>`、app 分享短連結 `/share/<token>`；只取目標貼文、不抓上方貼文或引用貼文的媒體；檔名 `th_<代碼>_<序號>`）。IG 與 Threads 的影片縮圖左下角顯示解析度徽章（例如「720p」，從實際影片檔頭讀取）。「找到 N 張」在含影片時改為「找到 N 張圖片、M 個影片」／「找到 M 個影片」。IG／Threads 的 User-Agent 改為 `YTPostImage/1.5`。YouTube 行為不變。
- **v1.4.0**：IG 支援下載影片（實驗性）：Reels、單支影片貼文、輪播中的影片都會抓出 mp4，存到「影片/YTPostImage」（`ig_<代碼>_<序號>.mp4`）；影片縮圖顯示封面＋播放圖示，沒有編輯鈕；影片以串流寫入，下載中顯示 MB 進度。IG 的 User-Agent 改為 `YTPostImage/1.4`。YouTube 行為不變。
- **v1.3.1**：全部儲存成功後立刻跳出提示並關閉畫面（不再等 1 秒）；失敗時仍不自動關閉。
- **v1.3.0**：新增實驗性 Instagram 貼文支援（`/p/`、`/reel/`、`/tv/`，自動判斷平台，檔名 `ig_<代碼>_<序號>`）；輸入框提示改為「YouTube 社群貼文或 IG 貼文」。YouTube 行為與介面不變。
- **v1.2.0**：縮圖改為兩欄瀑布流並保持原圖比例（`=s1080` 更清楚）；編輯完成後縮圖直接顯示編輯結果；「貼上並抓圖」移到右上；每張縮圖右下角加鉛筆編輯鈕（取消長按）；儲存部分失敗時自動取消已成功的勾選、按鈕變「重試失敗的 N 張」，錯誤訊息改為中文原因。
- **v1.1.0**：永遠深色主題；「貼上」與「抓圖」合併為一個按鈕、提示放右側、版面更緊湊（輸入框按 Enter 也會抓圖）；全部儲存成功後自動關閉；長按縮圖進入裁切（9:16／2:3／自訂比例）與旋轉（±90°、微調、歸零）編輯，儲存編輯後的原解析度版本。
- **v1.0.0**：第一版。分享／貼上連結、縮圖格選取、原尺寸存圖。
