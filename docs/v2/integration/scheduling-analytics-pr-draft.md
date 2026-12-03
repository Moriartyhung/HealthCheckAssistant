# PR 草稿｜在排程展示頁加入最佳化成效分析

## 功能

在既有排程展示頁提供 10／30／50／100 人合成情境，比較一般派工與四種 OR-Tools CP-SAT 策略。使用者可載入歷史實測或選冷／暖啟動及有上限的求解預算，執行即時比較，查看真實階段進度、共同指標、利用率及百分點差異、並排甘特圖和求解證據。分析頁分為成效總覽、策略比較、排程甘特圖、站點分析、求解證據。秒／分／時顯示共用設定，保留原始秒數精度。

支援本機保存，並匯出 CSV、JSON、SVG 比較圖與甘特圖，以及六頁 Excel 報表。Excel 包含實驗設定、目標改善、共同指標、站點利用率、求解與驗算證據、完整排程明細。ExcelJS 4.4.0 按需載入，在瀏覽器產生 XLSX。 [MIT 授權](https://github.com/exceljs/exceljs/blob/v4.4.0/LICENSE)

## 實驗成果

- 一般派工在四個規模分別完成 67／192／329／632 項檢查，均通過 Java 獨立驗算及硬限制驗算。
- 原始 10 人冷啟動總等待及最長等待目標分別有 −51.305% 及 −14.286% 改善值，原始紀錄保留。
- 10 人最長等待基準為 1,890 秒。30 秒預算兩次暖啟動取得 993 秒（`FEASIBLE`）及 900 秒（`OPTIMAL`）。第 2 次改善 52.38%，求解耗時 27.440 秒。兩次實測均可在展示頁載入。
- 大型暖啟動相應策略目標追平一般派工。30／50 人總逾期為 0 且 `OPTIMAL`，其餘大型暖啟動均為 `FEASIBLE`。冷啟動的負改善及 `UNKNOWN` 保留。 [大型對照明細](scheduling-analytics-large-warm-2026-12-02.md)
- 實測使用合成 fixture。更長的預算仍可能得到尚未證明最佳的結果。報告分別列出原始 CP-SAT、一般派工和通過驗算的保底選擇。

## 測試與人工驗收

- 已接受版本的回歸結果為 Java 67 通過、Python 17 通過、Web 274 通過／1 跳過。先前人工已驗收歷史紀錄、即時暖啟動、五個分析分頁與 CSV 開啟。
- 結案輪 Java 10 個測試類別共 67 通過，Python 17 及 fixture 檢查通過，Web 生產建置通過。Web 全套在提供 100 人實測封存路徑的環境以 `npm.cmd test -- --maxWorkers=2` 通過，34 個檔案、280 項通過、1 項按測試設定跳過。初次以預設併發執行有兩項非同步測試逾時，雙 worker 重跑均通過。
- Chrome 驗收五個分頁、分鐘與單位切換、完整站名及求解說明，下載 10 人同一紀錄的 Excel、CSV、JSON、比較圖與甘特圖 SVG，另下載 100 人 Excel。兩種 SVG 均通過 XML 解析。100 人載入以隔離的瀏覽器測試讀取既有暖啟動原始紀錄，未啟動求解工作。
- 以 openpyxl 獨立檢查下載的 Excel，兩個報表各有六頁，欄位類型、凍結列、原始秒數、證據與明細均核對來源。10 人歷史報表有 201 筆明細，100 人報表有 5,688 筆，包含 632 筆基準、2,528 筆原始 CP-SAT、2,528 筆保底選擇。10 人 Excel 的輸入雜湊與目標值對應同次 CSV／JSON。

## 影響範圍

- 新增的分析 API 使用 `/api/v2/scheduler-demo/analytics/*`、單 worker、合成情境、獨立本機保存。運行需本機展示權限，沿用既有防偽檢查及合成來源限制。
- Java 共用變更是 `SchedulerIndependentResultValidator.java` 的 package-private `verifyAssignments` 入口。原先 `verifySchedule` 仍先檢查狀態，再呼叫共用指派及硬限制檢查。此變更已含在 `468ad7d`。
- 前端共用變更是 `v2SchedulerDemoApi.ts` 的選用 JSON 請求內容和分析 client 掛載，沿用既有驗證及 CSRF 請求排程。 `V2SchedulerDemoPage.tsx` 掛載分析面板，各分析元件及匯出程式獨立。
- P1–P6、PlanStore、排程發布、三角色狀態、登入系統、Oracle 及 Android App 均在本次影響範圍之外。

## Git 整合

重新擷取後 `origin/main` 為 `d89b8bf`，公開的 `origin/feature/oracle-persistence` 為 `234b2b0` 且已在 main 歷史，PR #18 已合併。公開清單未見獨立的 A1 PR。尚未公開的 Claude 變更目前無法檢查，待公開後應優先核對 Java 驗算入口、展示 API client 及展示頁掛載。

以最新程式提交 `37868e7`，使用 `git merge-tree --write-tree origin/main 37868e7` 模擬合併成功，沒有檔案衝突。此檢查在 Git 內建立合併樹，正式分支及展示 worktree 維持原狀。完整歷史、實驗及限制見 [結案文件](scheduling-analytics-closeout.md)。
