# V2.1 Client Integration Batch Progress

> 本批次唯一的進度紀錄（等同 `CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` §0 建議的 `V2_1_CLIENT_BATCH_PROGRESS.md`，沿用本路徑，不另建重複文件）。恢復開發時依序讀：`CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` → 本文件 → 當次提示詞 → `git status --short --branch`、`git log -1 --oneline`。

- 更新時間（含時區）：2026-12-04 00:20 +08:00
- 本批次基底 SHA：`4572f2b38e43fd17b7f73826e562530f1e5aa56a`（U1 驗收文件）
- 當前分支／HEAD：`feature/v2-client-integration`／本文件所在的最新提交（見「Git 與衝突」）
- 工作區狀態：乾淨；只有未追蹤的 `Claude outputs/`（不是產品程式，不提交也不刪除）
- 遠端確認時間／無法確認原因：未確認。開發環境執行 `git ls-remote` 無法取得 GitHub 認證，因此只引用本機 `origin/*` 參照（使用者最後一次 fetch 的結果），不宣稱遠端已即時核對
- 當前提示詞：B／M2（完成）
- 下一份提示詞：C／W1 Web V2 整合

| 任務 | 狀態 | Commit | 驗收證據／限制 |
|---|---|---|---|
| A | PASS | `4d86dfe`、`0ea0831`、`ea5ef28` | 新分支包含 A1–U1（ancestry 檢查見下）；工作區乾淨；只改文件，未跑測試（依 A 的驗收不需要） |
| B / M2 | PARTIAL | M2 提交（標題 Show the Patient App plan state in plain words with bounded retries (M2)） | 自動測試與 Debug APK PASS（58 項，0 失敗）；**模擬器實機操作未執行**（見「B／M2」），列為人工待驗收 |
| C / W1 | NOT_STARTED | — | — |
| D / M1 | NOT_STARTED | — | — |
| E | NOT_STARTED | — | — |

## 本次實作（A）

- 從 `4572f2b` 建立 `feature/v2-client-integration`；建立前確認沒有同名分支。
- 前置成果證據（`git merge-base --is-ancestor <sha> HEAD` 都成立，歷史為線性、無合併提交）：

| 前置 | Commit |
|---|---|
| `main`（PR #18） | `d89b8bf` |
| A1 | `2f3896f`（實作）、`c25e990`（驗收） |
| U1／U2 規劃與 X1 邊界 | `0bb5bcc` |
| A2 | `2aac642`、`4c4c8bb` |
| A3 | `9ba7d90`、`cb6305f` |
| U2 | `cc5a220`、`30e3683` |
| U1 | `77f0d50`、`4572f2b` |
| 同時包含的遠端分支 | `feature/android-api-integration` `a5b1cc9`、`feature/cohort-100` `d93bb53`、`feature/web-ui-redesign` `e4cefe9`、`feature/oracle-persistence` `234b2b0` |

- 保留未動的本機分支（都未推送）：`feature/v2-api-alignment`、`feature/v2-demo-plan-store`、`feature/v2-demo-replan`、`feature/v2-scheduling-progress`、`feature/v2-patient-accounts`、`review/5d2-r2-path2`、`tmp/pr18-merge-check-*` 兩個。本機 `origin/main` = `d89b8bf`，不含 A1–U1。
- 新增本文件；並把 `CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` 從 `C:\Users\attcg\Projects\HealthCheckAssistant\docs\v2\integration\` 原樣複製到本 repo 同一路徑（逐位元組相同；原檔在那份舊 clone 中是未追蹤檔案，未修改）。
- 本 repo 只有一個 worktree；使用者的固定展示 worktree（PR #18 `d89b8bf`）不在這裡，本批次不會碰觸。

### 自行決定的事項及理由

| 事項 | 決定 |
|---|---|
| 基底 | `4572f2b`：包含 A1–U1 全部成果的最新有效提交 |
| 進度文件路徑 | 沿用已建立的 `v2_1_client_integration_batch_progress.md`，等同 context §0 建議的檔案，不另建 |
| context 文件 | 複製進開發 repo 並提交，讓後續工作階段在同一個 repo 內就能讀到；內容不改，以原檔為準 |
| 開發環境的 Git 設定 | 一律用 `git -c core.autocrlf=true`（Windows 工作樹為 CRLF checkout，不加會把 `.gitattributes`、`.gitignore` 誤報為已修改）；作者用 `-c user.name=June -c user.email=attcggccatta@gmail.com`，與前置提交相同，不修改任何 Git 設定 |

## B／M2 Patient App V2 整合（2026-12-04）

### 實際功能與修改檔案

全部在 Patient App 的 Debug 整合展示（`mobile-app/HealthCheckPatientAndroid/app/src/debug/.../integrated/`），沒有改後端、Web、Staff App、`src/main` 或建置設定。

| 檔案 | 變更 |
|---|---|
| `PatientStatus.kt`（新增） | `patientStatus()`：把 `mobile/me` 的 8 種 `status`（NEW、INITIAL_RUNNING、INITIAL_READY、INITIAL_FAILED、ACTIVE、REPLANNING、REPLAN_FAILED、COMPLETE）轉成受檢者看得懂的標題與說明；是否顯示下一站仍由既有 `guidance()` 決定（只在已套用且驗算通過的 ACTIVE 排程顯示）。`friendlyProgress()`：U2 的真實工作階段（排隊中／計算中／確認結果中）與伺服器經過時間的白話版本。`diagnostics()`：status、errorCode、planVersion、Solver、Java 驗算、U2 原始進度行、最近一次 HTTP 失敗、重試次數 |
| `PatientIntegratedViewModel.kt` | 每次登入產生新的工作階段編號，只有目前工作階段的回應會寫入畫面；登入前先清空上一位的狀態。讀取失敗依 2、4、8、15、30 秒退避自動重試 5 次，之後停止自動讀取，等受檢者按「重新連線」（`retryNow()`）。輪詢中遇到 401／403 直接登出並提示重新登入。`INVALID_RESPONSE`（不是本人的合成資料）不自動重試。409 `PLAN_NOT_ACTIVE` 視為「尚未套用」的等待狀態，照常輪詢、不計入失敗。套用版本改變時設定版本更新提示（`dismissNotice()` 關閉）。記錄最後成功更新時間 |
| `PatientIntegratedScreen.kt` | 主畫面只顯示白話狀態、排程版本、完成進度、下一站與預計時間、最後更新時間；版本更新提示卡；讀取失敗時顯示連線卡（自動重試第 n 次／最多 5 次，或「重新連線」按鈕），並且不顯示過時的下一站；技術資訊收在「顯示技術資訊（開發測試用）」底下。登入畫面與 U1 相同 |
| `testDebug/.../PatientM2Test.kt`（新增） | 10 項，見下 |

### 沿用的 API／契約

- 只呼叫 U1 的 `GET /api/v2/scheduler-demo/integrated/mobile/me`（後端 `PATIENT_SELF` 只允許受檢者角色讀 `/integrated/me` 與 `/integrated/mobile/me`，兩者由登入身分決定受檢者，Web 與 App 回傳同一個 `MobilePatient`）。沒有呼叫 directory、其他受檢者、站點、P1–P6 或任何全場次 API；`grep` Patient App 原始碼確認沒有這些路徑。
- 排程版本、下一站、U2 進度都取自 `mobile/me` 既有欄位；沒有擴充後端 DTO。
- 後端 `mobile/me` 不會回 `PLAN_NOT_ACTIVE`（以 `status` 表示），`PLAN_NOT_ACTIVE` 錯誤碼屬於 P1–P3 與 WS1／WS2；App 兩種都處理。

### 自行決定的事項及理由

| 事項 | 決定 |
|---|---|
| 重試上限 | 連續失敗後自動重試 5 次（2、4、8、15、30 秒，約 1 分鐘），之後停止並提供手動「重新連線」，避免無限輪詢 |
| 讀取失敗時的畫面 | 沿用 U1：清掉排程內容，不顯示可能過時的下一站，只顯示連線狀態與上次成功時間 |
| 技術資訊 | 主畫面不顯示錯誤碼；U2 原始進度行（含 OPTIMAL／FEASIBLE、Java 驗算 PASSED／FAILED、結果碼）移到技術資訊區，主畫面改顯示白話進度與伺服器經過時間 |
| 保留 `guidance()` | 不修改，既有測試仍斷言其訊息；新畫面改用 `patientStatus()` |

## 測試

- A 只改文件，沒有執行測試。
- B／M2，在使用者 Windows 主機以既有 Gradle 環境執行（開發環境無法連到 Google Maven／Gradle，因此由檔案總管執行 `Claude outputs\m2_patient_build.bat`、`m2_patient_apk.bat`，輸出在同資料夾的 `.log`；`Claude outputs\` 不進 Git）：
  - `gradlew.bat --console=plain testDebugUnitTest assembleDebug`：EXIT=0，BUILD SUCCESSFUL。本次報告（`app/build/test-results/testDebugUnitTest/*.xml`，10 個檔案，時間戳 2026-12-03T16:11Z）合計 **58 項：0 失敗、0 錯誤、0 跳過**；其中新增 `PatientM2Test` 10 項、既有 `PatientIntegratedViewModelTest` 3 項、`ProgressLinesTest`、`IntegratedDemoClientTest` 等 U1／U2 測試照舊通過（U1 時為 48 項）。
  - 第一次建置後發現 `app-debug.apk` 的修改時間與大小都沒變、dex 也沒有新類別（Gradle 增量封裝沒有覆寫舊 APK）。刪除舊的 `app-debug.apk`（建置產物）後執行 `gradlew.bat --console=plain assembleDebug`：EXIT=0；新 APK 11,640,946 bytes（2026-12-04 00:14 +08:00），`classes4.dex` 確認含 `PatientStatusKt`、`retryNow`、`versionNotice`。**E 階段建置 APK 後也要用同樣方式確認是新產物。**
- `PatientM2Test` 涵蓋：已套用排程顯示版本、進度、下一站與預計時間；初排前四種狀態都不顯示站點；重排中暫停指引並顯示白話進度，套用新版本後下一站與版本更新並出現提示；重排失敗主畫面不顯示錯誤碼、技術資訊有；409 PLAN_NOT_ACTIVE 為等待狀態；503 連續失敗在重試用完後停止且不再自動送出請求，手動重新連線後恢復；500 中斷後自動恢復；輪詢中 401 自動登出；P001 延遲到達的回應不會出現在 P002 的工作階段；登出後以 P002 登入不繼承上一位的資料與版本提示。
- 以上都是 MockWebServer 的自動測試，不是真實後端。
- **未驗收：** Android 模擬器實際操作。需要啟動本機展示後端（啟動器以互動方式輸入展示帳密），再在模擬器上操作；Claude 在使用者電腦的操作權限對終端機與 IDE 只能點擊、不能輸入，也不應代為輸入密碼，所以沒有執行。人工步驟：依 `HANDOFF_TO_CLAUDE.md` 啟動本機展示後端 → 模擬器安裝 `app-debug.apk` → 以 P001 登入（`http://10.0.2.2:8080/`）→ 管理端初排前後、套用後、重排中、套用新版本後各看一次 → 停掉後端看自動重試與「重新連線」→ 登出改用 P002 確認看不到 P001 的資料 → Web `/patient` 以同一帳號登入比對下一站。

## Git 與衝突

- 本批次提交：`4d86dfe` 建立進度文件；`0ea0831` 補上 Commit 編號與換行符號說明；`ea5ef28` 加入 context 文件，並將本文件改成 context §9 格式；M2 提交（Show the Patient App plan state in plain words with bounded retries (M2)）含 Patient App 程式、測試與本文件更新，Hash 以 `git log` 為準。
- Codex X1：分支 `feature/scheduling-optimization-analytics`（`468ad7d`、`7eb194d`、`3e3b251`、`39c234e`、`bd095d1`、`73b106e`），位於 `D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics`，不在本 repo 的分支與 `origin/*` 中，**未驗證**。舊邊界文件寫的 `feature/scheduler-analysis` 以 context 文件為準，視為同一條線。API 前綴是 `/api/v2/scheduler-demo/analytics`。
- 盡量不改的共用檔案：`SchedulerIndependentResultValidator.java`、`v2SchedulerDemoApi.ts`、`V2SchedulerDemoPage.tsx`，以及共用 security／demo configuration、API 型別、路由。本批次目前沒有修改；M2 只改 Patient App 的 debug 原始碼集，與 Codex 沒有重疊。
- Push／Merge：否。

## 阻塞與接續

- 未完成事項／風險：遠端狀態未即時核對；Codex 分支 E 階段才需要取得；U1 驗收曾出現 Windows 上 Python 求解器子程序偶發失敗，若重現先重跑一次再判斷；M2 模擬器操作待人工驗收（步驟見 B／M2 測試）；Gradle 增量封裝可能不覆寫舊 APK，建置後要確認 APK 時間與內容。
- Android 建置方式：開發環境沒有 Android SDK 也連不到下載站，在使用者 Windows 上執行 `Claude outputs\` 的批次檔（檔案總管雙擊），讀同資料夾的 log。批次檔不設 `JAVA_HOME` 時，Gradle 使用 PATH 上的 Java。
- 需要人工決定的事項：無。
- 恢復時應先檢查：`git -c core.autocrlf=true status --short --branch`、`git log -3 --oneline`、本文件任務表的下一份提示詞。
