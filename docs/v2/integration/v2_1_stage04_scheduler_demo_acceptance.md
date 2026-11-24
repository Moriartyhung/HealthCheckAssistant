# V2.1 第四階段整合驗收

2026-11-19（Asia/Taipei），本機回圈環境，Spring Boot 3.5.9／Java 17、Vite 8.3.1、Python 3.14、OR-Tools 9.15.6755。Spring 和 Vite 分別綁定 127.0.0.1:8080 及 127.0.0.1:5173。正式資料庫實機測試排除，測試的 JDBC 設定指向不可用的本機端點。

## 真實 HTTP 與 Solver

`test_demo_api_live.py` 經 Vite 代理呼叫 Spring Boot，實際驗證目錄、獨立 CSRF、重複工作、四策略相同 input hash、Java 驗算、結果群組及已知無解。Admin 路由透過 Vite 回 HTTP 200。三人流程四策略皆 `OPTIMAL`，依總等待、完工、最大等待、總逾時排列，目標依序為 120、165、90、15 秒。按站和按人回傳的是相同指派。總等待策略在站點 6 依序安排任務 41 的 15–45、42 的 45–90、40 的 90–180 秒。容量不足案例證明 `INFEASIBLE` 且回傳空指派。所有結果 `NOT_PUBLISHED`。

服務測試另覆蓋工作容量上限與所有權、錯誤輸出、逾時、子程序無法啟動，以及有異常證明的 `INFEASIBLE` 回傳。Java 保留既有異常 Solver 分數拒絕測試；展示回傳沒有未驗算指派。

## 回歸驗證（基準 `7f1dcdf`）

- Backend 979 項通過，0 failures、0 errors、0 skipped。執行離線 Maven 測試，正式 Oracle 整合及已另外執行的規模 Benchmark 不包含在此計數。
- Frontend 24 個測試檔、213 項通過，TypeScript 和 Vite build 成功。本機測試使用既有相依套件，未變更鎖定檔。
- Python 原型 481 項及 v0.3 策略 3 項通過。展示 fixture 重新產生核對通過。

## 5／20／50 人規模測試

沿用 R1 產生器、合成軟期限 2700 秒、單 worker、每策略 5 秒上限。12 個案例皆通過 Java 驗算。各規模內四種策略的 input hash 相同。完整 objective、bound、gap、runtime、共同比較指標及發布狀態見 [實測 JSON](v2_1_stage04_scheduler_demo_scale.json)。

| 受檢者 | 總等待 | 完工 | 最大等待 | 總逾時 |
| ---: | --- | --- | --- | --- |
| 5 | OPTIMAL · 0 | OPTIMAL · 1635 | OPTIMAL · 0 | OPTIMAL · 0 |
| 20 | FEASIBLE · 2238 | OPTIMAL · 2145 | FEASIBLE · 45 | OPTIMAL · 0 |
| 50 | FEASIBLE · 5055 | OPTIMAL · 3300 | FEASIBLE · 571 | FEASIBLE · 1590 |

表內數字為各策略自己的 objective 秒數。20 人與 50 人兩種等待策略各點的 bound 為 0，gap 為 100%。50 人總逾時的 gap 為 63.77%。這些有可行解的測點均維持 `FEASIBLE`。原有 41 點 Benchmark 檔案保持原始內容。

## Windows 11 Chrome 人工驗收（基準 `7f1dcdf`）

依使用者回報，在 `review/v2.1-scheduler-demo` 使用本機測試身分成功登入並載入三人合成情境。四種策略全部為 `OPTIMAL`，Java 驗證均通過，輸入雜湊相同，發布狀態均為 `NOT_PUBLISHED`。

| 策略 | 目標值（秒） |
| --- | ---: |
| `MIN_TOTAL_WAITING_TIME` | 120 |
| `MIN_MAKESPAN` | 165 |
| `MIN_MAX_WAITING_TIME` | 90 |
| `MIN_TOTAL_TARDINESS` | 15 |

- 依站點查看站點 6 的 `BLOOD_DRAW` 色條，再核對受檢者 `SYN-STRATEGY-3` 明細。兩處均顯示 90–180 秒。
- 「5 人容量不足」回傳 `INFEASIBLE`，畫面沒有有效指派。
- 原有 `/admin` 可開啟。離線資料庫環境下，原有資料查詢未驗收。

## Windows 11 Chrome 人工複驗（基準 `c5f7152`）

依使用者回報，以下項目在 Windows 11 Chrome 複驗通過。

- 甘特圖色條與下方明細文字不再重疊。
- 求解時間正確顯示三位小數。
- `INFEASIBLE` 顯示「沒有可行排程，無指派需要驗證」。
- 四種策略均可求解，Java 驗證通過，且輸入雜湊相同。
- 原有 Admin 頁面導覽正常。

基準前端回歸為 24 個測試檔、218 項通過，TypeScript 與 Vite build 成功。即時求解中停用按鈕、子程序異常時隱藏指派已有自動化證據，這次人工複驗回報未涵蓋這兩個畫面。

## Windows 11 Chrome 最終人工驗收（基準 `65840c2`）

依使用者回報，三人案例的四種策略均為 `OPTIMAL`，Java 驗證通過，目標值依上表為 120、165、90、15 秒。同批比較使用相同 input hash，所有排程均為 `NOT_PUBLISHED`。

- 甘特圖未再遮住文字。站點 6 的 `BLOOD_DRAW` 指派為 90–180 秒，與受檢者明細一致。
- 求解時間顯示三位小數。桌面版相對差距顯示兩位小數百分比，例如 `0.00%`，數字維持單行。
- 四個策略名稱在桌面及窄視窗均可完整閱讀，窄視窗可在表格內水平拖動。
- 五人容量不足顯示 `INFEASIBLE`、Java 驗證「不適用」、「沒有可行排程，無指派需要驗證」及未發布，畫面無有效指派。
- 原有 `/admin` 可正常開啟。

## 結案修正與剩餘驗收

- 求解狀態欄保留最小寬度，`OPTIMAL`、`FEASIBLE`、`INFEASIBLE` 等狀態碼維持單行。錯誤代碼另列，窄視窗保留表格內部水平捲動。API 回傳、Solver 狀態與 Java 驗證邏輯維持原樣。
- 前端完整回歸 24 個測試檔、220 項通過，TypeScript 與 Vite 建置成功。新增測試涵蓋四種狀態碼、欄位最小寬度及內部捲動容器。
- **Windows 11 Chrome 結案人工複驗（基準 `a76d698`）。** 依使用者回報，四策略比較表的 `OPTIMAL` 已完整顯示且維持單行。390 px 窄視窗可在表格內水平捲動至最右側，「相對差距」顯示 `0.00%`，沒有換行或裁切。本次以使用者的人工驗收回報為證據。
- 即時求解中按鈕停用及 Solver 子程序異常只有自動化驗收證據。原有 Admin 正式資料查詢未驗收。

## 交付範圍與第五階段前置條件

- 第四階段交付本機合成排程 API、四策略與共同指標、Java 獨立驗算、Admin 甘特圖與明細、5／20／50 人規模基線。展示預設關閉，限回圈位址、測試身分與固定合成情境，單一求解工作，結果只暫存在記憶體並維持 `NOT_PUBLISHED`。 [API 契約與操作](v2_1_stage04_scheduler_demo.md)
- 第四階段已通過人工結案審核。第五階段範圍仍須另行明確核定。正式資料維持 `ACCESS_DENIED`。若未來範圍涉及正式資料，須依既有 Roadmap 另審正式身分與授權來源、核定版本與撤銷證據、唯讀一致快照及正式傳輸能力。正式寫入與發布另外放行。 [正式整合 Roadmap](scheduler_v02_formal_integration_roadmap.md)
