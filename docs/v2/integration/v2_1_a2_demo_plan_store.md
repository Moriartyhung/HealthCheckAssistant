# V2.1 A2｜P1–P4 進入本機展示 profile

狀態：`DONE / PASS`（2026-12-02 20:28 驗收，分支 `feature/v2-demo-plan-store`，接在 A1 `feature/v2-api-alignment` 的 `0bb5bcc` 之後；實作 commit `2aac642`）。

## 1. 結果

本機合成展示環境（`v2-local-dev` 加上整合展示）現在也能使用 P1–P4。Oracle 測試模式的行為不變；兩種模式互斥。

| 項目 | 內容 |
| --- | --- |
| 啟用條件 | profile `v2-local-dev`、`V2_SCHEDULER_INTEGRATED_ENABLED=true`、新開關 `V2_DEMO_PLANSTORE_ENABLED=true`，而且 Oracle 開關（`HC_PLANSTORE_ORACLE_ENABLED`）與 `scheduler-oracle-test` profile 都沒有啟用。少一項，P1–P4、寫入安全鏈與 CSRF 路徑都不存在 |
| 寫入帳號 | 沿用 W2 的專用寫入帳號（作業系統環境變數 `V2_EXECUTION_TEST_USERNAME`／`V2_EXECUTION_TEST_PASSWORD`，不進設定檔）；角色 `V2_READ`＋`V2_EXECUTION_WRITE`；只接受本機來源；CSRF 沿用 `HC_V2_PLANSTORE_CSRF` cookie 與 `X-HC-V2-CSRF` 標頭 |
| 讀取帳號 | P1、P4 沿用一般本機測試帳號（`V2_READ`） |
| 資料 | 整合展示自己的狀態（同一個 `InMemoryPlanStore`、同一個計畫版本與 revision）；沒有任何資料庫連線，結果維持 `SYNTHETIC` |
| 場次與 Task | 展示 fixture 的場次（例如 `9007199254740993`）與 Task；其他場次一律 404 |

## 2. 設計

- **同一套 API 程式。** 沿用 W1 的 `OraclePlanStoreApiController` 與 `OraclePlanStoreApiService`。Controller、寫入安全鏈與 CSRF 端點原本綁在 Oracle profile，改為由 `PlanStoreApiMode` 判斷：Oracle 測試模式或展示模式擇一。Oracle 模式的條件與原本相同。
- **展示接線。** `DemoPlanStoreApiConfiguration` 只在展示模式建立，把 API 服務接到整合展示。Oracle 的 `OraclePlanStoreApiConfiguration` 沒有修改，仍然拒絕和展示同時啟用。
- **寫入一律經過整合展示。** P2／P3 不直接寫入 store，而是交給整合展示服務處理（`IntegratedDemoPlanStore` → `apiStart`／`apiComplete`）。因此 P2／P3 與 WS1／WS2 共用同一份狀態：同一個計畫版本、同一個 revision、同一份完成紀錄。P3 完成之後，會觸發和 WS2 一樣的自動重排與 Java 驗算。
- **順序。** P2 只接受該受檢者在目前計畫中的下一項，並且只在排程為 ACTIVE 時接受；不符合時回 `409 STALE_PLAN`，請用戶端重新讀 P1。已開始或已完成的項目交給 store 判斷，所以重送會得到 `REPLAYED`，重複操作會得到 `ALREADY_STARTED`／`ALREADY_COMPLETED`。
- **時間。** 展示環境沒有真實時鐘，P2／P3 記錄的時間和 WS2 相同：開始取計畫開始時間；完成取計畫結束時間（10、30、50、100 人），單人展示則再加 15 秒。由 `PlanStoreDirectory.simulatedActualSec` 提供；Oracle 模式不提供這個值，仍使用資料庫時鐘。
- **展示不提供套用（activate）。** 套用仍走整合展示原本的流程；P6 屬 A3。

## 3. 限制

- **有檢查進行中時，重排會延後。** 重排的輸入只包含已完成的檢查，不知道哪些檢查已經開始，可能移動進行中的項目，store 會因此拒絕套用。所以只要還有進行中的檢查，完成事件觸發的重排會等到最後一項進行中的檢查完成才開始；在此之前，維持目前已驗算的計畫。讓重排固定進行中的項目，需要修改重排輸入，不在 A2 範圍。
- Web 的 `frontendAvailable` 與 Android 的 `planStoreEnabled` 維持關閉。會使用 P1–P4 的頁面要到 W1／M1 才接上；現在打開只會出現沒有資料來源的按鈕。
- Android 模擬器經 `10.0.2.2` 連到主機時，後端看到的來源位址要在 M1 實測確認，才能通過寫入鏈的本機限制。

## 4. 驗收

| 測試 | 內容 |
| --- | --- |
| `IntegratedDemoPlanStoreTest` | 場次、Task、模擬時間；P2 只接受下一項；重送 `REPLAYED`；過期 revision `STALE_PLAN`；P3 完成後整合展示的完成數、完成清單與自動重排都更新；有檢查進行中時重排延後，最後一項完成才開始 |
| `IntegratedDemoPlanStoreApiTest`（MockMvc） | 展示模式有 API、沒有 Oracle 元件；未登入 401；讀取帳號不能寫（403）；缺少 CSRF 或非本機來源 403；帶本文 400；P1 與整合展示畫面的計畫版本、完成數一致；P2／P3 經 HTTP 寫入後，整合展示、P1、P4 看到同一筆完成 |
| `IntegratedDemoPlanStoreRealFlowTest`（真實求解，10 人） | 初排、套用 → P2／P3 完成一項 → 真實重排與 Java 驗算 → P1 的新版本、前一版本、完成清單和整合展示一致 → WS1／WS2 在新版本上繼續完成另一項 → 用舊 revision 的 P2 被拒絕 |
| `IntegratedMobileApiTest` 新增 | 沒有 `V2_DEMO_PLANSTORE_ENABLED` 時，沒有 P1–P4、寫入鏈與 CSRF 路徑 |
| 既有測試 | Java 全回歸（Oracle IT 全部略過）、Web 測試與建置 |

結果（2026-12-02，Windows，離線，第一次執行即全部通過）：

| 項目 | 結果 |
| --- | --- |
| A2 測試組（含真實求解 10 人流程） | 80 個測試，0 失敗、0 略過 |
| Java 全回歸 | 116 個測試類別、1,515 個測試：0 失敗、0 錯誤、3 略過（原本就略過）；其中 `IntegratedDemoPlanStoreTest` 4、`IntegratedDemoPlanStoreApiTest` 2、`IntegratedDemoPlanStoreRealFlowTest` 1、`IntegratedMobileApiTest` 3 |
| Oracle IT | 全部略過，沒有任何 Oracle 連線 |
| Web | 30 個測試檔，287 通過、1 略過；建置通過 |
| 範圍 | 只修改後端 security、scheduling/oracle、scheduling/demo、Web 端點說明文字、`openapi.json` 說明文字與本文件 |

## 5. 啟動方式（展示機）

在原本整合展示的環境變數之外，再設定：

```
V2_DEMO_PLANSTORE_ENABLED=true
V2_EXECUTION_TEST_USERNAME=<專用寫入帳號，不可與 V2_TEST_USERNAME 相同>
V2_EXECUTION_TEST_PASSWORD=<至少 12 字元，啟動時手動輸入>
```

不設定 `V2_DEMO_PLANSTORE_ENABLED` 時，展示環境與 A2 之前完全相同。
