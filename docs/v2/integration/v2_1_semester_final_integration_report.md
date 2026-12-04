# V2.1 本學期期末最終整合結案報告

- 日期：2026-12-04（臺灣時間）
- 整合分支：`feature/v2-1-semester-final-integration`（只在本機，**未 Push、未建立 PR、未 Merge**）
- 來源：Claude `feature/v2-client-integration`（PR #19，`170399c`）＋ Codex `feature/scheduling-optimization-analytics`（`75b7d61`，14 筆提交）
- 共同基準：`origin/main` = `d89b8bf`（Merge pull request #18）
- 操作入口：[`START_HERE.md`](../../../START_HERE.md)｜指南：[`LOCAL_END_TO_END_TEST_GUIDE.md`](LOCAL_END_TO_END_TEST_GUIDE.md)｜展示腳本：[`V2_1_FINAL_DEMO_SCRIPT.md`](V2_1_FINAL_DEMO_SCRIPT.md)｜證據：[`v2_1_semester_final_evidence/`](v2_1_semester_final_evidence/)

## 1. 結論

| 項目 | 結果 |
|---|---|
| Git 整合 | PASS：一個文字衝突（雙方新增的同名指南），已依雙方目的合併；Codex 其餘 46 個檔案自動合併（雙方改動的檔案除此之外無重疊），沒有任何檔案整份取用一方 |
| 統一啟動 | PASS：同一個 8080 後端＋5173 Web 提供產品三端與最佳化分析；不需第二套服務 |
| 自動化回歸 | PASS：Python 481＋1＋17＋fixture、Java 1,552（0 失敗）、Web 334／336、Patient 58、Staff 70、10 人 38／38、100 人 38／38 |
| 人工驗收（使用者本機 Chrome＋Android 模擬器） | **10／10 PASS**；發現 0 個整合缺陷、2 處既有文件錯誤（已修正指南）、2 項既有行為列為限制 |
| 歷史實驗資料 | ZIP 85 檔完整（SHA-256 `98084c5d…e3c1`），原檔保存；可載入紀錄已配置並實測載入；未被覆寫 |
| 安全與隔離 | 未放寬任何權限、CSRF、本機限制；分析與產品排程隔離有原始碼與實測證據 |

## 2. 整合前閱讀的資料

- Claude：`v2_1_client_batch_closing_report.md`、`v2_1_final_fixes_report.md`（F1–F6）、`v2_1_pr_description.md`、`v2_1_final_fix_evidence/`、`LOCAL_END_TO_END_TEST_GUIDE.md`（Claude 版）。
- Codex：`scheduling-analytics-closeout.md`、`scheduling-analytics-pr-draft.md`、`scheduling-analytics-large-warm-2026-12-02.md`、`LOCAL_END_TO_END_TEST_GUIDE.md`（Codex 版）、交接 ZIP 的 `README.md`。
- 最低驗收標準沿用雙方原標準：Claude F4（Java 1,534／0 失敗、Web 319＋1、App 58／70、10／100 人 38／38）、Codex 結案（Java 分析 67 通過、Python 17、Web 280／1 略過、Excel 六頁、SVG 可解析）。本輪全部達到或超過。

## 3. Git 整合與衝突

```
170399c (Claude, PR #19) ──┐
                           ├─ de7f623  Merge（解決指南衝突）
75b7d61 (Codex)  ──────────┘
   ├─ a250fa9  統一啟動器提供最佳化分析
   ├─ 3e96283  START_HERE 與期末展示腳本
   └─ （本報告所在提交）指南修正、證據、結案報告、PR 說明
```

| 檔案 | 類型 | 處理 |
|---|---|---|
| `docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md` | add/add 文字衝突 | 以 Claude 版為主體（統一啟動器、帳號、三端流程），併入 Codex 版的分析隔離說明、分析 API、Android SDK／API 34 替代設定，新增 §4A 分析流程與 §7 來源說明。Codex 版的 18091 分析後端、IPv6 第二個 Vite、`demo_e2e` 單一帳號、`D:\` 固定路徑列為「已取代」，未靜默刪除 |

先前結案文件列出的潛在衝突點，逐一核對（雙方改動的檔案除指南外無重疊）：

| 潛在衝突點 | 核對結果 |
|---|---|
| `SchedulerIndependentResultValidator.java`（Codex 新增 package-private `verifyAssignments`） | Claude 未修改；Java 全回歸與 `SchedulingAnalytics*` 通過 |
| `v2SchedulerDemoApi.ts`、`V2SchedulerDemoPage.tsx`（Codex 掛載分析） | Claude 未修改；Web 全套與建置通過；人工驗收分析頁 |
| `SchedulerDemoSecurityConfiguration.java`（Claude U1 受檢者帳號鏈） | Codex 分析 API 位於同一路徑前綴 `/api/v2/scheduler-demo/**`，沿用此安全鏈；`SchedulingAnalyticsApiTest`（角色、CSRF、Origin）在合併後通過；受檢者 P001 呼叫分析 API 實測被拒 |
| `SchedulerDemoConfiguration.adapter`（Codex 分析沿用） | 簽章未被 Claude 修改，編譯與真實求解測試通過 |
| `frontend/package.json`／`package-lock.json`（Codex 新增 ExcelJS 4.4.0） | 自動合併；`npm ci` 成功；Excel 匯出實測 |

## 4. 本輪修改（不含新功能）

| 提交 | 內容 |
|---|---|
| `de7f623` | 合併 Codex 分支；解決指南衝突 |
| `a250fa9` | `Start-IntegratedSchedulingDemo.ps1`：新增兩項就緒檢查（讀取帳號可用分析 API 200、受檢者 P001 被拒 401／403）；列出分析頁網址；建立並顯示分析保存目錄 `backend\.integration-private\scheduling-analytics`（即後端以 `backend` 為工作目錄時 `scheduler.analytics.savedDir` 的預設值，路徑由腳本位置推得）。未改動任何連接埠、帳號規則或安全設定 |
| `3e96283` | 新增 `START_HERE.md`、`V2_1_FINAL_DEMO_SCRIPT.md`（100 人正式流程、10 人備案、歷史紀錄備案、故障恢復） |
| 本報告所在提交 | 指南依人工驗收修正（見 §8.2）；測試證據；本報告；最終 PR 說明 |

未修改：Oracle 資料、排程演算法與目標函數、硬限制、Java 驗算、安全限制、PR #18 內容、兩個 App 程式碼、Codex 分析程式碼。

## 5. 統一啟動

- 一套指令：`.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 10|100 -WithWeb`；停止：`.\tools\Stop-IntegratedSchedulingDemo.ps1`。
- 六個入口共用 8080／5173：管理員、工作人員、受檢者 Web、Patient App、Staff App、`/admin/v2/scheduler-demo` 分析頁。
- 分析 API 為何能安全共用：同一個 `SchedulerDemoAccess` 守門（`V2_SCHEDULER_DEMO_ENABLED`）、同一套求解環境變數（`V2_SCHEDULER_DEMO_PYTHON`／`SCRIPT_DIR`）、分析專用單 worker（並行回 429）、不參照 PlanStore 或整合展示服務。
- 不硬編碼路徑：腳本以 `$PSScriptRoot` 推得專案根目錄；文件一律寫 `<專案根目錄>`；測試證據中的使用者路徑已替換。

## 6. 歷史最佳化實驗資料

| 項目 | 結果 |
|---|---|
| ZIP 完整性 | 85 檔、ZIP CRC 全部通過、77 個 JSON 全部可解析；SHA-256 `98084c5de82de701e75f4cfae4a570767b183641a163d93ed312d3490361e3c1`（雲端收件與本機落地一致） |
| 原始資料保存 | `<專案根目錄>\.integration-private\analytics-handover\`（ZIP 原檔＋原樣解壓），`.gitignore` 排除 |
| 可載入紀錄 | `live-9fc0fe8b-….json` 複製到 `backend\.integration-private\scheduling-analytics\`，SHA-256 `f40077f2…` 與原檔一致；啟動器顯示「1 份」；分析頁載入成功（總等待 6,705 秒，與 Codex 結案一致） |
| 未被覆寫 | 人工驗收保存新紀錄 `live-d3141108-….json` 後，交接紀錄 SHA-256 不變；保存實作為 `Files.move` 不帶 `REPLACE_EXISTING`，內建紀錄自 classpath 唯讀載入 |
| 仍缺的移交檔 | 100 人**保存格式**報告（供 Web 測試 `ANALYTICS_LARGE_REPORT` 與分析頁載入 100 人結果）。ZIP 只有 100 人 Excel 下載結果與原始策略紀錄，原始紀錄改名不能成為可載入報告。請 Codex 補交（若有），否則維持 Excel／summary 展示 |

## 7. 自動化測試（2026-12-04 21:52–22:05，使用者 Windows 主機，離線、不連 Oracle）

| 範圍 | 結果 | 對照原標準 |
|---|---|---|
| Python 原型 | 481 通過 | 同 Claude F4 |
| Python Stage 03 模型 | 通過 | 同 |
| Python 排程離線 | 17 通過 | Claude 14＋Codex 3（`baseline_dispatch`、`analytics_warm_start`） |
| fixture 一致性 | EXIT 0 | 同 |
| Java 全回歸（含真實求解） | **1,552 項、0 失敗、0 錯誤、5 略過**，BUILD SUCCESS | Claude 1,534＋Codex 18；略過 5＝Claude 既有 3（需另設屬性）＋Codex `SchedulingAnalyticsExperimentTest` 2（大型實驗，依指示不重跑） |
| Java 分析 | `SchedulingAnalyticsApiTest` 7、`AnalyticsDisabledApiTest` 1、`Catalog` 3、`Cpsat` 1、`Selection` 1、`SchedulingAnalyticsTest` 3 全通過 | 涵蓋未登入／角色／CSRF／Origin、冷暖、自訂預算（15）、超限（180）拒絕、重複提交重用、並行 429、保存與載入 |
| Web | 38 檔、**334 通過、2 略過**；`npm ci`、生產建置通過 | 略過＝Claude 既有選用真實後端測試 1＋Codex 100 人 Excel（缺 `ANALYTICS_LARGE_REPORT`）1 |
| Patient App | 58 項 0 失敗；Debug APK 重新產生 | 同 |
| Staff App | 70 項 0 失敗；Debug APK 重新產生 | 同 |
| 10 人三端實測（經新啟動器、反向完成） | **38／38**；初排 OPTIMAL | 同 |
| 100 人三端實測（經新啟動器、反向完成） | **38／38**；初排 FEASIBLE、Java PASSED、92.8 秒；兩次自動重排與候選皆 FEASIBLE／PASSED；100／100 帳號隔離；三端版本一致；已完成紀錄不變 | 同 |
| 啟動器就緒檢查 | 全部 OK，含新增「最佳化成效分析（同一個後端）」「受檢者不能使用最佳化分析」 | 新增 |

證據：[`regression_summary.txt`](v2_1_semester_final_evidence/regression_summary.txt)、[`e2e_result_10.json`](v2_1_semester_final_evidence/e2e_result_10.json)、[`e2e_result_100.json`](v2_1_semester_final_evidence/e2e_result_100.json)、[`launcher_checks_100.txt`](v2_1_semester_final_evidence/launcher_checks_100.txt)。

## 8. 人工驗收（2026-12-04 22:11–23:06，使用者本機 Chrome＋Android 模擬器 Pixel 3 XL API 36，逐步截圖確認）

### 8.1 結果

| # | 項目 | 結果與關鍵觀察 |
|---|---|---|
| 1 | 啟動完整系統 | PASS：`-Cohort 100 -WithWeb -SaveCredentials`；全部檢查通過；分析紀錄 1 份＋內建 3 份 |
| 2 | 管理端產生並發布 100 人排程 | PASS：632 項；1 分 31 秒（伺服器計時）；FEASIBLE、Java PASSED；套用 `SYN-99ca5abb…`，revision 1 |
| 3 | Patient App 受檢者獨立帳號 | PASS：P002 登入，只見自己 6 項；版本一致 |
| 4 | Web 站點端開始及完成 | PASS：S005 P002 開始 → 進行中（revision 2）→ 完成；自動重排 → `7177b02a…` |
| 5 | Patient App 同步 | PASS：顯示「檢查順序已更新」；已完成 1／6；下一站改為 S006；版本一致 |
| 6 | Staff App 開始及完成 | PASS：S006 P002 開始／完成；自動重排 11.5 秒 → `54965960…`；Patient App 已完成 2／6、下一站 S004 |
| 7 | 多位同時檢查及反向完成 | PASS：P001、P007、P013 三位同時進行；依 P013 → P007 → P001 反向完成；前兩次完成時重排延後（畫面「有檢查進行中，自動重排會等它們完成」）；最後一項完成後自動重排 11.7 秒 → `f3d2a437…` |
| 8 | 動態重排與三端同步 | PASS：P5 候選 `e1610a66…`（FEASIBLE、PASSED、未套用，現行版本不變）→ P6 套用；管理 Web、站點 Web、Staff App、Patient App 皆 `e1610a66…`；已完成紀錄（00:05:45、00:14:00）經三次版本變更不變 |
| 9 | 最佳化成效分析頁 | PASS：讀取帳號登入；載入交接紀錄（6,705 秒）與內建紀錄（最長等待 1,890 → 900 秒、OPTIMAL、+52.38%）；即時冷啟動、自訂 15 秒預算，5／5 階段 34.7 秒；四策略完整（總等待 FEASIBLE 10,145、完工 OPTIMAL 4,260、最長等待 FEASIBLE 1,427、逾期 OPTIMAL 0，皆 Java／硬限制 PASSED）；保存後重新載入 |
| 10 | 甘特圖、求解證據、匯出 | PASS：並排甘特圖、共用時間軸、圖例；求解證據含界限、差距、耗時、Java 驗算、保底來源；Excel、CSV、JSON、比較圖 SVG、甘特圖 SVG 全部下載；Excel 六頁、ZIP 完整，三種格式輸入雜湊與目標值一致，兩個 SVG 可解析 |

暖啟動交接紀錄與即時冷啟動的 10,145 秒、4,260 OPTIMAL、0 OPTIMAL 與 Codex `468ad7d` 原始紀錄相同；最長等待（冷、15 秒）1,427 秒與 Codex 15 秒冷啟動兩次（1,590／1,515）不同，屬於 FEASIBLE 結果在不同執行間的正常差異。

### 8.2 驗收中遇到的狀況（皆非整合缺陷）

| 狀況 | 原因 | 處理 |
|---|---|---|
| 模擬器裝的是舊版 Patient App（無「100 人合成排程」、伺服器為區網 IP） | Android Studio 開的是另一個舊專案資料夾 | 以 `adb install -r` 安裝本分支 APK；指南 §3 加註 |
| `/staff` 按「開始」跳出瀏覽器登入框／「寫入帳號或密碼錯誤（UNAUTHENTICATED）」 | 寫入密碼輸入錯誤；Web 連線時只用讀取帳號查 P1，不先驗證寫入帳號（Claude 分支既有行為） | 以 `-CopyPassword Writer` 貼上後通過；指南 §4、§5 加註；列為限制 |
| Patient App 未顯示單項「進行中」 | 受檢者端設計即不顯示單項進行中；Claude 版指南第 10 步預期寫錯 | 指南更正預期 |
| App 從背景切回時暫時顯示無法連線 | Android 背景網路限制；後端 401 正常、模擬器 ping 0% 遺失 | Patient App 自動重試恢復、Staff App 按查看恢復；指南 §5 加註 |
| 管理頁未套用前顯示「進行中 100 位」 | Claude 分支既有統計口徑（尚未全部完成即計入） | 列為觀察，不修改 |

## 9. 正式展示版本的固定及回退

固定（使用者確認並發布後執行）：

```powershell
git switch feature/v2-1-semester-final-integration
git tag -a v2.1-semester-demo -m "V2.1 end-of-semester demo"
# GitHub Desktop 推送分支時會一併推送標籤；或：git push origin v2.1-semester-demo
```

展示當天使用固定版本：

```powershell
.\tools\Stop-IntegratedSchedulingDemo.ps1
git switch --detach v2.1-semester-demo
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb
```

回退層級：

| 層級 | 指令 | 失去的內容 |
|---|---|---|
| 回到固定版本 | `git switch --detach v2.1-semester-demo` | 標籤之後的修改 |
| 只要產品三端 | `git switch --detach 170399c` | 最佳化分析頁（改用交接包離線檔案展示） |
| 只要最佳化分析 | `git switch --detach 75b7d61` 並依 Codex 結案文件啟動 | 受檢者帳號、P1–P6 三端整合 |

切換版本前先停止服務；`.integration-private` 與 `%LOCALAPPDATA%` 帳密不受切換影響。Patient／Staff App 在 `170399c` 與本分支之間程式碼相同，不需重裝。

## 10. PR #19 的後續處理（建議）

1. 最終整合 PR（`feature/v2-1-semester-final-integration` → `main`）已包含 PR #19 的全部 23 筆提交與 Codex 的 14 筆提交。
2. 建議審查並合併最終整合 PR 後，將 PR #19 以「已由最終整合 PR 取代」關閉，**不要**另外合併 #19，以免重複審查與產生多餘合併點。
3. 若團隊希望保留逐段審查紀錄，替代做法是先合併 #19，再讓最終整合 PR 只呈現分析與整合修改（diff 會縮小）；兩者擇一。
4. Codex 分支目前沒有獨立 PR；其 PR 草稿內容已併入最終 PR 說明，不需另開。
5. PR #18 已在 `main`（`d89b8bf`）；本輪未修改。

## 11. 剩餘限制

1. Web 連線時不驗證寫入帳號（第一次寫入才發現密碼錯誤）；Patient App／受檢者 Web 不顯示單項「進行中」；管理頁套用前「進行中」口徑。皆為既有行為，本學期不新增功能。
2. 100 人分析保存格式報告未在交接包內（§6）；Web 100 人 Excel 測試因此略過；100 人分析改以 Excel／summary 展示。
3. 合成資料、本機展示、不連 Oracle；FEASIBLE 結果未證明最佳；即時求解數值每次可能不同。
4. Claude F 系列已知限制仍適用：模擬時間不計站間移動；超過場次結束時間時重排無解（展示不會遇到）。
5. 本機 `Claude outputs\` 資料夾（舊批次腳本與日誌）未納入 Git，也未刪除。
6. 下學期：雲端部署、QR Code、完整健檢業務管理、混合式排程接入產品、iOS V2.1、實體場域測試；正式部署（06B、Stage 07A、正式 OraclePlanStore、TLS、Release）仍凍結。
