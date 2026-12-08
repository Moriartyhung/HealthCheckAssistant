# V2.1 Client Integration Batch Progress

> 本批次唯一的進度紀錄（等同 `CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` §0 建議的 `V2_1_CLIENT_BATCH_PROGRESS.md`，沿用本路徑，不另建重複文件）。恢復開發時依序讀：`CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` → 本文件 → 當次提示詞 → `git status --short --branch`、`git log -1 --oneline`。

- 更新時間（含時區）：2026-12-04 15:00 +08:00
- 本批次基底 SHA：`4572f2b38e43fd17b7f73826e562530f1e5aa56a`（U1 驗收文件）
- 當前分支／HEAD：`feature/v2-client-integration`／本文件所在的最新提交（見「Git 與衝突」）
- 工作區狀態：乾淨；只有未追蹤的 `Claude outputs/`（不是產品程式，不提交也不刪除）
- 遠端確認時間／無法確認原因：未確認。開發環境執行 `git ls-remote` 無法取得 GitHub 認證，因此只引用本機 `origin/*` 參照（使用者最後一次 fetch 的結果），不宣稱遠端已即時核對
- 當前提示詞：E（完成，批次結案）；之後的「本學期期末展示前最終修正」F1–F6 也已完成（見文末）
- 下一份提示詞：無（等待下一批開發計畫）
- 結案報告：[`v2_1_client_batch_closing_report.md`](v2_1_client_batch_closing_report.md)

| 任務 | 狀態 | Commit | 驗收證據／限制 |
|---|---|---|---|
| A | PASS | `4d86dfe`、`0ea0831`、`ea5ef28` | 新分支包含 A1–U1（ancestry 檢查見下）；工作區乾淨；只改文件，未跑測試（依 A 的驗收不需要） |
| B / M2 | PARTIAL | `2f5e0a3` | 自動測試與 Debug APK PASS（58 項，0 失敗）；**模擬器實機操作未執行**（見「B／M2」），列為人工待驗收 |
| C / W1 | PARTIAL | `4a0e553` | 受影響 Java 21 項、Web 全部 320 項（319 通過、1 既有略過）與建置 PASS；**10 人真實後端 Chrome 操作未執行**（見「C／W1」），列為人工待驗收 |
| D / M1 | PARTIAL | `5f8a6c3` | Staff App 單元測試 70 項 0 失敗、Debug APK 確認為新產物、受影響 Java 15 項 PASS；**模擬器實機操作未執行**（見「D／M1」），列為人工待驗收 |
| E | PASS（回歸與三端 API 實測）／畫面人工待驗收 | 結案提交（標題 Close the V2.1 client integration batch with full regression and live three-client results） | Java 1,526 項 0 失敗 3 略過；Python 481＋14＋1；Web 319 通過 1 略過與建置；Patient 58、Staff 70；10 人實測 31／31；100 人主要流程通過；一項 A2 展示模式缺陷（結案報告 §10-1） |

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

## C／W1 Web V2 整合（2026-12-04）

M2 未完成的只有 Patient App 模擬器操作，與 Web 無關，不影響 W1。

### 實際功能

| 範圍 | 內容 |
|---|---|
| 連線 | 三角色整合展示的連線表單新增「V2 寫入帳號（選填）」。填寫後：P1／P4 用展示讀取帳號（`V2_READ`），P2／P3／P5／P6 用專用寫入帳號（`V2_READ`＋`V2_EXECUTION_WRITE`、只限本機、自己的 CSRF），與後端 A2／A3 的安全鏈一致；寫入帳號不完整或與讀取帳號相同時不送任何請求。沒填寫時維持原本 WS1／WS2 流程，舊測試與展示入口不變。帳密只在頁面記憶體 |
| P1 | 連線後與整合畫面一起每秒讀取 P1；revision 與目前計畫版本作為 P2／P3／P5／P6 的 guard，頁面上顯示 revision |
| 工作人員（P2／P3／P4） | 有寫入帳號時，站點卡改為「站點作業（V2 P2／P3）」：依站點列出目前排程的待檢項目；只有受檢者的下一項、且該受檢者沒有進行中的檢查時才能按「開始」（和後端規則相同），進行中的項目顯示「完成」；每列可展開 P4 執行紀錄。一次只送一個命令（重複點擊不送出）；STALE_PLAN、PLAN_NOT_ACTIVE、ALREADY_STARTED／COMPLETED、NOT_STARTED、NOT_IN_PLAN 等以白話說明（括號保留代碼）；伺服器回 REPLAYED 時說明「先前已送達，沒有重複記錄」；網路中斷時提供「重送」，沿用同一個 Idempotency-Key。重排中或排程未套用時停用開始／完成 |
| 管理員（P5／P6） | 新增「動態重排（P5／P6）」卡：產生候選（伺服器求解＋Java 驗算，不套用）後顯示候選版本、基準版本與 revision、Solver（FEASIBLE 標示未證明最佳）、Java 驗算、時段數與和目前排程不同的項目（前 8 筆的時間變化）；候選產生後有人開始或完成檢查時，提示已失效並停用套用；「套用此候選」送 P6。422（求解或驗算失敗）、409（NOTHING_TO_REPLAN、WORK_IN_PROGRESS、STALE_PLAN、CANDIDATE_NOT_FOUND）、429（SCHEDULER_BUSY）都以白話說明，原有排程由伺服器保留、畫面不改。求解進度沿用 U2 的工作狀態列（kind CANDIDATE），沒有另建進度 |
| C02／C04 | `/admin/v2/visits`（V2 受檢者作業正式模式）以新的 `visitReadApi.ts` 實際讀取 C02 Visit 列表與 C04 Task 列表，逐筆驗證屬於所要求的場次／受檢者。這兩項讀 Oracle 測試資料，需要本機可信 scope；沒有 scope 時顯示權限不足，不改用 Demo 資料。整合展示沒有資料庫，不提供這兩項 |
| 待完成功能 | C01、C03、M4、D04、D08、結束受檢、受檢者名冊仍標示「V2.1 待完成（未取消）」，按鈕停用、不送請求。V2 受檢者作業頁的開始／完成仍停用（正式 Oracle 場次在這頁沒有 P1 guard 來源），提示改為「此頁不提供，請在三角色工作人員頁操作」；執行紀錄在正式模式不送請求 |
| 受檢者端 | 沒有修改；U1 的獨立登入、`/integrated/me` 與資料隔離維持不變 |
| 後端 | 整合展示畫面（`GET /api/v2/scheduler-demo/integrated`）的回應最後**新增一個欄位 `sessionId`**，讓 Web 知道 P1–P6 的場次路徑；沒有修改或移除任何既有欄位，Android／iOS 解析器忽略未知欄位。沒有改安全設定、排程、驗算或資料模型 |

### 修改檔案

- 後端：`IntegratedDemoService.java`（View 新增 `sessionId`）、測試 `IntegratedDemoPlanStoreApiTest.java`（斷言 `sessionId` 與 P1 的場次相同）。
- Web 新增：`api/v2/visitReadApi.ts`、`pages/integrated/PlanStoreStation.tsx`、`pages/integrated/ReplanPanel.tsx`、測試 `pages/integrated/IntegratedPlanStore.test.tsx`。
- Web 修改：`api/v2/planStoreApi.ts`、`planStoreContract.ts`（P5／P6、可沿用的冪等鍵）、`plannedEndpoints.ts`（C02／C04、P1–P6 開放）、`httpVisitRepository.ts`、`v2SchedulerIntegratedDemoApi.ts`（讀 `sessionId`）、`pages/integrated/IntegratedDemoWorkspace.tsx`、`integratedRole.ts`、`integratedDemo.css`、`pages/staff/StaffPage.tsx`、`pages/admin/AdminPage.tsx`、`pages/admin/V2VisitsPage.tsx`、`pages/v2/visit/StationPage.tsx`、`VisitDetailPage.tsx`、`shared.tsx`。
- 更新的既有測試（契約變更，不是降低標準）：`httpVisitRepository.test.ts`、`planStoreApi.test.ts`（未開放時不送請求的檢查改用關閉的 gate，仍然保留）、`V2VisitsPage.test.tsx`、`VisitWorkspace.test.tsx`、`demo/v2/isolation.test.ts`（`visitReadApi.ts` 與 `planStoreApi.ts` 同樣列為正式 HTTP 實作；Demo 仍不得引用）。

### 自行決定的事項及理由

| 事項 | 決定 |
|---|---|
| 寫入帳號為選填 | 後端把 P2／P3／P5／P6 限定給專用寫入帳號；Web 不自行擴權，也不把讀取帳號升級。沒填時保留原 WS1／WS2 流程，展示機仍可不設定寫入帳號就照舊展示 |
| 有寫入帳號時隱藏 WS1／WS2 按鈕 | 兩條寫入路徑共用同一份狀態，同時顯示容易混淆；資料仍一致 |
| 整合畫面加 `sessionId` | Web 需要場次代碼才能呼叫 P1–P6；加在回應最後，屬向後相容新增 |
| 開始按鈕規則 | 只對受檢者的下一項開放（後端 `apiGate` 的規則），避免讓工作人員按下一定被拒的按鈕 |
| 網路中斷重送 | `TaskCommand` 新增選填 `idempotencyKey`；重送沿用同一個鍵，伺服器回 REPLAYED，不會重複記錄 |

## D／M1 Staff App V2 整合（2026-12-04）

### 實際功能

| 範圍 | 內容 |
|---|---|
| 登入 | 100 人整合展示入口與原本的本機展示帳號登入不變；新增「寫入帳號（選填）」。填寫後：P1／P4 用展示讀取帳號，P2／P3／P5／P6 用專用寫入帳號（後端寫入鏈：`V2_READ`＋`V2_EXECUTION_WRITE`、只限本機、自己的 CSRF cookie）。寫入帳號不完整或與讀取帳號相同時不送任何請求。不填寫時，WS1／WS2 確認碼流程與畫面完全不變 |
| P1 | 連線後每 2 秒讀 P1（與站點畫面、所選受檢者的個人畫面一起）；讀取失敗時清掉 P1，不留下過時的 revision |
| P2／P3 | 站點畫面改為「站點作業（V2 P2／P3）」：每列顯示受檢者、檢查、預計時間、是否進行中。「開始」只對**所輸入或掃描的受檢者**的下一項開放（取自伺服器的 `next`，且該受檢者沒有進行中的檢查，與後端規則相同）；進行中的項目可直接「完成」。guard 取自最新 P1 的 revision 與計畫版本；一次只送一個命令；操作後立即重讀站點與 P1 |
| P4 | 每列「紀錄」展開該檢查的執行紀錄（狀態、版本、開始／完成時間） |
| 錯誤 | STALE_PLAN、PLAN_NOT_ACTIVE、ALREADY_STARTED／COMPLETED、NOT_STARTED、NOT_IN_PLAN、IDEMPOTENCY_KEY_REUSED、INVALID_TIME、FORBIDDEN、UNAUTHENTICATED 都以白話說明（括號保留代碼）；網路中斷時顯示錯誤並提供「重送」，沿用同一個 guard 與 Idempotency-Key，伺服器回 REPLAYED 時說明沒有重複記錄；失敗時不顯示成功訊息 |
| 重排 | 站點狀態為 REPLANNING 時明確提示並停用開始／完成；排程未套用或重排失敗時停用並說明 |
| P5／P6 | 依 A3 契約（P5／P6 是「工作人員明確下指令」的路徑，與 P2／P3 同一個寫入帳號與角色），站點畫面最下方有「動態重排（P5／P6）」卡：產生候選、顯示候選版本、基準版本與 revision、Solver（FEASIBLE 標示未證明最佳）、Java 驗算、與目前排程不同的項目數；候選失效時停用套用；422 求解失敗、409、429 以白話說明，原有排程不變。沒有新增或放寬任何權限 |
| 同步 | 寫入一律經後端整合展示服務（A2），與 Web、Patient App 共用同一份計畫版本、revision 與完成紀錄 |

### 修改檔案

- 後端：`IntegratedDemoService.java`（`MobileDirectory` 最後新增 `sessionId`，向後相容）、測試 `IntegratedMobileApiTest.java`。
- Staff App main：`v2/data/V2PlanStore.kt`（P5／P6 型別）、`remote/StaffV2Api.kt`（P5／P6 端點）、`remote/PlanStoreContract.kt`（P5／P6 回應驗證：只接受合成、未發布、Java 驗算 PASSED、時段不重複）、`remote/V2VisitTaskContract.kt`（註冊驗證）、`remote/RemoteStaffV2Repository.kt`（可指定冪等鍵的開始／完成、`replan`、`activatePlan`；`planStoreEnabled` 預設仍為 false，由呼叫端開啟）、`remote/V2Http.kt`（可放寬讀取逾時，P5 用 180 秒）。
- Staff App debug：`integrated/StaffPlanStore.kt`（新增：連線、白話錯誤）、`integrated/StaffIntegratedViewModel.kt`、`integrated/StaffIntegratedScreen.kt`、`integrated/IntegratedModels.kt`（`MobileDirectory.sessionId`）。
- 測試：新增 `testDebug/.../StaffPlanStoreTest.kt`（9 項）；`test/.../RemoteStaffV2RepositoryTest.kt` 的假 API 補上 P5／P6 兩個方法（呼叫即失敗，與其他未使用端點相同）。

### 自行決定的事項及理由

| 事項 | 決定 |
|---|---|
| 開始只對所選受檢者的下一項 | 行動端站點 API 沒有全場次的受檢者對應；依現場「先辨識受檢者再開始」的流程，取伺服器的 `next` 判斷，避免提供一定被拒的按鈕 |
| 沿用正式 Repository | P1–P4 的 HTTP、CSRF cookie 與回應驗證已在 A1 實作並有契約測試；整合展示直接使用，不另寫一份 |
| 介面不變 | `StaffV2Repository` 介面不改（Demo 實作不受影響）；冪等鍵與 P5／P6 只加在正式 Repository 類別 |
| P5 讀取逾時 180 秒 | 100 人重排需要等待伺服器求解；逾時會被當成網路中斷而誤導 |
| 寫入帳號選填 | 不為了展示放寬權限；沒有寫入帳號時沿用原流程 |

## 測試

- A 只改文件，沒有執行測試。
- D／M1，在使用者 Windows 主機執行 `Claude outputs\m1_all.bat`（先刪除舊的 `app-debug.apk`，避免 M2 遇過的增量封裝沒有覆寫的問題）：
  - 第一次：Staff App 主程式編譯通過，`RemoteStaffV2RepositoryTest` 的假 API 缺少兩個新方法，測試編譯失敗；補上後第二次通過。
  - `gradlew.bat --console=plain testDebugUnitTest assembleDebug`：EXIT=0。本次報告（10 個檔案，時間戳 2026-12-04T06:19Z）合計 **70 項：0 失敗、0 錯誤、0 跳過**（U1 時 61 項，新增 `StaffPlanStoreTest` 9 項）；`StaffIntegratedViewModelTest`（WS1／WS2）、`PlanStoreContractTest`、`RemoteStaffV2RepositoryTest` 照舊通過。
  - Debug APK：35,907,480 bytes，修改時間為本次建置；`classes5.dex` 確認含 `StaffPlanStore`、`proposeReplan`、`activatePlan`。
  - Java（`mvnw.cmd -B -Dtest=IntegratedMobileApiTest,IntegratedDemoTest,IntegratedDemoPlanStoreApiTest,IntegratedDemoReplanTest,IntegratedDemoPatientAccountTest test`，離線、不連 Oracle）：EXIT=0，**15 項 0 失敗**。
- `StaffPlanStoreTest` 涵蓋：未選受檢者不能開始、只有所選受檢者的下一項能開始、別人的項目不能開始；P2／P3 的路徑、無本文、寫入帳號、CSRF token 與 cookie、revision、計畫版本、冪等鍵；開始後顯示進行中、可完成；P1 只用讀取帳號；STALE_PLAN 白話說明且沒有成功訊息；網路中斷不顯示成功、重送沿用同一個冪等鍵；P4 紀錄；P5 候選與 P6 套用；422 求解失敗不留候選；候選失效時不送 P6；未驗算或非合成的候選被拒；沒有寫入帳號時不送任何 P1–P6；寫入帳號不完整或與讀取帳號相同時不送請求；舊版後端沒有場次代碼時維持 WS1／WS2 並說明。都是 MockWebServer，不是真實後端。
- **未驗收：** Android 模擬器實機操作（開始／完成後 Web 與 Patient App 看到新狀態）。原因同 W1：本機展示後端需要以互動方式輸入展示帳密與寫入帳密，Claude 在使用者電腦對終端機只能點擊、不能輸入，也不應代為輸入密碼。另外 A2 留下的待確認事項「模擬器經 `10.0.2.2` 連入時，後端看到的來源位址是否為本機」也要在實機確認（寫入鏈只接受本機來源；行動端讀取路徑已能經 `10.0.2.2` 使用，推測相同，但未驗證）。併入 E 階段。
- C／W1，在使用者 Windows 主機以既有環境執行（批次檔與 log 在 `Claude outputs\`，不進 Git）：
  - Java（`w1_java.bat`，`mvnw.cmd -B -Dtest=IntegratedDemoPlanStoreApiTest,IntegratedDemoPlanStoreTest,IntegratedDemoPlanStoreRealFlowTest,IntegratedDemoReplanTest,IntegratedDemoReplanRealFlowTest,IntegratedMobileApiTest,IntegratedDemoTest,IntegratedDemoPatientAccountTest test`，清除 DB／Spring 環境變數、`DB_URL` 指向不存在的位址、使用既有合成 Python venv）：EXIT=0、BUILD SUCCESS，**21 項：0 失敗、0 錯誤、0 略過**，含兩個 10 人真實求解流程（A2、A3）。沒有連線 Oracle。
  - Web（`w1_web.bat`）：`npm run build` EXIT=0（含 `tsc -b`）；`npm test` EXIT=0，**33 個檔案、320 項：319 通過、1 略過**（原本就略過的選擇性真實後端測試）。新增 `IntegratedPlanStore.test.tsx` 6 項、`planStoreApi.test.ts` 新增 P5／P6／冪等重送 9 項、`httpVisitRepository.test.ts` 新增 C02／C04 1 項、`V2VisitsPage.test.tsx` 新增 1 項。
  - 第一輪 9 項既有測試失敗，都是斷言「尚未開放」的舊契約或掃描範圍；逐項更新後第三輪全部通過（第二輪只剩一個新測試的查詢寫法問題）。
- `IntegratedPlanStore.test.tsx` 涵蓋：P2 開始下一項、P3 完成，標頭含寫入帳號、CSRF、`X-HC-State-Rev`、`X-HC-Plan-Version`、每次不同的 Idempotency-Key，且沒有本文；不是下一項的檢查不顯示可按的開始；P4 紀錄；STALE_PLAN 的白話說明；網路中斷後重送沿用同一個鍵並得到成功；P5 候選顯示版本、FEASIBLE 標示、變更項目，P6 套用；422 求解失敗與 429 忙碌時不套用、不留下候選；沒有寫入帳號時維持 WS1／WS2 且不讀 P1；寫入帳號與讀取帳號相同時不送請求。都是 mock 的 fetch，不是真實後端。
- **未驗收：** 10 人真實後端 Chrome 操作（初排與套用 → 工作人員 P2／P3 → 管理員 P5／P6 → 受檢者同步 → 重複操作與版本衝突 → U1 隔離 → U2 進度）。需要以互動方式輸入展示帳密與寫入帳密啟動本機展示後端（`V2_DEMO_PLANSTORE_ENABLED=true`、`V2_EXECUTION_TEST_USERNAME`／`PASSWORD`），Claude 在使用者電腦對終端機只能點擊、不能輸入，也不應代為輸入密碼。併入 E 階段三端驗收一起做。C02／C04 的真實資料讀取另需 Oracle 測試資料與可信 scope，本輪也沒有連線 Oracle。
- 本輪操作時誤點開了 `w1_java.log`，Windows 可能留下一個「開啟方式」視窗，可直接關閉。
- B／M2，在使用者 Windows 主機以既有 Gradle 環境執行（開發環境無法連到 Google Maven／Gradle，因此由檔案總管執行 `Claude outputs\m2_patient_build.bat`、`m2_patient_apk.bat`，輸出在同資料夾的 `.log`；`Claude outputs\` 不進 Git）：
  - `gradlew.bat --console=plain testDebugUnitTest assembleDebug`：EXIT=0，BUILD SUCCESSFUL。本次報告（`app/build/test-results/testDebugUnitTest/*.xml`，10 個檔案，時間戳 2026-12-03T16:11Z）合計 **58 項：0 失敗、0 錯誤、0 跳過**；其中新增 `PatientM2Test` 10 項、既有 `PatientIntegratedViewModelTest` 3 項、`ProgressLinesTest`、`IntegratedDemoClientTest` 等 U1／U2 測試照舊通過（U1 時為 48 項）。
  - 第一次建置後發現 `app-debug.apk` 的修改時間與大小都沒變、dex 也沒有新類別（Gradle 增量封裝沒有覆寫舊 APK）。刪除舊的 `app-debug.apk`（建置產物）後執行 `gradlew.bat --console=plain assembleDebug`：EXIT=0；新 APK 11,640,946 bytes（2026-12-04 00:14 +08:00），`classes4.dex` 確認含 `PatientStatusKt`、`retryNow`、`versionNotice`。**E 階段建置 APK 後也要用同樣方式確認是新產物。**
- `PatientM2Test` 涵蓋：已套用排程顯示版本、進度、下一站與預計時間；初排前四種狀態都不顯示站點；重排中暫停指引並顯示白話進度，套用新版本後下一站與版本更新並出現提示；重排失敗主畫面不顯示錯誤碼、技術資訊有；409 PLAN_NOT_ACTIVE 為等待狀態；503 連續失敗在重試用完後停止且不再自動送出請求，手動重新連線後恢復；500 中斷後自動恢復；輪詢中 401 自動登出；P001 延遲到達的回應不會出現在 P002 的工作階段；登出後以 P002 登入不繼承上一位的資料與版本提示。
- 以上都是 MockWebServer 的自動測試，不是真實後端。
- **未驗收：** Android 模擬器實際操作。需要啟動本機展示後端（啟動器以互動方式輸入展示帳密），再在模擬器上操作；Claude 在使用者電腦的操作權限對終端機與 IDE 只能點擊、不能輸入，也不應代為輸入密碼，所以沒有執行。人工步驟：依 `HANDOFF_TO_CLAUDE.md` 啟動本機展示後端 → 模擬器安裝 `app-debug.apk` → 以 P001 登入（`http://10.0.2.2:8080/`）→ 管理端初排前後、套用後、重排中、套用新版本後各看一次 → 停掉後端看自動重試與「重新連線」→ 登出改用 P002 確認看不到 P001 的資料 → Web `/patient` 以同一帳號登入比對下一站。

## Git 與衝突

- 本批次提交：`4d86dfe` 建立進度文件；`0ea0831` 補上 Commit 編號與換行符號說明；`ea5ef28` 加入 context 文件，並將本文件改成 context §9 格式；M2 提交（Show the Patient App plan state in plain words with bounded retries (M2)）含 Patient App 程式、測試與本文件更新，Hash 以 `git log` 為準。
- Codex X1：分支 `feature/scheduling-optimization-analytics`（`468ad7d`、`7eb194d`、`3e3b251`、`39c234e`、`bd095d1`、`73b106e`），位於 `D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics`，不在本 repo 的分支與 `origin/*` 中，**未驗證**。舊邊界文件寫的 `feature/scheduler-analysis` 以 context 文件為準，視為同一條線。API 前綴是 `/api/v2/scheduler-demo/analytics`。
- 盡量不改的共用檔案：`SchedulerIndependentResultValidator.java`、`v2SchedulerDemoApi.ts`、`V2SchedulerDemoPage.tsx`，以及共用 security／demo configuration、API 型別、路由。本批次目前沒有修改；M2 只改 Patient App 的 debug 原始碼集，與 Codex 沒有重疊。W1 沒有修改這三個檔案，也沒有改 `App.tsx`、security 或 demo configuration；可能的合併衝突只有 `pages/admin/AdminPage.tsx`（W1 新增一行 import 與一行 `ReplanPanel`，Codex 依邊界文件只會新增一行導覽連結，衝突時保留雙方新增的行即可），以及整合畫面多一個 `sessionId` 欄位（Codex 依邊界文件不依賴整合畫面）。
- Push／Merge：否。

## 阻塞與接續

- 未完成事項／風險：遠端狀態未即時核對；Codex 分支 E 階段才需要取得；U1 驗收曾出現 Windows 上 Python 求解器子程序偶發失敗，若重現先重跑一次再判斷；M2 模擬器操作待人工驗收（步驟見 B／M2 測試）；W1 的 10 人真實後端 Chrome 操作待人工驗收（併入 E）；M1 的模擬器操作與 `10.0.2.2` 寫入來源位址待確認（併入 E）；Gradle 增量封裝可能不覆寫舊 APK，建置後要確認 APK 時間與內容。
- Android 建置方式：開發環境沒有 Android SDK 也連不到下載站，在使用者 Windows 上執行 `Claude outputs\` 的批次檔（檔案總管雙擊），讀同資料夾的 log。批次檔不設 `JAVA_HOME` 時，Gradle 使用 PATH 上的 Java。
- 需要人工決定的事項：無。
- 恢復時應先檢查：`git -c core.autocrlf=true status --short --branch`、`git log -3 --oneline`、本文件任務表的下一份提示詞。

## E 三端整合驗收與結案（2026-12-04）

結果、Commit、測試數字、已知缺陷與 PR 建議全部在 [`v2_1_client_batch_closing_report.md`](v2_1_client_batch_closing_report.md)；實測結果 JSON 在 [`v2_1_client_batch_evidence/`](v2_1_client_batch_evidence/)；可重複執行的實測工具在 `tools/v2_1_live_integration/`。

- 完整回歸：Python、Java 離線全回歸、Web、兩個 App（Android 以 `--rerun` 強制重跑）全部通過，沒有本批次造成的失敗，沒有修改或刪除測試。
- 三端 API 實測：以隨機一次性合成帳密啟動本機展示後端（不連 Oracle），10 人 31／31 通過；100 人執行一次，主要流程全部通過，2 項為腳本自身問題（已修正並在 10 人重跑驗證）。
- 發現 A2 展示模式缺陷：兩項以上檢查同時進行、且完成順序與計畫結束時間相反時，延後的自動重排回 `INPUT_INVALID`（`REPLAN_FAILED`）。依批次規則不在結案輪修正，列入結案報告 §10-1，由專題負責人決定修正方式。
- Codex 分支無法取得，衝突檢查未驗證；遠端狀態未確認。

## F 本學期期末展示前最終修正（2026-12-04）

結案報告：[`v2_1_final_fixes_report.md`](v2_1_final_fixes_report.md)；操作指南：[`LOCAL_END_TO_END_TEST_GUIDE.md`](LOCAL_END_TO_END_TEST_GUIDE.md)。

| 任務 | 狀態 | Commit | 驗收證據／限制 |
|---|---|---|---|
| F1 同時檢查反向完成的重排缺陷 | PASS | `355dbe9` | 單調場次模擬時間；新測試 7＋1；修正前 REPLAN_FAILED／INPUT_INVALID、修正後通過 |
| F2 統一啟動腳本 | PASS | `5936b48` | 啟動器＋停止腳本；10／100 人實測都經由啟動器 |
| F3 模擬器寫入與跨端連線 | 自動化 PASS／畫面人工待驗收 | `4edd588` | 模擬器內部經 10.0.2.2 實測 15／15；後端未修改 |
| F4 完整回歸與 100 人 | PASS | `773017c`（實測腳本） | Java 1,534／0 失敗；Web 319＋1 略過；App 58／70；10 人 38／38；100 人 38／38 |
| F5 操作指南 | PASS | 文件提交 | 繁體中文、可直接複製的 PowerShell |
| F6 Git 與 PR 說明 | PASS（未 Push） | 文件提交 | PR 說明：[`v2_1_pr_description.md`](v2_1_pr_description.md) |

本輪結束後停止新功能開發，`feature/v2-client-integration` 交由 Codex 進行最終整合。
