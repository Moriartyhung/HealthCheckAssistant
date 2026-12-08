# V2.1 三端產品化批次結案報告（A1–A3、U1、U2、M2、W1、M1、三端整合驗收）

- 結案日期：2026-12-04（台灣時間）
- 分支：`feature/v2-client-integration`（只在本機，未 Push、未 Merge）
- 基底：`main` = `d89b8bf`（PR #18 合併點）
- 本報告的提交：見 §3 最後一列（標題 Close the V2.1 client integration batch with full regression and live three-client results）
- **2026-12-04 後續**：§10-1（缺陷）、§10-2（啟動器）、§10-3（模擬器寫入）已在最終修正輪處理，見 [`v2_1_final_fixes_report.md`](v2_1_final_fixes_report.md)；啟動與展示步驟以 [`LOCAL_END_TO_END_TEST_GUIDE.md`](LOCAL_END_TO_END_TEST_GUIDE.md) 為準，本報告 §6 的手動環境變數步驟已由啟動器取代。
- 詳細過程：[`v2_1_client_integration_batch_progress.md`](v2_1_client_integration_batch_progress.md)；整合結果 JSON：[`v2_1_client_batch_evidence/`](v2_1_client_batch_evidence/)

---

## 1. 各項完成狀態

| 項目 | 狀態 | 一句話 |
|---|---|---|
| A1 統一 Web／Android／iOS／OpenAPI 契約 | PASS | 三個用戶端與 OpenAPI 對齊 P1–P4 實際契約，未實作功能標示「V2.1 待完成」 |
| A2 本機展示提供 P1–P4 | PASS（有一項已知缺陷，見 §10-1） | 展示 profile 提供 P1–P4，與 WS1／WS2 共用同一份狀態 |
| A3 本機展示提供 P5／P6 | PASS | 伺服器產生並驗算重排候選（P5），只套用伺服器自己的候選（P6） |
| U2 排程進度提示 | PASS | 初排、自動重排、重排候選三種工作的真實階段與伺服器計時 |
| U1 受檢者獨立帳號 | PASS | 100 位合成受檢者各自登入，Web 與 Patient App 同一身分，只能看自己 |
| M2 Patient App | 自動驗收 PASS／模擬器人工待驗收 | 白話狀態、版本更新提示、有上限的重試、登入切換隔離 |
| W1 Web | 自動驗收與 API 實測 PASS／Chrome 畫面人工待驗收 | 工作人員 P1–P4、管理員 P5／P6、C02／C04 |
| M1 Staff App | 自動驗收與 API 實測 PASS／模擬器人工待驗收 | 站點作業 P1–P4、P5／P6 |
| E 三端整合驗收 | 完整回歸 PASS；三端 API 實測 10 人 31／31、100 人主要流程全部通過 | 見 §5–§8 |

「PASS」以各自驗收門檻為準；畫面點擊（Chrome、Android 模擬器）沒有由 Claude 執行，列在 §6 的人工待驗收。

## 2. 每項實際新增的內容

**A1**：Web `planStoreApi.ts`、`planStoreContract.ts`、端點登錄表三態（已開放／後端已實作未啟用／V2.1 待完成）；Android 兩個 App 的 P1–P4 Retrofit 與回應驗證（`planStoreEnabled` 把關）；iOS 端點與型別；`mobile-app/openapi.json` 收錄 P1–P4 與 CSRF。

**A2**：`v2-local-dev` 加上 `V2_DEMO_PLANSTORE_ENABLED=true` 時提供 P1–P4；寫入經整合展示服務，與 WS1／WS2 同一個計畫版本、revision、完成紀錄；P3 後觸發與 WS2 相同的自動重排；有檢查進行中時，重排延後到最後一項完成；專用寫入帳號（`V2_READ`＋`V2_EXECUTION_WRITE`、只限本機、獨立 CSRF）。

**A3**：`POST /api/v2/sessions/{id}/replans`（P5）與 `.../plans/{version}/activate`（P6），無本文、帶 `X-HC-State-Rev`；用戶端不能上傳時段；求解或驗算失敗回 422 且不改變現行排程；有新完成紀錄時候選作廢。

**U2**：整合畫面與行動端回應帶 `progress`（INITIAL／REPLAN／CANDIDATE；SUBMITTED／SOLVING／VALIDATING／DONE／FAILED；伺服器計時；求解狀態與 Java 驗算），Web 管理頁、Staff App、Patient App 顯示，不使用假百分比。

**U1**：`P001`～`P100` 受檢者帳號（共用展示密碼，只存在環境變數）；`GET /integrated/me`（Web）與 `/integrated/mobile/me`（App）由登入身分決定受檢者；取消受檢者端全員清單；受檢者讀總覽、他人、站點、目錄一律 403。

**M2（Patient App）**：8 種排程狀態的白話說明；技術資訊收在「顯示技術資訊」；版本更新提示；讀取失敗自動重試 5 次（2、4、8、15、30 秒）後停止並提供「重新連線」；409 `PLAN_NOT_ACTIVE` 視為等待狀態；401／403 自動登出；登入切換以工作階段編號隔離舊回應。

**W1（Web）**：連線表單新增選填「V2 寫入帳號」；P1 每秒讀取；工作人員頁 P2／P3（只對受檢者的下一項開放開始、一次一個命令、網路中斷可用同一冪等鍵重送）、P4 紀錄；管理頁「動態重排（P5／P6）」卡；V2 受檢者作業頁實際讀取 C02／C04；整合畫面新增 `sessionId` 欄位。沒有寫入帳號時沿用 WS1／WS2。

**M1（Staff App）**：與 W1 相同的選填寫入帳號；P1 輪詢；站點列表 P2（只對所輸入或掃描受檢者的下一項）、P3、P4；白話錯誤與網路中斷重送；P5／P6 卡（A3 定義為工作人員明確下指令的路徑，同一寫入帳號，未擴權）；行動端目錄新增 `sessionId` 欄位。

**E（本輪）**：完整回歸；三端 API 實測工具 `tools/v2_1_live_integration/`（隨機一次性合成帳密、只存在記憶體、不連 Oracle）；本報告。

## 3. 全部相關 Commit

| 項目 | Commit |
|---|---|
| A1 | `2f3896f` 實作、`c25e990` 驗收文件 |
| U1／U2 規劃與 Codex 邊界 | `0bb5bcc` |
| A2 | `2aac642` 實作、`4c4c8bb` 驗收文件 |
| A3 | `9ba7d90` 實作、`cb6305f` 驗收文件 |
| U2 | `cc5a220` 實作、`30e3683` 驗收文件 |
| U1 | `77f0d50` 實作、`4572f2b` 驗收文件 |
| 批次準備 | `4d86dfe`、`0ea0831`、`ea5ef28` |
| M2 | `2f5e0a3` |
| W1 | `4a0e553` |
| M1 | `5f8a6c3` |
| E 結案 | 本報告所在的提交（`git log -1`） |

歷史為線性、沒有合併提交；`d89b8bf..HEAD` 共 116 個檔案（未含本報告），+7,609／−517 行。

## 4. 分支與工作區

- 目前分支 `feature/v2-client-integration`，包含上表全部提交；工作區乾淨，只有未追蹤的 `Claude outputs/`（批次檔與 log，不進 Git）。
- 舊的本機分支 `feature/v2-api-alignment`（A1）、`feature/v2-demo-plan-store`（A2）、`feature/v2-demo-replan`（A3）、`feature/v2-scheduling-progress`（U2）、`feature/v2-patient-accounts`（U1）都是整合分支的祖先，保留未動；另有 `review/5d2-r2-path2`、`tmp/pr18-merge-check-*` 兩個，與本批次無關。
- 遠端：本機 `origin/main` = `d89b8bf`；A1–M1 都沒有推送。Claude 的執行環境無法以 GitHub 認證查詢遠端，**遠端最新狀態未確認**，請在 GitHub Desktop 先 Fetch。

## 5. 測試結果（2026-12-04，使用者 Windows 主機，離線、不連 Oracle）

| 範圍 | 命令 | 結果 |
|---|---|---|
| Python 原型 | `python -B -m pytest -q <prototype>\tests` | 481 通過 |
| Python Stage 03 模型 | `test_stage03_model.py` | 1 通過 |
| Python 排程離線 | `unittest discover -s scheduler-offline` | 14 通過 |
| 展示 fixture 一致性 | `generate_demo_fixtures.py --check` | EXIT 0 |
| Java 離線全回歸 | `mvnw.cmd -B ... -Dscheduler.dynamic.benchmark=true test`（先清除舊 surefire 報告） | 121 個類別、1,526 項：**0 失敗、0 錯誤、3 略過**（`SyntheticCpsatBenchmarkTest` 1、`IntegratedCohortScaleTest` 2，原本就需要另外的系統屬性才執行；100 人情境改由 §7 的實測覆蓋）。沒有任何 Oracle 連線 |
| Web | `npm test`、`npm run build` | 33 個檔案、320 項：**319 通過、1 略過**（既有的選擇性真實後端測試）；建置通過 |
| Patient App | `gradlew testDebugUnitTest --rerun`、`assembleDebug` | **58 項 0 失敗 0 略過**；Debug APK 重新產生（11,640,946 bytes） |
| Staff App | 同上 | **70 項 0 失敗 0 略過**；Debug APK 重新產生（35,907,480 bytes） |

第一次 Android 執行時 Gradle 把單元測試判定為最新而沒有重跑，所以另以 `--rerun` 強制重跑，上表是重跑的結果。本輪回歸沒有出現由本批次造成的失敗，沒有修改或刪除任何測試。

## 6. Web 與兩個 App 的驗收方式與結果

| 用戶端 | 自動化（已通過） | API 實測（真實後端，已通過） | 畫面操作（人工待驗收） |
|---|---|---|---|
| Web 管理員 | P5／P6 卡、錯誤說明（Vitest） | 初排送出與套用、P5、P6、版本一致 | Chrome：產生初排 → 套用 → 動態重排卡產生候選 → 套用 |
| Web 工作人員 | P2／P3／P4、重送、權限（Vitest） | P2、P3、重複送出、過期 revision | Chrome：選站點 → 開始 → 完成 → 紀錄 |
| Web 受檢者 | U1 既有測試 | `/integrated/me` | Chrome：以 P001 登入，看下一站與版本更新 |
| Patient App | 58 項單元測試 | `/integrated/mobile/me` 與 Web 同一份資料 | 模擬器：P001 登入、重排中提示、版本更新提示、停後端看重試、改用 P002 |
| Staff App | 70 項單元測試 | 站點畫面版本與其他三端一致 | 模擬器：寫入帳號登入 → 掃描或輸入 P001 → 開始 → 完成 → P5／P6 |

API 實測工具直接呼叫三個用戶端各自使用的路徑：Web 路徑帶本機 `Origin`；App 路徑帶 `X-HC-Demo-Client`、不帶 `Origin`；P1–P6 用各自的帳號。它證明三端資料來源一致，**不等於畫面點擊驗收**。

人工驗收步驟（Windows）：

```powershell
# 1. 後端：沿用官方啟動器，先補上 A2 寫入帳號與 U1 受檢者帳號（官方啟動器本身不設定這兩項，見 §10-2）
$env:JAVA_HOME = Read-Host 'JDK 17 安裝根目錄'
$python = & .\tools\Initialize-SyntheticScheduler.ps1
$env:V2_DEMO_PLANSTORE_ENABLED = 'true'
$env:V2_EXECUTION_TEST_USERNAME = Read-Host '寫入帳號（不能和展示帳號相同）'
$env:V2_EXECUTION_TEST_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host -AsSecureString '寫入密碼（12 字元以上）')).Password
$env:V2_DEMO_PATIENT_ACCOUNTS_ENABLED = 'true'
$env:V2_DEMO_PATIENT_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host -AsSecureString '受檢者共用密碼（12 字元以上）')).Password
& .\tools\Start-IntegratedSchedulingDemo.ps1 -Python $python            # 100 人加 -Cohort 100
# 2. 前端（另一個終端）：同 HANDOFF_TO_CLAUDE.md，VITE_SCHEDULER_INTEGRATED_ENABLED=true 後 npm.cmd run dev
```

3. Chrome `/admin`：輸入展示帳號與寫入帳號 → 產生初排 → 套用 → 看「排程進度」。
4. 另一個分頁 `/patient`：以 P001 與受檢者密碼登入，記下下一站與版本。
5. `/staff`：選 P001 下一站的站點 → 開始 → 完成；`/patient` 應在數秒內顯示重排中，之後換成新版本。
6. `/admin` 的「動態重排（P5／P6）」→ 產生候選 → 套用；三個分頁的版本一致。
7. 模擬器安裝兩個 Debug APK（位址 `http://10.0.2.2:8080/`）：Patient App 用 P001 登入；Staff App 用展示帳號與寫入帳號登入，輸入 P002 → 開始 → 完成。若寫入被拒為 403「僅允許本機測試」，代表模擬器連入的來源位址不是本機（§10-3）。
8. 用 P002 登入 Patient App，確認看不到 P001；停掉後端，確認 Patient App 自動重試後出現「重新連線」。
9. **兩項檢查同時進行時，請依計畫結束時間先後完成**（§10-1）。

## 7. 100 位受檢者帳號與資料隔離

- 10 人實測：10／10 個帳號各自登入，回應只含自己的資料；100 人實測：**100／100**。
- 以 P001 帳號：讀總覽 403、讀 P002 403、讀目錄 403、讀站點 403、讀 P1 401、錯誤密碼 401、小寫代碼 401；工作人員帳號讀 `/me` 403；讀取帳號送 P5 403。P001 的回應只有自己的檢查（10 人 3 項）。
- Web 路徑與 App 路徑的 P001 資料相同（計畫版本與下一項一致）。

## 8. 初排、重排、進度提示與跨端同步（真實後端實測）

| 項目 | 10 人（COHORT_10，39 項） | 100 人（SCALE_100，632 項，執行一次） |
|---|---|---|
| 初排 | OPTIMAL、Java PASSED，約 2.0 秒 | FEASIBLE、Java PASSED，約 93.2 秒 |
| P2 開始兩項、非下一項被拒、過期 revision 被拒 | 通過 | 通過 |
| 進行中時 P5 被拒（WORK_IN_PROGRESS）、重排延後（replanPending） | 通過 | 延後通過；P5 檢查在該次是腳本時機錯誤（見下） |
| P3 完成、同一冪等鍵 REPLAYED、新鍵 ALREADY_COMPLETED | 通過 | 通過 |
| 自動重排 | ACTIVE，約 2.0 秒 | ACTIVE，約 12.5 秒 |
| 已完成時段保留（新計畫與候選） | 通過 | 通過 |
| P5 候選（Java PASSED、未發布、不改變現行排程）→ P6 套用 → 重複套用 404 | 通過（約 1.9 秒） | 通過（約 12.4 秒） |
| 管理端／P1／受檢者 Web／受檢者 App／工作人員 App 版本一致 | 通過 | 通過 |
| U2 進度 | INITIAL、REPLAN、CANDIDATE 都觀察到 SOLVING → DONE | 同左 |
| 合計 | **31／31 通過**（第三次執行） | 31 項中 29 通過，2 項為腳本本身的問題 |

100 人的 2 項：初排送出回 202（非同步接受，契約本來如此，腳本原本只接受 200）；「進行中時 P5 被拒」在還沒有任何完成紀錄時就檢查，所以後端先回 `NOTHING_TO_REPLAN`。兩者都已修正腳本，並在 10 人重跑通過；依指示不重跑 100 人大型求解。

10 人前兩次執行各有 2 項失敗（自動重排 `REPLAN_FAILED`、P5 422），原因是 §10-1 的缺陷；改為依計畫結束時間先後完成後全部通過。

## 9. 自行決定的設計事項

| 事項 | 決定與理由 |
|---|---|
| 整合分支基底 | `4572f2b`（包含 A1–U1 的最新有效提交），不使用缺少前置成果的遠端 `main` |
| 寫入帳號為選填（W1、M1） | 後端只讓專用寫入帳號使用 P2／P3／P5／P6；不把讀取帳號升級、不放寬權限；沒有寫入帳號時沿用 WS1／WS2 |
| 「開始」只對下一項開放 | 與後端規則相同，避免提供一定被拒的按鈕；Staff App 另以「先辨識受檢者」取得 `next` |
| 網路中斷重送沿用同一冪等鍵 | 伺服器回 REPLAYED，不會重複記錄 |
| 整合畫面與行動端目錄新增 `sessionId` | P1–P6 需要場次代碼；加在回應最後，屬向後相容新增 |
| M1 提供 P5／P6 | A3 文件定義為工作人員明確下指令的路徑，與 P2／P3 同一寫入帳號 |
| M2 重試上限 | 5 次退避後停止，改為手動重新連線 |
| C02／C04 只在 V2 受檢者作業頁開放 | 兩者讀 Oracle 測試資料並需要可信 scope；整合展示沒有資料庫 |
| V2 受檢者作業頁的開始／完成維持停用 | 該頁的正式 Oracle 場次沒有 P1 guard 來源；操作改在三角色工作人員頁 |
| 三端實測用隨機一次性帳密 | 不需要使用者輸入密碼也能驗證同一後端狀態；帳密只在記憶體，執行完即清除 |
| 已知缺陷不在結案輪修正 | §10-1 牽涉 A2 已驗收的展示時間規則與重排輸入，依批次規則回報、由專題負責人決定 |

## 10. 未完成項目與已知缺陷

1. **【已修正：F1，`355dbe9`】（缺陷，A2 展示模式）兩項以上檢查同時進行、且完成順序與計畫結束時間相反時，延後的自動重排會失敗。** 展示環境沒有真實時鐘，完成時間記為「該項的計畫結束時間」（A2 設計）。若先完成計畫較晚結束的檢查、再完成較早結束的，重排看到不合理的時間順序，Python 求解器回 `INPUT_INVALID`，狀態變成 `REPLAN_FAILED`、受檢者端暫停下一站，P5 也回 422。重現：10 人，P001 的 2000（計畫結束 420 秒）與 P002 的 2012（285 秒）同時開始，先完成 2000 再完成 2012。100 人那次剛好順序相符。只用 WS1／WS2、或一次只進行一項時不受影響（WS2 每次完成就重排）。
   - 展示前的避開方式：一次只讓一項檢查進行，或依畫面上的預計結束時間先後完成。
   - 修正選項（需要專題負責人決定，涉及 A2 已驗收的時間規則與重排輸入）：(a) 模擬完成時間取「計畫結束」與「目前最晚事件時間」的較大者，讓時間單調；(b) 展示環境改用以場次開始為基準的伺服器實際經過時間；(c) 延後重排時以最晚完成時間為基準重新整理歷史。不建議修改求解器的輸入驗證。
   - `REPLAN_FAILED` 後管理端「重試重排」很可能用同一份歷史再次失敗，重啟後端可恢復（資料會重設）。
2. 【已處理：F2，`5936b48`】官方啟動器 `tools/Start-IntegratedSchedulingDemo.ps1` 不設定 A2 的寫入帳號與 U1 的受檢者帳號；目前要依 §6 先設環境變數再啟動。可在下一批補成啟動器參數。
3. 【已確認：F3，`4edd588`，15／15，不需修改後端】Android 模擬器經 `10.0.2.2` 連入時，寫入鏈的「只限本機」檢查是否放行尚未實機確認（行動端讀取路徑已可使用，推測相同）。
4. Chrome 與 Android 模擬器的畫面點擊驗收未執行（§6）。
5. C02／C04 的真實資料讀取需要 Oracle 測試資料與可信 scope，本批次只有 mock 測試，沒有連線 Oracle。
6. 與 Codex 分支的衝突檢查無法完成（§11）。
7. 遠端狀態未由 Claude 確認（§4）。
8. iOS 的 V2 完整整合未做（低優先級，契約已在 A1 對齊）。

## 11. Git Push、PR 與合併建議

**最少人工操作：只開一個 PR。** A1–M1 與本報告都在 `feature/v2-client-integration` 上、線性疊在 `d89b8bf` 之後，不需要為每個小功能各開 PR，舊的 A1–U1 本機分支也不需要推送。

GitHub Desktop 操作：
1. Current branch 切到 `feature/v2-client-integration`，按 **Fetch origin**。
2. 若 `origin/main` 仍是 `d89b8bf`：直接 **Publish branch** → **Create Pull Request**（base `main`）。
3. 若 `origin/main` 已前進（例如 Codex 先合入）：用 **Branch → Update from main**（合併，不要重寫歷史）解決衝突後再 Publish。衝突時保留雙方新增的行即可（見下表）。
4. PR 說明可直接引用本報告的 §1、§5、§8、§10；合併由專題負責人 Moriartyhung 審查。

**與 Codex `feature/scheduling-optimization-analytics` 的重疊檢查：未驗證。** 該分支沒有出現在本機分支或 `origin/*`，Codex 工作區 `D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics` 也無法連接到這個工作階段，所以無法做實際比對，**不能宣稱沒有衝突**。依 context 文件記載的 Codex 範圍做靜態判斷：

| 檔案 | 本批次 | 可能的衝突 |
|---|---|---|
| `SchedulerIndependentResultValidator.java`、`v2SchedulerDemoApi.ts`、`V2SchedulerDemoPage.tsx` | 沒有修改 | 無 |
| `frontend/src/App.tsx` | U1 改了 `/patient` 路由 | Codex 若新增分析頁路由，可能相鄰衝突；保留雙方 |
| `frontend/src/pages/admin/AdminPage.tsx` | W1 新增一行 import 與一行 `ReplanPanel` | Codex 若新增導覽連結，保留雙方 |
| `SchedulerDemoSecurityConfiguration.java` | U1 加入受檢者角色與 `/me` 規則 | Codex 的 `/api/v2/scheduler-demo/analytics` 在同一安全鏈下；合併後要確認分析 API 仍是 `V2_READ`＋`V2_PREVIEW`、受檢者帳號 403 |
| `SchedulerDemoConfiguration.java`、`PlanStoreWriteSecurityConfiguration.java` | A2／A3 修改 | Codex 依邊界不修改；若有修改需人工比對 |
| 整合畫面、行動端目錄 | 新增 `sessionId` 欄位 | Codex 依邊界不依賴整合畫面 |

兩個 PR 合併後，建議在 `main` 上重跑一次 §5 的回歸與 `tools/v2_1_live_integration/`（10 人）。

## 12. C01、C03、M4、D04、D08、結束受檢、受檢者名冊的剩餘工作

這 7 項都還沒有後端實作，在 Web、Android、iOS 一律標示「V2.1 待完成（未取消）」、按鈕停用、不送請求，沒有假資料或空殼按鈕。

| 項目 | 剩餘工作 |
|---|---|
| C01 受檢者登記 | `POST /api/v2/sessions/{id}/visits`：檢查需求、選做決策、需求來源的持久化方式待核定；Web 登記表單已有 Demo 版 |
| C03 Visit 詳情 | `GET /api/v2/visits/{id}`；目前以 C02 列表加 C04 組合顯示 |
| M4 報到 | `POST /api/v2/visits/{id}/check-in`；報到後才進入排程的規則需與排程輸入對齊 |
| D04 排入 | `POST /api/v2/tasks/{id}/executions`；與 P2 的關係（是否保留「排隊中」狀態）待決定 |
| D08 中止 | `POST /api/v2/executions/{id}/abort`；中止後的重排輸入與 P1 呈現 |
| #8 結束受檢 | 個人或場次結束的契約尚未規劃 |
| #11 受檢者名冊 | 名冊來源尚未核定（目前 Patient 名稱來自合成 fixture） |

## 13. 可展示與尚不能展示

**可展示（本機合成環境）**：10／30／50／100 人初排與 Java 驗算、套用；受檢者各自登入（Web 與 Patient App 同一身分、看不到別人）；工作人員以 Web 或 Staff App 開始／完成（有寫入帳號）或 WS1／WS2（沒有寫入帳號）；完成後自動重排並保留已完成時段；管理員產生並套用重排候選；三端版本一致；排程進度提示；Patient App 的重排中提示、版本更新與斷線重試；Codex 的最佳化成效分析（在其分支上，未合入）。

**展示時要注意**：兩項以上檢查同時進行時依預計結束時間先後完成（§10-1）；啟動後端要另外設定寫入帳號與受檢者帳號（§6）。

**尚不能展示**：C01、C03、M4、D04、D08、結束受檢、受檢者名冊；正式 Oracle 環境的 P5／P6 與正式身分、TLS、Release（凍結中）；iOS 的 V2 完整流程；C02／C04 在整合展示環境中（需要 Oracle 測試資料與可信 scope）。

## 14. V2.1 完成度重新估算

口徑說明：只依本批次可驗證的成果計算，不含凍結的正式部署工作（06B、Stage 07A、正式 OraclePlanStore、TLS、Release），那些維持原驗收條件、另行估算。

| 範圍 | 完成 | 依據 |
|---|---|---|
| 可操作的合成展示產品（A1–A3、U1、U2、M2、W1、M1，加上排程演算法與動態重排） | 約 85–90% | 8 項都完成並通過自動驗收與三端 API 實測；剩下畫面人工驗收、§10-1 缺陷、啟動器參數 |
| V2.1 產品功能清單（上述 8 項＋Codex X1＋7 項業務功能） | 約 55–60% | 16 項中 8 項完成、X1 完成但未合入、7 項尚未開始 |
| 含 iOS V2 與正式部署 | 明顯較低，本報告不估算 | 正式部署凍結、iOS 未整合 |

下一批建議優先順序（由專題負責人決定）：§10-1 缺陷的處理方式 → 合併本 PR 與 Codex PR → 12/16 展示排練（含 §6 人工驗收）→ M4／C01 等業務功能。
