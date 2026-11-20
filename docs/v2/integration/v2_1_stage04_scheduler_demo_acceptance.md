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

## 策略比較表最後修正

- 「相對差距」欄顯示至小數點後兩位百分比，範例為 `0.00%`、`17.42%`、`35.29%`。缺值顯示「—」。API 與 Java 驗算繼續使用原始數值。
- 策略欄保留最小寬度，按鈕可換行及隨內容增高。窄視窗的水平捲動限制在比較表容器內。
- 前端完整回歸共 24 個測試檔、219 項通過，TypeScript 與 Vite build 成功。新測試核對百分比與缺值、四個策略名稱，以及捲動容器和欄位的 CSS 規則。

**驗收狀態**　自動化驗收通過，人工複驗待補。在 Chrome 以一般桌面及窄視窗開啟三人策略比較，確認百分比維持單行、四個策略名稱完整，並能水平捲動至最後一欄。 [本機啟動方式](v2_1_stage04_scheduler_demo.md#執行與限制)
