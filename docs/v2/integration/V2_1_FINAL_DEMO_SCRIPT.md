# V2.1 期末展示操作腳本

> 對應分支 `feature/v2-1-semester-final-integration`（固定版本見整合報告 §9）。啟動、帳號、Android Studio 細節見 [`LOCAL_END_TO_END_TEST_GUIDE.md`](LOCAL_END_TO_END_TEST_GUIDE.md)。
> 全部是合成資料，不連 Oracle。畫面上的時間是「模擬時間」，不是臨床量測值。

## 0. 展示前 30 分鐘檢查清單

| # | 檢查 | 怎麼做 |
|---|---|---|
| 1 | 版本正確 | `git log -1 --oneline` 與 `git describe --tags` 為展示版本 |
| 2 | 沒有舊服務占用 8080／5173 | `.\tools\Stop-IntegratedSchedulingDemo.ps1` |
| 3 | 帳密已儲存 | `.\tools\Start-IntegratedSchedulingDemo.ps1 -ShowAccounts -Cohort 100` 列得出帳號名稱 |
| 4 | 模擬器可開機 | Android Studio → Device Manager → ▶，兩個 App 已安裝（debug） |
| 5 | 分析歷史紀錄在 | `backend\.integration-private\scheduling-analytics\live-*.json` 存在 |
| 6 | Chrome 下載資料夾清空 | 方便現場打開剛匯出的 Excel |
| 7 | 關閉通知、省電與螢幕保護 | 避免展示中斷 |

視窗配置建議：左半 Chrome（分頁依序：`/admin`、`/staff`、`/patient`、`/admin/v2/scheduler-demo`），右半 Android 模擬器（Patient App 與 Staff App 用「最近使用」切換），PowerShell 縮在工作列。

---

## A. 100 人正式展示流程（約 15 分鐘）

| 段落 | 操作 | 講解重點 | 預期畫面 |
|---|---|---|---|
| A1 啟動（展示前完成） | `.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb` | 一套指令同時啟動後端、Web 與分析功能，啟動器自己驗證帳號權限 | `[OK] 全部檢查通過。` |
| A2 初始排程 | `/admin` 連線 → **產生初始排程** | 100 位受檢者、632 項檢查；OR-Tools CP-SAT 求解，排程進度是伺服器真實計時 | 排隊中 → 計算中 → 確認結果中（約 1.5 分鐘） |
| A3 驗算與發布 | 看 Solver 與 Java 驗算 → **套用於本次展示** | Java 獨立驗算所有硬限制；FEASIBLE＝時間內找到的可行解、未證明最佳 | 「展示排程已套用」、版本 `SYN-...` |
| A4 受檢者帳號 | Patient App 用 **P002** 登入；Chrome `/patient` 用 **P001** 登入 | 每位受檢者是獨立帳號，只看得到自己的資料 | 兩端各自的下一站；版本與管理頁一致 |
| A5 Web 站點端 | `/staff` 選 P001 下一站 → **開始** | 只能開始受檢者的「下一項」 | 進行中；P001 的受檢者 Web 數秒內更新 |
| A6 Staff App | Staff App 連線（讀取＋寫入帳號）→ P002 下一站 → **開始** | 兩項檢查同時進行；有檢查進行中時重排延後 | 兩項皆「進行中」；Patient App 顯示進行中 |
| A7 反向完成 | 先完成**預計較晚結束**的那一項，再完成另一項 | 模擬時鐘單調遞增、不倒退；完成順序不限 | 第一項完成不重排，第二項完成後自動重排 |
| A8 自動重排與三端同步 | 看管理頁排程進度 → 看 Patient App、`/patient`、Staff App | 已完成紀錄保留不變；三端同一個新版本 | 新版本、新的下一站 |
| A9 手動重排 | 管理頁「動態重排（P5／P6）」→ **產生重排候選** → **套用此候選** | 候選先驗算、不影響現行版本；套用後三端一致 | 候選 PASSED → 版本切換 |
| A10 最佳化成效分析 | `/admin/v2/scheduler-demo`（讀取帳號）→ 最佳化成效分析 → 載入「10 人 · 最長等待暖啟動 · 第 2 次」 | 一般派工 vs 四種策略；最長等待 1,890 → 900 秒（OPTIMAL，改善 52.38%）；分析與產品排程隔離 | 成效總覽 |
| A11 五個分頁 | 依序點 成效總覽 → 策略比較 → 排程甘特圖 → 站點分析 → 求解證據；切換四種策略 | 甘特圖依受檢者／站點；求解證據說明 OPTIMAL／FEASIBLE／UNKNOWN 與 Java 驗算 | 各分頁正常 |
| A12 Excel 匯出 | **匯出 Excel** → 開啟下載檔 | 六頁報表：實驗資訊、成效摘要、策略比較、站點利用率、求解證據、完整排程明細 | Excel 開啟成功 |
| A13（時間夠才做）即時比較 | 10 人 · 暖啟動 · 5 秒 → **執行即時比較** → **保存實驗結果** | 冷／暖啟動、自訂求解預算；保存後可重新載入 | 約半分鐘完成 |

講解數字的來源：初排 100 人 632 項（實測 FEASIBLE、Java PASSED）；分析頁數字來自 Codex 結案文件 `scheduling-analytics-closeout.md`。每次現場求解的時間與目標值可能不同，以畫面為準。

---

## B. 10 人快速展示備案（約 6 分鐘）

適用：時間被壓縮、100 人初排來不及、電腦效能不佳。

1. `.\tools\Stop-IntegratedSchedulingDemo.ps1`
2. `.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 10 -WithWeb`
3. 重新整理 `/admin` → 連線 → 產生初始排程（約 10 秒，通常 OPTIMAL）→ 套用。
4. 照 A4–A9 做，受檢者代碼用 `P001`～`P010`；App 按鈕名稱一樣寫「100 人合成排程」。
5. 接 A10–A12。

---

## C. 歷史最佳化實驗紀錄展示備案

適用：即時求解太慢、後端求解環境出問題，或只想展示最佳化成效。

1. 分析頁「先前實測紀錄」可選：
   - 「10 人 · 四種策略冷啟動」（內建）
   - 「10 人 · 最長等待暖啟動 · 第 1 次／第 2 次」（內建）
   - 「10 人 · 暖啟動 · 15 秒 · 本機保存」（交接包）
2. **載入實測結果**不會重新求解，幾秒內顯示五個分頁，可直接匯出 Excel／CSV／JSON／SVG。
3. 30／50／100 人的大型實驗結果沒有可載入的保存檔，改用投影片或交接包內的檔案說明：
   - `.integration-private\analytics-handover\V2_1_Analytics_Handover\large-warm-7854590375436320244\summary.md`（30／50／100 人冷暖對照）
   - `.integration-private\analytics-handover\V2_1_Analytics_Handover\closeout-2026-12-03\downloads\integrated-scale-100-WARM.xlsx`（100 人 Excel）
   - `docs/v2/integration/scheduling-analytics-large-warm-2026-12-02.md`（Git 內的大型對照明細）
4. 如果後端完全起不來，交接包的 `closeout-2026-12-03\downloads\` 裡有 10 人 CSV、JSON、Excel、比較圖與甘特圖 SVG，可以離線打開。

---

## D. 系統故障時的恢復方式

| 狀況 | 現場處理（優先順序） |
|---|---|
| 啟動器某項 `[失敗]` | 照訊息處理；連接埠被占用先跑停止腳本；仍失敗就改用 B（10 人） |
| 初排太久（超過 3 分鐘） | 等候不要重按；仍未完成就停止、改用 B |
| 重排失敗（REPLAN_FAILED） | 管理頁按「重試重排」；原排程與完成紀錄會保留，可繼續展示 |
| Web 畫面卡住或 401 | 重新整理，重新輸入帳號；用 `-CopyPassword Reader` 取密碼 |
| Patient App 顯示自動重試／「重新連線」 | 確認後端還在跑，按「重新連線」 |
| Android 模擬器當掉 | Device Manager 關掉重開；App 已安裝，直接從模擬器桌面開啟；Web `/patient` 與 `/staff` 可完全替代兩個 App |
| 分析頁 429 | 已有分析工作在跑，等它完成，或改用 C 的歷史紀錄 |
| 分析頁看不到交接紀錄 | 只剩 3 份內建紀錄仍足以展示；事後再補放 `live-*.json` 並重啟 |
| 整個後端掛掉 | `.\tools\Stop-IntegratedSchedulingDemo.ps1` → 重新啟動（合成場次會重設，要重新產生初排）；時間不夠改用 B 或 C |
| 版本被意外更動 | 停止服務 → `git switch --detach v2.1-semester-demo` → 重新啟動（見整合報告 §9） |
| 什麼都不行 | 播放預錄影片／截圖；交接包離線檔案（C.4） |

建議展示前一天依 A 完整彩排一次，並用手機錄下畫面當最後備案。
