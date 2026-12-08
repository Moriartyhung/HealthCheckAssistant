# V2.1 產品完成計畫（2026-12-01）

**前提：**
- 06D-2 已 PASS／CLOSED。開發重心轉向可操作產品（API、Web、Patient App、Staff App）。
- **凍結項目（不取消原驗收條件）：** 06B、Stage 07A 正式驗收、正式 OraclePlanStore 切換、TLS、正式部署。
- 已完成、不再列為工作：OR-Tools 初排、靜態排程、動態重排、12 個動態情境、Oracle 快照整合。
- 所有新功能都在既有的本機合成展示 profile（`v2-local-dev`）與 `InMemoryPlanStore` 上完成，結果維持 `SYNTHETIC / NOT_PUBLISHED`，不新增資料庫或安全性驗收階段。
- 現況依據見 [`v2_1_remaining_work_inventory.md`](v2_1_remaining_work_inventory.md)。

## 0. Git 整合方案（不 Push、不 Merge，由使用者執行）

**現況**（本機狀態；遠端狀態以 2026-12-01 13:01 Windows fetch 為準，這台 VM 無法連 GitHub）：

| 分支 | 狀態 |
| --- | --- |
| `main` | `c5afe6c`（PR #17 合入後）；`origin/main` 相同 |
| `feature/oracle-persistence`（PR #18） | 本機 `0794416`，比 `main` 多 20 個 Commit；`origin` 在 13:01 時為 `45ce3fd`，本機有 6 個未推送（`d7a6489`、`cb69890`、`42d6211`、`2dd18bd`、`38f06f6`、`0794416`）。13:01 的 merge-check：`MERGE=CLEAN`，Java 1,467 項 0 失敗，兩個 APK 建置成功。PR #18 為 Open、未 Merge |
| `review/5d2-r2-path2` | 從 `feature/oracle-persistence` 的 `0794416` 直接延伸，多 19 個 Commit（`a52f386` 至本計畫所在的 Commit），內容是 5D-2 與 06D-2 的全部成果；`feature/oracle-persistence` 沒有任何 Commit 不在本分支內 |
| 與 `main` 的關係 | `main` 有 2 個 Commit 不在本分支（PR #17：`e4cefe9` 與合併 Commit，只改前端）。本分支對 `main` 的修改是 backend、docs、`PROJECT_STATUS.md`、`mobile-app/build-debug.ps1`。**兩邊修改的檔案沒有重疊**，`git merge-tree` 沒有衝突 |

**建議方案 A（單一 PR）：**
1. 把本機 `feature/oracle-persistence` fast-forward 到 `review/5d2-r2-path2`（嚴格後代，不需要 merge Commit）。
2. 用 GitHub Desktop 推送 `feature/oracle-persistence`，讓 PR #18 一次包含 Plan-Store、W1–W3、5D-2、06D-2。
3. 更新 PR #18 描述，補上 5D-2、06D-2 結案與六項限制。
4. 重跑既有的 `run-pr18-merge-check.ps1`（離線全回歸與兩個 APK，不連 Oracle；不屬於實機測試）。
5. 由專題負責人 Moriartyhung 審查並 Merge。

合入後，Oracle IT 預設全部跳過，P1–P4 Oracle 版預設停用，不影響 `main` 的展示。

**替代方案 B（分開 PR）：** 先 Merge PR #18（`0794416`），再以 `review/5d2-r2-path2` 對 `main` 開第二個 PR。好處是審查範圍較小，缺點是要多跑一次 merge-check、多一次審查。

PR #18 實際的遠端狀態，請在 Windows 上以 GitHub Desktop 或 `git fetch` 確認；本計畫沒有重新取得遠端狀態。

## 1. 最短完成路線

```
G1 Git 整合 ──► A1 API 清單對齊 ──► A2 P1–P4 進入展示 profile ──► A3 P5／P6 ──┬─► W1 Web
                                                                              ├─► M1 Staff App
                                                                              └─► M2 Patient App
D1 12/16 展示排練（只依賴 G1，可與 A1–M2 平行）
```

成本以「一位開發者＋AI 協助」的人日估計，不含使用者的人工驗收時間。

| ID | 交付成果 | 依賴 | 成本 | 驗收標準 |
| --- | --- | --- | --- | --- |
| **G1** Git 整合 | 依 §0 方案 A，把 5D-2／06D-2 合入 PR #18，更新 PR 描述，提出 merge-check 結果 | — | 0.5 | merge-check：Java 全回歸 0 失敗、Oracle IT 全跳過、Python／Web／兩個 APK 通過；負責人 Merge |
| **A1** API 清單對齊 | Web `plannedEndpoints.ts`、Android `StaffV2Api`／`PatientV2Api`、iOS `StaffV2Repository`／`PatientV2Repository`、`mobile-app/openapi.json` 改成實際狀態：P1–P4 使用實際路徑；D05／D07 改指向 P2／P3；C01／C03／M4／D04／D08／#8／#11 標示「待完成（後端未實作）」，對應操作停用（2026-12-01 16:25 決定：屬 V2.1 待完成，可依展示時間延後，不是取消）。詳細清單見 [`v2_1_a1_api_alignment_list.md`](v2_1_a1_api_alignment_list.md) | G1 | 1 | 三個用戶端單元測試通過；沒有任何用戶端呼叫後端不存在的路徑（除非標示 `backendImplemented=false` 且介面上停用） |
| **A2** P1–P4 進入本機展示 profile | 在 `v2-local-dev` 新增設定：讓既有 `OraclePlanStoreApiService` 使用整合展示的同一個 `InMemoryPlanStore`，並提供展示用 `PlanStoreDirectory`（場次、Task 取自展示測試資料，時間取自展示時鐘）；沿用既有 CSRF 與本機合成身分。Oracle profile 不變 | A1 | 2 | MockMvc：P1 狀態等於整合展示狀態；P2／P3 冪等、版本衝突、錯誤對應與 W1 相同；經 WS1／WS2 或 P2／P3 寫入的結果一致；預設與 Oracle profile 的 Bean 清單不變；全回歸 0 失敗 |
| **A3** P5／P6（展示 profile） | P5 `POST …/replans`：呼叫整合展示既有的重排與 Java 驗算，回傳候選（版本、驗算結果、`NOT_PUBLISHED`）。P6 `POST …/plans/{version}/activate`：只接受伺服器產生的候選與相符的 revision，透過既有 `store.activate` 套用 | A2 | 3 | MockMvc／HTTP：候選 `CANDIDATE_READY / PASSED`；用戶端上傳時段、過期 revision、未知版本都被拒絕；已完成與進行中的時段保留；10 人自動化測試、100 人人工測一次；Oracle 環境的 P5／P6 仍受凍結條件限制 |
| **W1** Web 改用 V2 API | 工作人員頁：開始／完成改用 P2／P3，狀態取自 P1；管理頁：重排改用 P5，套用改用 P6；開放 Visit／Task 列表（C02／C04）。以 `main` 的 PR #17 介面為基礎 | A3 | 3 | `npm test`、`npm run build` 通過；整合頁測試改用 V2 路徑；Chrome 人工走完 10 人與 100 人的初排 → 開始／完成 → 重排 → 套用 |
| **M1** Staff App（Android） | 用 P2／P3 取代 `planned(...)` 佔位程式，站點佇列取自 P1；保留 100 人展示入口 | A2（P5／P6 的按鈕需 A3） | 3 | 單元測試；Debug APK 建置成功；模擬器走完一次開始 → 完成，Web 與 Patient App 在一次重排週期內看到新版 |
| **M2** Patient App（Android） | 顯示排程版本與「重排中」狀態（P1 或既有行動端點）；`PLAN_NOT_ACTIVE` 時的提示與自動重試 | A2 | 1 | 單元測試；Debug APK；模擬器上重排期間顯示提示，套用後顯示新的下一站 |
| **D1** 12/16 展示排練 | 在展示機用 `main`（G1 後）重建環境；完整排練初排 → 套用 → App 操作 → 重排；人工驗收 100 人 WS1／WS2 並量測時間；準備 30／50 人備案與限制說明 | G1 | 2 | 排練紀錄（時間、截圖）；備案切換在 5 分鐘內完成；限制說明經負責人確認 |

**合計：** 關鍵路徑 G1 → A1 → A2 → A3 → W1 約 9.5 人日；M1、M2 與 W1 可平行，全部約 13.5 人日；D1 另計 2 人日。

## 2. 12 月 16 日展示

- **必要：** G1、D1。目前 `main` 上的三角色整合展示與 Android Debug App 已可展示，不需要新功能。
- **建議：** A1（避免現場出現指向不存在路徑的按鈕）。
- **時程允許再做：** A2、A3、W1、M1、M2。建議 12 月 10 日決定是否納入展示；沒有完成的項目以 `main` 現況展示，不在展示前一週合入未經回歸的功能。
- **不屬於展示：** iOS、Oracle 實機操作（以 5D-2／06D-2／W3-HTTP 驗收文件呈現）。

## 3. V2.1 待完成、可依展示時間延後（未取消）

- C01 登記、C03 Visit 詳情、M4 報到、D04 排入、D08 中止、#8 結束受檢、#11 受檢者名冊：**V2.1 範圍內的待完成功能**，排在 A1–M2 之後，依 12 月 16 日展示時程延後，不取消。
- 100 人 HTTP 自動化測試與記憶體量測。
- 低優先：iOS 串接、重排最少變動目標。
- 凍結項目解凍後：06B 正式來源、Stage 07A、正式 OraclePlanStore 切換、Oracle 環境的 P5／P6、正式身分與授權、TLS、Release 部署。

## 4. 2026-12-02 新增需求（系主任展示回饋）

系主任觀看展示後，提出「如何證明排程最佳化的成效」，V2.1 因此新增三項。這三項都不重新開發既有排程演算法，也不新增底層驗收階段；A2、A3 照原定順序進行，不受影響。

| ID | 交付成果 | 負責 | 依賴 | 成本 | 驗收標準 |
| --- | --- | --- | --- | --- | --- |
| **X1** 排程最佳化成效分析 | 一般排程與最佳化排程比較、四種策略比較、量化指標、甘特圖 | Codex（獨立開發） | `main` | 由 Codex 估計 | 由 Codex 提出；並行開發邊界見 [`v2_1_parallel_development_boundaries.md`](v2_1_parallel_development_boundaries.md) |
| **U2** 排程進度提示 | 初排與動態重排期間，Web 管理頁、Staff App 與 Patient App 顯示**真實**的工作狀態：排隊中、求解中、驗算中、完成、失敗。另外顯示由伺服器時間計算的經過時間，以及完成後的求解狀態（例如 OPTIMAL／FEASIBLE）和 Java 驗算結果（PASSED／FAILED）。沿用既有的工作查詢與輪詢，不使用假的百分比進度條 | Claude | A3 | 1.5 | MockMvc：工作從建立、求解、驗算到完成，狀態依序正確；經過時間只取自伺服器；失敗與逾時都有對應狀態。Web 測試：顯示的狀態、時間與結果和伺服器回應一致。10 人自動化測試；100 人人工測一次並記錄實際耗時 |
| **U1** 受檢者測試帳號 | 100 位合成受檢者各有自己的測試帳號，只在本機合成展示 profile 使用；帳密不進 Git，由本機產生後載入。Web 與 Patient App 使用同一套身分識別：登入後，伺服器依登入身分決定受檢者，不接受用戶端指定 `patientId`。取消受檢者端的全員選擇清單；工作人員與管理端維持不變 | Claude | A3、U2 | 2.5 | MockMvc：受檢者 A 讀不到 B 的資料（403）；受檢者角色不能存取全員清單與工作人員功能；未登入回 401。Web 與 Patient App 用同一組帳密都能登入，看到相同的下一站。Patient App 單元測試與 Debug APK 建置成功 |

**順序：** A2 → A3 → U2 → U1 → W1／M1／M2。U1 會改 Patient App 的登入流程，所以排在 M2 之前，M2 直接以 U1 的身分識別為基礎。

**範圍說明：** U1 的測試帳號屬於合成展示用，不等同正式身分與授權；正式身分與授權仍在凍結項目中（§3），解凍條件不變。

**12 月 16 日展示：** X1 與 U2 直接回應系主任的問題，建議優先納入；U1 視 12 月 10 日的進度決定。未完成的項目不在展示前一週合入未經回歸的功能（§2 原則不變）。

