# V2.1 三端改接批次進度（M2 → W1 → M1 → 三端整合驗收）

> 這份文件是本批次唯一的進度紀錄。工作階段中斷或上下文壓縮後，先讀這份文件，再依「下一項任務」接續；已標示完成的項目不重做。

## 0. 恢復開發時先讀

| 文件 | 用途 |
| --- | --- |
| 本文件 | 批次狀態、Commit、測試結果、自行決定事項 |
| [`v2_1_product_completion_plan.md`](v2_1_product_completion_plan.md) §2、§4 | W1、M1、M2 的交付內容、依賴與驗收標準 |
| [`v2_1_parallel_development_boundaries.md`](v2_1_parallel_development_boundaries.md) | Codex（X1）與 Claude 的檔案邊界、不得改變的 API 與資料模型 |
| [`v2_1_u1_patient_accounts.md`](v2_1_u1_patient_accounts.md)、[`v2_1_u2_scheduling_progress.md`](v2_1_u2_scheduling_progress.md)、[`v2_1_a3_demo_replan.md`](v2_1_a3_demo_replan.md)、[`v2_1_a2_demo_plan_store.md`](v2_1_a2_demo_plan_store.md)、[`v2_1_a1_api_alignment_list.md`](v2_1_a1_api_alignment_list.md) | 前置功能的實作與驗收紀錄 |
| [`../../HANDOFF_TO_CLAUDE.md`](../../HANDOFF_TO_CLAUDE.md) | Windows 安裝、回歸指令、行動端認證限制 |

**注意：** 開發指示要求先讀 `docs/v2/integration/CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md`，但 2026-12-03 確認時，這個檔案不在工作目錄，也不在任何分支的 Git 歷史中（`git log --all -- '*CLAUDE_V2_1*'` 沒有結果）。在使用者提供或指示建立之前，以上表文件作為開發背景。

## 1. Git 基礎（2026-12-03 確認）

| 項目 | 狀態 |
| --- | --- |
| 本機儲存庫 | `Desktop\HealthCheckAssistant_NEW`，`origin` = `Moriartyhung/HealthCheckAssistant` |
| 整合分支 | **`feature/v2-client-integration`**，從 `4572f2b` 建立（只在本機，尚未推送） |
| 基礎提交 | `4572f2b` Record the U1 acceptance results（2026-12-02 22:23 +0800） |
| 基礎提交包含 | `main` `d89b8bf`（PR #18 已合併）→ A1 `2f3896f`／`c25e990` → 邊界文件 `0bb5bcc` → A2 `2aac642`／`4c4c8bb` → A3 `9ba7d90`／`cb6305f` → U2 `cc5a220`／`30e3683` → U1 `77f0d50`／`4572f2b`，線性歷史，無合併提交 |
| 也是基礎提交祖先的遠端分支 | `feature/android-api-integration` `a5b1cc9`、`feature/cohort-100` `d93bb53`、`feature/web-ui-redesign` `e4cefe9`、`feature/oracle-persistence` `234b2b0` |
| 未推送的本機分支（保留，不改動） | `feature/v2-api-alignment`（A1）、`feature/v2-demo-plan-store`（A2）、`feature/v2-demo-replan`（A3）、`feature/v2-scheduling-progress`（U2）、`feature/v2-patient-accounts`（U1）、`review/5d2-r2-path2`、`tmp/pr18-merge-check-*` 兩個 |
| 遠端 `main` | `d89b8bf`，不含 A1–U1；依指示不改用缺少前置成果的舊版本 |
| 遠端狀態查詢 | 這次從開發環境執行 `git ls-remote` 無法取得 GitHub 認證，以上遠端狀態取自本機的 `origin/*` 參照（最後一次 fetch 的結果）。推送與 PR 由使用者以 GitHub Desktop 操作 |
| 工作樹 | 乾淨；唯一未追蹤的是 `Claude outputs/`（不納入 Git） |
| Stash | 無 |

### Codex X1 分支

- 這次指示的分支名稱：`feature/scheduling-optimization-analytics`；邊界文件 §8 原訂名稱：`feature/scheduler-analysis`。
- 兩者都**不在**本機分支，也不在本機 `origin/*` 參照中（可能還在 Codex 的環境、尚未推送，或本機未 fetch）。本批次不依賴、不合入、不修改這個分支；最終整合審查時再比對。
- 本批次盡量不修改的重疊檔案：`SchedulerIndependentResultValidator.java`、`frontend/src/api/v2SchedulerDemoApi.ts`、`frontend/src/pages/v2/V2SchedulerDemoPage.tsx`。如需修改，記在 §5。

## 2. 批次授權規則（摘要）

- **可自行執行：** 已核定功能的實作、非破壞性修正、前端調整、已核定 API 的串接、單元／整合測試、文件更新、本機 Commit、修復本批次造成的測試失敗。
- **必須停止該項並回報：** 修改 Oracle 資料或 Schema；改變已核定的醫療規則；修改核心排程演算法或驗算契約；降低驗收標準；無法安全解決的 Git 衝突；破壞性操作或覆蓋他人工作；前置功能有重大缺陷而無法串接。單項受阻時，其他獨立項目繼續進行。
- **不得：** Push、Merge、重寫歷史、強制推送。
- **測試範圍：** 每項只跑受影響的測試；完整回歸集中在三端整合驗收。不重新分析已結案的 5D-2、06D-2、W1–W3-HTTP、Oracle 基礎設施。

## 3. 任務狀態

| 順序 | 任務 | 內容（依 `v2_1_product_completion_plan.md`） | 狀態 | Commit | 測試結果 |
| --- | --- | --- | --- | --- | --- |
| 0 | Git 基礎確認與本文件 | 建立 `feature/v2-client-integration`、建立進度文件 | 完成 | `4d86dfe`（見 §4） | 不需要測試（只改文件） |
| 1 | **M2** Patient App（Android） | 顯示排程版本與「重排中」狀態；`PLAN_NOT_ACTIVE` 的提示與自動重試；以 U1 的受檢者登入為基礎 | 待提示詞 | — | — |
| 2 | **W1** Web 改用 V2 API | 工作人員頁開始／完成改用 P2／P3、狀態取自 P1；管理頁重排用 P5、套用用 P6；Visit／Task 列表（C02／C04） | 待提示詞 | — | — |
| 3 | **M1** Staff App（Android） | P2／P3 取代 `planned(...)` 佔位程式，站點佇列取自 P1；保留 100 人展示入口 | 待提示詞 | — | — |
| 4 | 三端整合驗收 | Java 全回歸、Web 測試與建置、兩個 App 單元測試與 Debug APK、跨端流程 | 待提示詞 | — | — |

## 4. Commit 紀錄

| 任務 | Commit | 說明 |
| --- | --- | --- |
| 0 | `4d86dfe` | 新增本文件 |
| 0 | 下一個 Commit（Record the batch baseline commit and CRLF note） | 補上 Commit 編號與換行符號注意事項 |

## 5. 自行決定的事項

| 日期 | 項目 | 決定與理由 |
| --- | --- | --- |
| 2026-12-03 | 整合分支的基礎 | 用 `4572f2b`（U1 驗收）：A1–U1 線性疊加，是包含全部前置成果的最新有效提交 |
| 2026-12-03 | 缺少的 `CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` | 不自行虛構內容；暫以 §0 的既有文件為背景，等待使用者指示 |
| 2026-12-03 | 進度文件位置 | `docs/v2/integration/`，依邊界文件 §3.2，這個目錄的狀態文件由 Claude 維護 |

## 6. 已知限制

- 開發環境無法以 GitHub 認證查詢遠端，遠端狀態以本機最後一次 fetch 為準。
- U1 驗收記錄過 Python 求解器子程序在 Windows 偶發失敗（`SOLVER_ERROR`、暫存資料夾無法刪除），與本批次無關；若重現，先重跑一次再判斷。
- Codex X1 分支尚未出現在本機，最終整合審查時需要另外取得。
- Windows 工作樹是 CRLF checkout。Claude 開發環境的 Git 讀不到 Windows 的 `core.autocrlf=true`，會把 `.gitattributes`、`.gitignore` 等檔案誤報為已修改（只差換行符號）。在開發環境執行 Git 時一律加 `-c core.autocrlf=true`；作者沿用 `June <attcggccatta@gmail.com>`，只用 `-c user.name/-c user.email` 指定，不修改任何 Git 設定。在 GitHub Desktop 看到的狀態不受影響。

## 7. 下一項任務

**M2 Patient App**：等待使用者提供 M2 提示詞後開始。
