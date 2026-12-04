# V2.1 本學期期末展示前最終修正（F1–F6）結案報告

- 日期：2026-12-04（台灣時間）
- 分支：`feature/v2-client-integration`（只在本機，未 Push、未 Merge）；本輪基準 `06f48d0`，Main 基準 `d89b8bf`
- 前一份結案報告：[`v2_1_client_batch_closing_report.md`](v2_1_client_batch_closing_report.md)（§10-1、§10-2、§10-3 已由本輪處理）
- 操作指南：[`LOCAL_END_TO_END_TEST_GUIDE.md`](LOCAL_END_TO_END_TEST_GUIDE.md)
- 證據：[`v2_1_final_fix_evidence/`](v2_1_final_fix_evidence/)

## 1. 完成狀態

| 項目 | 狀態 | 一句話 |
|---|---|---|
| F1 多項檢查同時進行的動態重排缺陷 | PASS | 單調遞增的場次模擬時間；反向與交錯完成後都能重排；修正前測試失敗（REPLAN_FAILED／INPUT_INVALID）、修正後通過 |
| F2 統一啟動腳本 | PASS | 沿用 `tools\Start-IntegratedSchedulingDemo.ps1`，新增 `Stop-IntegratedSchedulingDemo.ps1`；10／100 人實測都經由它啟動 |
| F3 Android 模擬器寫入與跨端連線 | 自動化 PASS（15／15）／畫面操作人工待驗收 | 從模擬器內部經 10.0.2.2 實際執行 P2／P3／P5／P6；不需要修改後端 |
| F4 完整回歸與 100 人驗證 | PASS | Python 496、Java 1,534（0 失敗）、Web 319＋建置、App 58／70＋APK；10 人 38／38、100 人 38／38 |
| F5 本機操作指南 | PASS | `LOCAL_END_TO_END_TEST_GUIDE.md` |
| F6 Git 與整合準備 | PASS（未 Push、未建立 PR） | 本輪 6 個提交；PR 說明在 [`v2_1_pr_description.md`](v2_1_pr_description.md) |

## 2. F1：動態重排缺陷

### 2.1 根本原因

展示環境沒有真實時鐘（A2 設計），完成時間記為「該項的計畫結束時間」。重排的截止時間 `replanAtSec` 取「最後**收到**的那筆完成」的時間。兩項同時進行、先完成計畫較晚結束的那項（420 秒）、再完成較早的（285 秒）時：

1. 完成紀錄的時間倒退（420 → 285）；
2. 截止時間變成 285，但歷史裡有一筆 420 的觀測，晚於截止時間；
3. Java 輸入檢查（`DynamicReplanFlow`）與 Python 契約（`dynamic_contract.py`：`observedAtSec ≤ replanAtSec`）都判定 `INPUT_INVALID`，狀態變 `REPLAN_FAILED`，受檢者端停止顯示下一站，P5 回 422。

另外歷史中的 `actualStartSec` 一律用計畫開始時間，不是實際記錄的開始時間。

### 2.2 三個方案的比較

| 方案（前一份報告 §10-1） | 結論 | 理由 |
|---|---|---|
| (a) 單調遞增的場次模擬時間 | **採用** | 時間由伺服器在同一把鎖內決定，順序固定、可重現；準時的檢查仍與 A2 完全相同（計畫開始／計畫結束），既有測試的時間斷言不必修改；不動求解器、Java 驗算、目標函數與硬限制 |
| (b) 以場次開始為基準的伺服器實際經過時間 | 不採用 | 展示只跑幾分鐘、計畫是數小時，每項檢查會變成幾秒、全部擠在場次開頭；工作人員連按兩下就會違反 30 秒的先後間隔硬限制；結果不可重現，測試無法固定 |
| (c) 延後重排時以最晚完成時間整理歷史 | 不採用 | 需要改寫已完成紀錄的時間，違反「不得任意修改已完成的檢查紀錄」 |

### 2.3 模擬時間機制

`IntegratedDemoService` 保存一個場次模擬時鐘 `simulatedNowSec`（從場次 epoch 起算的秒數），只會往前：

- **開始**：`max(計畫開始, 場次時鐘, 先後限制下限)`。先後限制下限＝已完成前置項目的結束時間＋`minLagSec`（直接讀 fixture 的硬限制，不修改）。
- **完成**：`max(計畫結束, 實際開始＋計畫時長, 場次時鐘, 先後限制下限)`，且一定晚於開始（store 原本就要求）。
- 每個被 store 接受的事件都把時鐘推到該時間；重啟時由 store 裡的開始與完成紀錄恢復。
- P2／P3 在展示服務的鎖內重新決定時間，兩個同時送出的請求也不會記錄成倒退的順序；回應的 `actualSec` 是實際記錄的值。WS2 走同一套規則；WS2 完成一項先以 P2 開始的檢查時沿用已記錄的開始時間。
- 重排截止時間＝所有完成紀錄中最晚的時間；歷史的 `actualStartSec` 改用記錄的開始時間。
- Oracle 模式不提供模擬時間，行為不變。

三種時間的區分：

| 名稱 | 意義 | 出現在 |
|---|---|---|
| 預計時間（plan） | 求解器排定的 `startSec`／`endSec` | 排程、下一站、`plannedSlot` |
| 模擬時間（synthetic event time） | 展示環境記錄開始／完成的場次時間，**不是臨床量測值** | P2／P3 回應 `actualSec`、P1／P4 的 `startedSec`／`completedSec`、重排歷史 |
| 伺服器時間（wall clock） | 伺服器真實經過時間 | U2 求解進度的經過秒數、HTTP Date |

例：10 人場次 P001 的 2000（計畫結束 420 秒）與 P002 的 2012（計畫結束 285 秒）同時進行，先完成 2000 再完成 2012 → 記錄 2000 完成 420、2012 完成 420（不再是 285），截止時間 420，重排成功。

### 2.4 驗收

| 情境 | 驗證方式 | 結果 |
|---|---|---|
| 單一受檢者正常開始與完成 | `IntegratedDemoPlanStoreRealFlowTest`、`IntegratedDemoTest`（既有，未修改） | PASS |
| 兩位同時進行、依預計結束順序完成 | `completionsInPlannedEndOrderKeepThePlannedTimes`：時間與計畫完全相同 | PASS |
| 反向順序完成 | 單元測試＋`IntegratedDemoConcurrentCompletionRealFlowTest`（真實求解）＋10／100 人實測 | PASS |
| 三位以上交錯完成 | `threeVisitsCompletingInterleavedKeepOneOrderedTimeline`＋真實求解測試＋實測 4b／5b | PASS |
| 進行中禁止 P5、延後自動重排 | 真實求解測試、實測「8」 | PASS（`WORK_IN_PROGRESS`、`replanPending`） |
| 重複送出完成 | 單元測試、真實求解測試、實測「4 重複送出」 | REPLAYED（時間相同）／ALREADY_COMPLETED |
| 舊排程版本操作 | 單元測試、真實求解測試、實測「3 過期 revision」 | STALE_PLAN |
| 重排後保留已完成紀錄 | 真實求解測試比對 P1 完成紀錄 JSON；實測 8b、8c | 兩次重排與 P6 之後逐欄相同 |
| Web 與兩個 App 一致 | 實測「7 三端版本一致」（管理端／P1／受檢者 Web／受檢者 App／工作人員 App） | PASS |
| 重排失敗時的狀態與錯誤 | 既有 `IntegratedDemoReplanTest`、`IntegratedDemoRestartTest` 與無求解器的單元測試（REPLAN_FAILED，錯誤碼不是 INPUT_INVALID） | PASS |
| 先後限制 | `aSuccessorStartRespectsTheHardPrecedenceLagFromTheRecordedCompletion` | 開始時間＝前置完成＋30 秒 |
| 重啟 | `aRestartResumesTheSessionClockFromTheRecordedEvents` | 時鐘由紀錄恢復 |

修正前後（[`f1_before_after.txt`](v2_1_final_fix_evidence/f1_before_after.txt)）：同一個 HTTP 測試在 `06f48d0` 上失敗——完成時間 840 → 420 倒退，狀態 `REPLAN_FAILED`、錯誤 `INPUT_INVALID`；在修正後通過，相關 16 個測試類別 73 項全部通過。

## 3. F2：啟動腳本

沿用 `tools\Start-IntegratedSchedulingDemo.ps1`（沒有建立第二套），新增 `tools\Stop-IntegratedSchedulingDemo.ps1`：

| 要求 | 做法 |
|---|---|
| 10／100 人 | `-Cohort 10｜30｜50｜100`（預設 10；期末展示用 100） |
| P1–P6、U1、U2、讀寫權限 | 自動設定 `V2_DEMO_PLANSTORE_ENABLED`、寫入帳號、`V2_DEMO_PATIENT_ACCOUNTS_ENABLED`、受檢者密碼；U2 隨整合展示提供 |
| 四個用戶端 | `-WithWeb` 同時啟動 Vite（`/admin`、`/staff`、`/patient`）；App 用 `http://10.0.2.2:8080/` |
| 環境檢查 | JDK 17+（`JAVA_HOME` 或 PATH 上的 java）、固定版本求解環境、Node.js 20+、`node_modules` |
| 連接埠 | 8080、1、5173 被占用時顯示占用的程式名稱與 PID 並停止，不會關閉別的程式 |
| 成功／失敗提示 | 等待就緒後實際探測：讀取帳號、寫入帳號、讀取帳號不能寫入、P001 Web／App、受檢者不能看總覽；失敗時印日誌最後 25 行並自動清理 |
| 安全停止 | 啟動器把 PID 與啟動時間寫到 `backend\target\local-demo\state.json`；停止腳本兩者都相符才停止該程序樹，不依連接埠停止 |
| 不需 Oracle | JDBC 指向離線佔位 `127.0.0.1:1`，與原本相同 |
| 帳密 | 隱藏輸入；`-SaveCredentials` 以 DPAPI 加密存在 `%LOCALAPPDATA%`（專案外、只有本人可解）；只放進子程序環境變數，啟動後從目前視窗移除；不印出、不寫日誌；`-ShowAccounts` 只列帳號名稱與 P001～P100，`-CopyPassword` 複製到剪貼簿 |
| 相容 | `-Python`、`-JavaHome`、`-SinglePatient`、`-Cohort` 保留；舊的前景執行改為 `-Foreground` |

`Invoke-V21LiveIntegration.ps1` 改為透過這兩個腳本啟停後端（隨機一次性帳密存在 `backend\target` 的 DPAPI 檔，結束即刪除），所以 F4 的 10／100 人實測同時驗證了啟動器。

## 4. F3：Android 模擬器

| 檢查 | 結果 |
|---|---|
| Patient App 位址 | `gradle.properties`：`healthcheck.baseUrl=http://10.0.2.2:8080/`；Debug 版允許明文 HTTP（Release 不允許）；整合畫面預設同一位址 |
| Staff App 位址 | 同上 |
| 10.0.2.2 行為 | 模擬器的使用者模式網路由主機上的模擬器程序代為連線，後端看到的來源是 127.0.0.1；後端只綁 127.0.0.1，所以任何能連上的請求都來自本機 |
| 後端本機判斷 | 讀取鏈（`SchedulerDemoSecurityConfiguration`）與寫入鏈（`PlanStoreWriteSecurityConfiguration`）都只看 `getRemoteAddr()` 是否為 loopback，且關閉 forwarded headers |
| 寫入帳號 | Basic＋`V2_READ`＋`V2_EXECUTION_WRITE`＋寫入鏈專用 CSRF |
| 實測（`Test-AndroidEmulatorAccess.ps1`，Pixel_3_XL、Android 16／API 36，從模擬器內部送出 HTTP） | 15／15：讀取（工作人員、P001）、初排與套用、寫入帳號通過本機檢查、讀取帳號 403、受檢者 401、P2、受檢者不能完成、P3、自動重排、P5（Java PASSED）、P6、受檢者看到新版本、兩個 APK 安裝並啟動（[`f3_emulator.json`](v2_1_final_fix_evidence/f3_emulator.json)） |

結論：**不需要修改後端**，沒有放寬任何來源或權限。實體手機經 Wi-Fi 連入仍會被拒（403「僅允許本機測試」），這是預期行為。

自動化檢查的是模擬器的網路與權限路徑，**不是 App 畫面操作**；畫面點擊列在 §7 人工驗收。

## 5. F4：完整回歸（2026-12-04 20:43–21:00，使用者 Windows 主機，離線、不連 Oracle）

| 範圍 | 結果 |
|---|---|
| Python 原型 | 481 通過 |
| Python Stage 03 模型 | 通過 |
| Python 排程離線 | 14 通過 |
| 展示 fixture 一致性 | EXIT 0 |
| Java 全回歸（含真實求解測試，先清除舊報告） | **1,534 項、0 失敗、0 錯誤、3 略過**（與前一輪相同的 3 項：`SyntheticCpsatBenchmarkTest` 1、`IntegratedCohortScaleTest` 2，需要另外的系統屬性；100 人由實測覆蓋）；比前一輪多 8 項＝本輪新增的 7＋1 |
| Web | 33 個檔案、320 項：319 通過、1 略過（既有的選擇性真實後端測試）；正式建置通過 |
| Patient App | 58 項 0 失敗（`--rerun` 強制重跑）；Debug APK 重新產生（11,640,946 bytes） |
| Staff App | 70 項 0 失敗；Debug APK 重新產生（35,907,480 bytes） |
| 10 人三端 API 實測（經新啟動器、反向完成） | **38／38** |
| 100 人三端 API 實測（經新啟動器、反向完成） | **38／38** |

沒有修改或刪除任何既有測試，沒有新增略過。

## 6. 100 人整合實測（[`e2e_result_100.json`](v2_1_final_fix_evidence/e2e_result_100.json)）

| 要求 | 結果 |
|---|---|
| 初始排程求解與啟用 | 632 項；**FEASIBLE**（時間上限內的可行解，未證明最佳）、Java PASSED，96.0 秒；套用後 P1 一致 |
| 100 位獨立帳號與隔離 | 100／100 各自登入只拿到自己的資料；P001 讀總覽／他人／目錄／站點 403、P1 401、錯誤密碼與小寫代碼 401、工作人員讀 `/me` 403、讀取帳號送 P5 403 |
| 初排與重排的真實進度 | INITIAL／REPLAN／CANDIDATE 都觀察到 SOLVING → DONE（伺服器計時） |
| 多位同時檢查 | P001、P002 同時進行；P003、P004、P005 三位同時進行 |
| 反向順序完成 | 先完成計畫 345 秒結束的 2012，再完成 285 秒的 2002；模擬時間 345 → 345，不倒退 |
| 自動動態重排 | 延後到最後一項完成才開始；ACTIVE，15.8 秒；交錯完成後第二次重排 ACTIVE、FEASIBLE、Java PASSED，11.9 秒 |
| 手動重排候選與套用 | P5 FEASIBLE、Java PASSED、未發布、不影響現行版本，14.8 秒；P6 套用；重複套用 404 |
| 三端版本一致 | 管理端、P1、受檢者 Web、受檢者 App、工作人員 App 版本相同 |
| 已完成紀錄不變 | 兩次重排與 P6 之後，最早 2 筆完成紀錄逐欄相同；候選中已完成時段不變 |
| Java 獨立驗算與硬限制 | 初排、兩次自動重排、候選都是 Java PASSED |

10 人（[`e2e_result_10.json`](v2_1_final_fix_evidence/e2e_result_10.json)）全部 OPTIMAL，正好重現前一份報告 §10-1 的案例（先完成 2000、再完成 2012），38／38 通過。

## 7. 尚未完成的人工驗收

Claude 沒有點擊 Chrome 與 Android 畫面，以下需要人工依 [`LOCAL_END_TO_END_TEST_GUIDE.md`](LOCAL_END_TO_END_TEST_GUIDE.md) §4 確認：

1. Chrome：`/admin` 產生 100 人初排 → 看進度 → 套用 → 動態重排卡產生候選 → 套用。
2. Chrome：`/staff` 開始／完成，`/patient` 數秒內更新版本與下一站。
3. Patient App（模擬器）：P001／P002 登入、重排中提示、版本更新提示、停後端看自動重試與「重新連線」、切換帳號看不到別人。
4. Staff App（模擬器）：讀取＋寫入帳號登入 → 站點 → 開始 → 完成（**刻意反向完成兩項**）→ P5／P6。
5. 三端同時開著，確認畫面上的版本一致。

## 8. 本輪提交

| 提交 | 內容 |
|---|---|
| `355dbe9` | F1 模擬時鐘與兩個新測試 |
| `5936b48` | F2 啟動器、停止腳本，實測改用啟動器 |
| `773017c` | F4 實測加入反向與交錯完成、FEASIBLE／OPTIMAL 區分 |
| `4edd588` | F3 模擬器自動檢查工具 |
| 本報告所在提交 | 操作指南、本報告與證據、PR 說明、更新進度與前一份結案報告 |

## 9. 自行決定的設計事項

| 事項 | 決定與理由 |
|---|---|
| 模擬時間的公式 | 準時時與 A2 相同，延後開始保留計畫時長；這樣同一個公式同時適用 WS2、P2／P3，並讓既有測試的時間斷言不變 |
| 先後限制下限 | 只讀 fixture 的 `minLagSec`，避免延後的完成讓下一項的記錄違反硬限制（Python 會以 `FIXED_ASSIGNMENT_CONFLICT` 拒絕） |
| P2／P3 回應的 `actualSec` | 展示模式回報 store 實際記錄的值（在鎖內決定）；Oracle 模式不變 |
| 啟動器預設 10 人 | 保持舊用法相容；指南與 PR 說明都以 100 人為期末展示建議 |
| 背景啟動＋狀態檔 | 為了能安全停止；舊的前景模式保留為 `-Foreground` |
| 帳密存放 | 預設每次詢問；`-SaveCredentials` 才以 DPAPI 存在專案外 |
| F3 不改後端 | 實測證明 10.0.2.2 連入即為 loopback，修改反而會放寬規則 |
| F3 工具會安裝兩個 Debug APK 到模擬器 | 人工驗收本來就需要；不會解除安裝或清除其他 App |

## 10. 剩餘問題與限制

1. 模擬時間不考慮站點間移動時間（Python 對歷史不檢查移動時間；重排會對未來的項目正確套用）。fixture 目前沒有 `maxLagSec`；若未來加入上限型限制，延後很久的完成可能讓重排無解（會顯示 REPLAN_FAILED 並保留原排程）。
2. 模擬時間超過場次結束（4 小時）時會被限制在場次結束，重排將無解；展示不會遇到。
3. 畫面點擊驗收未執行（§7）。
4. 與 Codex `feature/scheduling-optimization-analytics`（`719d2cf`）的衝突檢查：該分支不在本機，無法實際比對，**不能宣稱沒有衝突**；靜態判斷見 [`v2_1_pr_description.md`](v2_1_pr_description.md)。
5. 遠端狀態未由 Claude 確認（執行環境沒有 GitHub 認證）。
6. 下學期：雲端部署、QR Code、完整健檢業務（登記／詳情／報到／排入／中止／結束受檢／名冊）、混合式排程引擎接入、iOS V2.1、多人實體場域實驗；正式部署（06B、Stage 07A、正式 OraclePlanStore、TLS、Release）仍凍結。
