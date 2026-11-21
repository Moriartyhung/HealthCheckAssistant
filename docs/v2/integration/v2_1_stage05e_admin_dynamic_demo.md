# V2.1 Stage 05E｜Admin Web 動態排程展示

## 操作範圍

在本機 Admin 的「V2 排程展示」連線後，開啟「動態重排」。情境、事件步驟和 Visit alias 由動態目錄提供，策略沿用初排 API 公布的四種選項。選項切換會清除前一組推薦、診斷和候選。既有初排執行、四策略比較、甘特圖及個人明細仍由原本的操作入口提供。

「查看基準下一站」只讀取指定基準的推薦與有效性，包括等待、前置阻擋、已完成、缺資料、與失效原因。「執行動態重排」提交後，頁面顯示受理、執行及完成／拒絕狀態。成功時另外呈現動態候選下一站、原始與候選甘特圖、逐 occurrence 差異及 Java 驗算指標。合成畫面及候選標記「模擬資料／尚未發布（`NOT_PUBLISHED`）」。

[展示頁](../../../frontend/src/pages/admin/V2SchedulerDemoPage.tsx) · [動態操作區](../../../frontend/src/pages/admin/V2SchedulerDynamicDemo.tsx) · [結果呈現](../../../frontend/src/pages/admin/V2SchedulerDynamicResult.tsx) · [共用時間軸](../../../frontend/src/pages/admin/SchedulerTimeline.tsx) · [展示樣式](../../../frontend/src/pages/admin/v2SchedulerDemo.css)

## API 串接與工作生命週期

沿用 [05D API 契約](v2_1_stage05d_dynamic_demo_api.md) 與 [既有展示 transport](../../../frontend/src/api/v2SchedulerDemoApi.ts)，動態回應解析在 [v2SchedulerDynamicDemoApi.ts](../../../frontend/src/api/v2SchedulerDynamicDemoApi.ts)。

| 操作 | HTTP 路徑 | 前端使用方式 |
| --- | --- | --- |
| 讀取動態目錄 | GET `/api/v2/scheduler-demo/dynamic/scenarios` | 開啟或重新載入區域後取得白名單選項與版本。策略沿用 GET `/api/v2/scheduler-demo/strategies`。 |
| 基準下一站 | GET `/api/v2/scheduler-demo/scenarios/{id}/steps/{stepId}/baseline-next/{visitAlias}` | 傳基準 run、基準修訂與 snapshot hash 標頭。只有 GET。 |
| 取 token | GET `/api/v2/scheduler-demo/csrf` | 沿用展示憑證、同源 cookie 與既有遮罩 token。必要目錄讀取先完成。 |
| 送出重排 | POST `/api/v2/scheduler-demo/scenarios/{id}/replans/{stepId}/{strategy}` | URL 使用白名單選項，標頭帶 `X-HC-Scheduler-Baseline-Run`、`X-HC-Scheduler-Baseline-Revision`、`X-HC-Scheduler-Snapshot`、`X-HC-Scheduler-Visit`、`X-HC-SCHEDULER-CSRF`。請求無 body 與 query。使用 HTTP 202 的工作 ID。 |
| 輪詢／查核結果 | GET `/api/v2/scheduler-demo/dynamic/jobs/{id}` | 受理後立即讀取，執行中約每 300 ms 輪詢。比對工作 ID、情境、步驟、alias、策略、基準、快照、觀測與政策版本。 |

取 token 與 POST 是同一個序列化操作。Chrome 用同源 Web Lock 協調初排與動態 API 的 GET、POST，涵蓋同源展示分頁。缺少 Web Locks 的瀏覽器使用分頁內共用佇列。同一瀏覽器內另外發出的展示請求若繞過這個 client，仍可能碰到 05D 已知的 cookie 清除行為。提交 403 會提示檢查 CSRF 或權限，由操作員決定是否重新提交。

工作中停用重複提交。切換選項、收合或離開頁面會取消前端等待並丟棄遲到回應，伺服器工作維持其既有生命週期。前端等待上限為 35 秒。成功展示期間每 5 秒讀取既有工作，更新查詢時的推薦與有效性。再查核回傳過期、拒絕或連線失敗時撤下候選，查核請求有 5 秒等待上限。伺服器仍負責授權、版本、容量上限及 TTL。

| 狀態 | 介面處理 |
| --- | --- |
| `CANDIDATE_READY` | 只有 `OPTIMAL`／`FEASIBLE`、Java `PASSED`、版本吻合且候選為 `NOT_PUBLISHED` 才顯示。 |
| `DATA_INCOMPLETE`、`POLICY_UNRESOLVED`、`FIXED_ASSIGNMENT_CONFLICT`、`INFEASIBLE` | 顯示各自的拒絕原因。固定占用衝突有站點與區間時一併顯示。 |
| `UNKNOWN`、`SOLVER_TIMEOUT`、`SOLVER_ERROR`、`CHECK_FAILED` | 區分求解不明、求解逾時、子程序錯誤與 Java 驗算失敗。 |
| `STALE_SNAPSHOT`、HTTP 409 | 撤下候選並停用提交，提示重新載入目錄。即使基準拒絕回應的版本為 null，也顯示其有效性狀態。 |
| HTTP 404、HTTP 429 | 404 提示工作或情境已不存在，須重新載入。429 顯示 `SCHEDULER_BUSY`，可手動重試。 |
| HTTP 401、HTTP 403 | 401 清除頁面憑證並要求重新連線。403 提示拒絕原因，提交時明列 CSRF 及權限可能性。 |

## 推薦、甘特圖與指標

- 兩種下一站各自顯示站點／位置、檢查定義與 occurrence、時段、狀態、原因和版本。保留服務回傳的合成識別碼。可出發時仍須遵循預計服務時段。若有最早出發錨點與依站點時段建議出發時間，兩者分欄顯示。時間均為場次秒。
- 原始與候選重用同一甘特圖元件與場次尺度，均可切換 `byVisit`／`byStation`。差異表按 Visit、Task 和 occurrence 顯示原／新站點、時間、順序、影響欄位及原因。完成／取消／略過等排除狀態附於差異表，執行中固定與人工鎖定有文字標示。
- 指標取自 Java 已驗算資料，包含等待、完成時點、Makespan、逾時與 Objective Score。`metricsComparable=true` 時顯示同範圍的候選減基準，精度最多保留三位小數；`false` 時保留原路線與基準違反條件、顯示候選獨立數值，差值欄不顯示。空值以「—」呈現。
- T11 使用服務核對過的合成證據欄位，向使用者顯示適用性、進食觀測和 `POLICY_UNRESOLVED`。動態 SOFT 權重仍待核定，Objective Score 尚未納入 T11。[05C 規格](v2_1_stage05c_next_station_and_metrics.md)

## 驗證紀錄

| 驗證 | 實際命令／方式 | 涵蓋範圍 |
| --- | --- | --- |
| 前端完整測試 | `npm.cmd --prefix frontend test` | 26 份測試檔、246 項通過。涵蓋目錄、步驟、alias、單純基準 GET、CSRF 順序／拒絕、提交／輪詢、停用重送、候選、固定項、指標不可比較、各拒絕情境、404／429、過期後撤下、切換及卸載、版本／發布狀態防護、可鍵盤聚焦的捲動區及既有前端功能。 |
| 前端建置 | `npm.cmd --prefix frontend run build` | TypeScript 與 Vite 建置成功。 |
| Java 回歸 | `mvn -o -f backend/pom.xml test` 加固定的 `scheduler.dynamic.python`、`scheduler.strategy.python`、`scheduler.cpsat.python`、`scheduler.cpsat.prototype` 和 `scheduler.test.python` 本機參數 | 1069 項計入，1068 項通過、1 項選用效能基準跳過。涵蓋第四階段、05B S01–S12、05C 推薦與指標、05D API 及既有後端測試。 |
| Python 回歸 | 固定 Python 執行 `-B scheduler-offline/generate_dynamic_demo_fixtures.py --check` 與 `-B -m unittest discover -s scheduler-offline` | 情境資源與產生器相符，9 項測試通過。 |
| 真實 Chrome 瀏覽器 | `node frontend/tests/scheduler-dynamic-chrome.mjs` | Chrome 157 無頭模式，實際經 Vite 代理、打包 Spring Boot、Python CP-SAT 與 Java 驗算。結果見下。 |

[前端 transport 測試](../../../frontend/src/api/v2SchedulerDynamicDemoApi.test.ts) · [操作區測試](../../../frontend/src/pages/admin/V2SchedulerDynamicDemo.test.tsx) · [Chrome 測試](../../../frontend/tests/scheduler-dynamic-chrome.mjs) · [第四階段驗收](v2_1_stage04_scheduler_demo_acceptance.md)

Chrome 以固定測試身分連到 loopback Vite 與已打包的 Spring Boot。運行前設定 `SCHEDULER_CHROME`、`SCHEDULER_TEST_USER`、`SCHEDULER_TEST_PASSWORD`。後端沿用 05D 的 `v2-local-dev` 啟動方式，Python 及腳本位置指向本機固定執行環境與 `scheduler-offline`。資料庫設定只指向離線 loopback 占位端點。

- 桌面 1280 px，`routine / after-first`、`SYN-V1`、`MIN_MAKESPAN`。基準下一站 S2 讀取只有 GET，動態候選下一站改為 S1。Network 事件觀察到 `/csrf` 緊鄰重排 POST，POST 202、工作 GET 200，Java 驗算通過、候選 Objective Score 70、`NOT_PUBLISHED`，T11 顯示 `FOOD_INTAKE_OBSERVED`。
- 窄視窗 390 px，情境、步驟、alias、策略及兩個主要按鈕均落在視窗內。差異表可視寬度 289 px，內容 570 px，可捲至最右端 281 px。容量下降時可查看基準診斷，候選指標仍顯示，差值欄已隱藏。
- 缺位置與觀測過期均有明確拒絕，沒有候選推薦。已過期情境的基準 GET 顯示版本尚未通過驗證，沒有提交工作。
- 第四階段四策略在 390 px 下皆顯示完整的 `OPTIMAL` 與 `0.00%`，比較表捲動至最右端 739 px。

## 驗收邊界

本階段證據含真實 Chrome 自動化，人工操作驗收仍待完成。展示候選依已核定的合成資料、短期工作與查核結果呈現。正式觀測來源、T11 動態權重與發布流程仍依 [05A 待核定事項](v2_1_stage05a_open_decisions.md) 處理。Stage 05E 停在人工驗收點。
