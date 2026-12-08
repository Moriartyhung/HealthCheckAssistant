# PR｜V2.1 本學期期末最終整合：三端產品＋最佳化成效分析

`feature/v2-1-semester-final-integration` → `main`

## 摘要

把 Claude 的 V2.1 三端產品（PR #19，`feature/v2-client-integration`）與 Codex 的排程最佳化成效分析（`feature/scheduling-optimization-analytics`）整合成期末展示版本。一套啟動指令，同一個後端（8080）與 Web（5173）提供：管理員／工作人員／受檢者 Web、Patient App、Staff App、最佳化成效分析頁。不新增功能，不修改 Oracle、排程演算法、硬限制、Java 驗算或安全限制。

## 內容

- **Claude（PR #19，23 筆）**：P1–P6 API 契約、展示 PlanStore 與排程版本控制、冪等操作、受檢者獨立帳號（P001–P100）、排程進度（U2）、三端同步、單調模擬時鐘（F1）、統一啟動／停止腳本（F2）、模擬器連線檢查（F3）、反向／交錯完成實測（F4）。
- **Codex（14 筆）**：一般派工基準、冷暖啟動、四種 CP-SAT 策略、隔離的分析 API `/api/v2/scheduler-demo/analytics/*`、五個分析分頁、並排甘特圖、求解證據、本機保存、CSV／JSON／SVG／六頁 Excel 匯出（ExcelJS 4.4.0，MIT）、3 份內建 10 人展示紀錄。
- **整合（本 PR 新增）**：
  - 合併衝突：`LOCAL_END_TO_END_TEST_GUIDE.md`（雙方新增），依雙方目的合併，舊作法列為已取代。
  - `Start-IntegratedSchedulingDemo.ps1` 加入分析 API 就緒檢查（讀取帳號 200、受檢者被拒）、分析頁網址、分析保存目錄。
  - `START_HERE.md`、`V2_1_FINAL_DEMO_SCRIPT.md`、整合結案報告、測試證據；指南依人工驗收修正。

## 測試

| 範圍 | 結果 |
|---|---|
| Python | 原型 481、Stage 03、排程離線 17、fixture 檢查：全通過 |
| Java 全回歸（含真實求解） | 1,552 項、0 失敗、0 錯誤、5 略過（需另設屬性的大型測試） |
| Web | 38 檔、334 通過、2 略過；`npm ci` 與生產建置通過 |
| Patient／Staff App | 58／70 項 0 失敗；兩個 Debug APK |
| 三端 API 實測（經統一啟動器） | 10 人 38／38、100 人 38／38 |
| 人工驗收（Chrome＋Android 模擬器） | 10／10 通過：100 人初排與發布、受檢者帳號、Web 與 Staff App 開始／完成、App 同步、三人同時檢查與反向完成、自動與手動重排、三端版本一致、分析頁五分頁／四策略／冷暖／自訂預算／保存與載入、甘特圖、求解證據、五種匯出 |

詳見 `docs/v2/integration/v2_1_semester_final_integration_report.md`。

## 安全與隔離

- 分析 API 沿用既有本機展示守門、`V2_READ`＋`V2_PREVIEW`、CSRF 與 Origin 檢查；受檢者帳號（`ROLE_DEMO_PATIENT`）呼叫分析 API 被拒（啟動器實測）。
- 分析服務不參照 PlanStore 或整合展示服務；保存不覆寫既有紀錄；內建紀錄唯讀。人工驗收保存新紀錄後，交接紀錄雜湊不變。
- 寫入仍只接受本機（含模擬器 10.0.2.2）、專用寫入帳號與寫入鏈 CSRF。

## 審查重點

1. `docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md` 的合併結果。
2. `tools/Start-IntegratedSchedulingDemo.ps1` 新增的兩項檢查與保存目錄。
3. 合併點 `de7f623` 之後沒有修改任何 Java、TypeScript 或 Kotlin 程式碼。

## 合併後

- PR #19 建議以「已由本 PR 取代」關閉（本 PR 已包含其全部提交）。
- 以標籤 `v2.1-semester-demo` 固定期末展示版本。
- 歷史實驗資料（`V2_1_Analytics_Handover.zip`）不進 Git，依 `START_HERE.md` 放入 `.integration-private`。

## 下學期

雲端部署、QR Code、完整健檢業務管理、混合式排程接入產品、iOS V2.1、實體場域測試；正式部署相關工作仍凍結。

🤖 Generated with [Claude Code](https://claude.com/claude-code)

https://claude.ai/code/session_01CLHe8Ae1A17Jh2kr5rPyMd
