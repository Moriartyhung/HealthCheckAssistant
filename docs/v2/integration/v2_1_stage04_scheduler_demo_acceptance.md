# V2.1 第四階段整合驗收

2026-11-19（Asia/Taipei），本機回圈環境，Spring Boot 3.5.9／Java 17、Vite 8.3.1、Python 3.14、OR-Tools 9.15.6755。Spring 和 Vite 分別綁定 127.0.0.1:8080 及 127.0.0.1:5173。正式資料庫實機測試排除，測試的 JDBC 設定指向不可用的本機端點。

## 真實 HTTP 與 Solver

`test_demo_api_live.py` 經 Vite 代理呼叫 Spring Boot，實際驗證目錄、獨立 CSRF、重複工作、四策略相同 input hash、Java 驗算、結果群組及已知無解。Admin 路由透過 Vite 回 HTTP 200。三人流程四策略皆 `OPTIMAL`，依總等待、完工、最大等待、總逾時排列，目標依序為 120、165、90、15 秒。按站和按人回傳的是相同指派。總等待策略在站點 6 依序安排任務 41 的 15–45、42 的 45–90、40 的 90–180 秒。容量不足案例證明 `INFEASIBLE` 且回傳空指派。所有結果 `NOT_PUBLISHED`。

服務測試另覆蓋工作容量上限與所有權、錯誤輸出、逾時、子程序無法啟動，以及有異常證明的 `INFEASIBLE` 回傳。Java 保留既有異常 Solver 分數拒絕測試；展示回傳沒有未驗算指派。

## 回歸驗證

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

## 瀏覽器缺口及人工操作

電腦操作工具的 in-app 瀏覽器連線逾時，切換 Windows Chrome 時工具無法確認目前網址並停止本輪操作。未完成瀏覽器點擊與視覺驗收，本輪沒有實際頁面截圖。React 測試覆蓋兩種甘特圖視圖的時間位置、受檢者表格、策略比較、輸入雜湊不符和失敗隱藏指派。這些測試及真實 HTTP 結果提供分層證據。

依 [本機啟動方式](v2_1_stage04_scheduler_demo.md#執行與限制) 啟動後，進入 Admin 的 V2 排程展示並以本機測試身分連線。選擇「三人策略對照」及「比較四種策略」，核對上列目標值、比較欄位與合成未發布標示。切換「依站點」查看任務起訖秒數，與「受檢者排程明細」交叉核對。選擇「5 人容量不足」執行單策略，預期出現 `INFEASIBLE` 且沒有甘特圖。
