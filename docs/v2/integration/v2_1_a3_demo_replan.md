# V2.1 A3｜P5／P6 在本機展示 profile

狀態：`DONE / PASS`（2026-12-02 20:45 驗收，分支 `feature/v2-demo-replan`，接在 A2 `feature/v2-demo-plan-store` 的 `4c4c8bb` 之後；實作 commit `9ba7d90`）。

## 1. 結果

| ID | 路徑 | 內容 |
| --- | --- | --- |
| P5 | `POST /api/v2/sessions/{sessionId}/replans` | 不帶本文，必須帶 `X-HC-State-Rev`。伺服器以整合展示既有的重排與 Java 驗算產生候選，**不套用**。回傳 `CANDIDATE_READY`、`javaValidation=PASSED`、`NOT_PUBLISHED`、`SYNTHETIC`，以及基準版本與 revision、候選版本、求解狀態、全部時段 |
| P6 | `POST /api/v2/sessions/{sessionId}/plans/{version}/activate` | 不帶本文，必須帶 `X-HC-State-Rev`。只接受伺服器最近一次由 P5 產生、而且仍然有效的候選，透過既有的 `store.activate` 套用；回傳新版本、前一版本與新的 revision |

- **只在展示模式提供**（`PlanStoreApiMode` 的展示模式，與 A2 相同的開關）。Oracle 測試模式沒有 P5／P6，Oracle 環境的 P5／P6 仍凍結（D01、Supplement 來源條件不變）。
- **安全性沿用 P2／P3**：專用寫入帳號、`V2_READ`＋`V2_EXECUTION_WRITE`、只接受本機來源，並使用 `HC_V2_PLANSTORE_CSRF` cookie 與 `X-HC-V2-CSRF` 標頭。寫入安全鏈的比對範圍只在展示模式加入 P5／P6；Oracle 模式的比對範圍不變。
- **用戶端不能上傳時段**：P5、P6 帶本文一律回 400；時段只來自伺服器求解。

## 2. 規則

| 情況 | 結果 |
| --- | --- |
| 排程不是 ACTIVE，也不是「重排失敗、等待重試」 | 409 `PLAN_NOT_ACTIVE` |
| `X-HC-State-Rev` 不是目前的 revision | 409 `STALE_PLAN` |
| 還沒有任何完成紀錄（重排沒有依據） | 409 `NOTHING_TO_REPLAN` |
| 有檢查進行中 | 409 `WORK_IN_PROGRESS`（與 A2 的限制相同：重排不知道哪些檢查已經開始） |
| 已有求解工作在執行 | 429 `SCHEDULER_BUSY`（和自動重排共用同一個求解工作器） |
| 求解或驗算沒有產生候選 | 422，錯誤代碼為求解結果；導引狀態不變 |
| P6：版本不是目前的候選 | 404 `CANDIDATE_NOT_FOUND` |
| P6：revision 不符，或候選產生後有任何開始或完成 | 409 `STALE_PLAN` |

- P5 求解期間，狀態暫時變成 REPLANNING，和自動重排一樣暫停導引，避免顯示過期的下一站。求解結束後恢復原本狀態，導引繼續使用目前已套用的計畫，直到 P6。
- 已完成的時段原樣保留在候選中（沿用自動重排的組合方式）。
- 有新的完成紀錄時，既有的候選會作廢（自動重排會接手）。
- 自動重排（完成後由伺服器觸發）照舊運作。P5／P6 是設計審查 D-8 方案 A 的「工作人員明確下指令」路徑，例如在自動重排失敗之後使用。

## 3. 驗收

| 測試 | 內容 |
| --- | --- |
| `IntegratedDemoReplanTest` | 沒有完成紀錄、revision 過期、有檢查進行中都被拒絕；求解失敗回 422、不留下候選、不改變導引；沒有候選時 P6 回 404 |
| `IntegratedDemoPlanStoreApiTest` 新增 | 讀取帳號、缺少 CSRF、非本機來源 403；帶本文 400；缺少 revision 400；未知場次 404；版本格式錯誤 400；目前已套用的版本不是候選（404）；都沒有寫入任何資料 |
| `IntegratedDemoReplanRealFlowTest`（真實求解，10 人） | 初排 → P2／P3 完成一項 → 自動重排 → P5 產生驗算通過、未發布的候選，已完成的時段不變，P1 與導引不變 → P6 拒絕未知版本、過期 revision 與本文 → P6 套用，P1 與整合展示畫面都換成新版本 → 再產生一個候選後開始一項檢查：該候選套用被拒（`STALE_PLAN`），P5 回 `WORK_IN_PROGRESS` |
| `IntegratedMobileApiTest` 新增 | 沒有展示開關時沒有 P5／P6 |
| Web | 端點清單加入 P5／P6（後端已實作、尚未啟用）；`openapi.json` 加入 P5／P6，並由契約測試確認一致 |
| 既有測試 | Java 全回歸（Oracle IT 全部略過）、Web 測試與建置 |

100 人的 P5／P6 人工測試，排在 D1 展示排練一起進行。

結果（2026-12-02，Windows，離線，第一次執行即全部通過）：

| 項目 | 結果 |
| --- | --- |
| A3＋A2 測試組（含兩個真實求解 10 人流程） | 85 個測試，0 失敗、0 略過 |
| Java 全回歸 | 118 個測試類別、1,520 個測試：0 失敗、0 錯誤、3 略過（原本就略過）；其中 `IntegratedDemoReplanTest` 3、`IntegratedDemoReplanRealFlowTest` 1、`IntegratedDemoPlanStoreApiTest` 3、`IntegratedDemoPlanStoreRealFlowTest` 1、`IntegratedDemoPlanStoreTest` 4、`IntegratedMobileApiTest` 3 |
| Oracle IT | 全部略過，沒有任何 Oracle 連線 |
| Web | 30 個測試檔，287 通過、1 略過；建置通過 |
