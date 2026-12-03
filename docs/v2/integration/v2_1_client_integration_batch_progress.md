# V2.1 Client Integration Batch Progress

> 本批次唯一的進度紀錄（等同 `CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` §0 建議的 `V2_1_CLIENT_BATCH_PROGRESS.md`，沿用本路徑，不另建重複文件）。恢復開發時依序讀：`CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` → 本文件 → 當次提示詞 → `git status --short --branch`、`git log -1 --oneline`。

- 更新時間（含時區）：2026-12-04 00:10 +08:00
- 本批次基底 SHA：`4572f2b38e43fd17b7f73826e562530f1e5aa56a`（U1 驗收文件）
- 當前分支／HEAD：`feature/v2-client-integration`／本文件所在的最新提交（見「Git 與衝突」）
- 工作區狀態：乾淨；只有未追蹤的 `Claude outputs/`（不是產品程式，不提交也不刪除）
- 遠端確認時間／無法確認原因：未確認。開發環境執行 `git ls-remote` 無法取得 GitHub 認證，因此只引用本機 `origin/*` 參照（使用者最後一次 fetch 的結果），不宣稱遠端已即時核對
- 當前提示詞：A（完成）
- 下一份提示詞：B／M2 Patient App

| 任務 | 狀態 | Commit | 驗收證據／限制 |
|---|---|---|---|
| A | PASS | `4d86dfe`、`0ea0831`、本次提交 | 新分支包含 A1–U1（ancestry 檢查見下）；工作區乾淨；只改文件，未跑測試（依 A 的驗收不需要） |
| B / M2 | NOT_STARTED | — | — |
| C / W1 | NOT_STARTED | — | — |
| D / M1 | NOT_STARTED | — | — |
| E | NOT_STARTED | — | — |

## 本次實作（A）

- 從 `4572f2b` 建立 `feature/v2-client-integration`；建立前確認沒有同名分支。
- 前置成果證據（`git merge-base --is-ancestor <sha> HEAD` 都成立，歷史為線性、無合併提交）：

| 前置 | Commit |
|---|---|
| `main`（PR #18） | `d89b8bf` |
| A1 | `2f3896f`（實作）、`c25e990`（驗收） |
| U1／U2 規劃與 X1 邊界 | `0bb5bcc` |
| A2 | `2aac642`、`4c4c8bb` |
| A3 | `9ba7d90`、`cb6305f` |
| U2 | `cc5a220`、`30e3683` |
| U1 | `77f0d50`、`4572f2b` |
| 同時包含的遠端分支 | `feature/android-api-integration` `a5b1cc9`、`feature/cohort-100` `d93bb53`、`feature/web-ui-redesign` `e4cefe9`、`feature/oracle-persistence` `234b2b0` |

- 保留未動的本機分支（都未推送）：`feature/v2-api-alignment`、`feature/v2-demo-plan-store`、`feature/v2-demo-replan`、`feature/v2-scheduling-progress`、`feature/v2-patient-accounts`、`review/5d2-r2-path2`、`tmp/pr18-merge-check-*` 兩個。本機 `origin/main` = `d89b8bf`，不含 A1–U1。
- 新增本文件；並把 `CLAUDE_V2_1_DEVELOPMENT_CONTEXT.md` 從 `C:\Users\attcg\Projects\HealthCheckAssistant\docs\v2\integration\` 原樣複製到本 repo 同一路徑（逐位元組相同；原檔在那份舊 clone 中是未追蹤檔案，未修改）。
- 本 repo 只有一個 worktree；使用者的固定展示 worktree（PR #18 `d89b8bf`）不在這裡，本批次不會碰觸。

### 自行決定的事項及理由

| 事項 | 決定 |
|---|---|
| 基底 | `4572f2b`：包含 A1–U1 全部成果的最新有效提交 |
| 進度文件路徑 | 沿用已建立的 `v2_1_client_integration_batch_progress.md`，等同 context §0 建議的檔案，不另建 |
| context 文件 | 複製進開發 repo 並提交，讓後續工作階段在同一個 repo 內就能讀到；內容不改，以原檔為準 |
| 開發環境的 Git 設定 | 一律用 `git -c core.autocrlf=true`（Windows 工作樹為 CRLF checkout，不加會把 `.gitattributes`、`.gitignore` 誤報為已修改）；作者用 `-c user.name=June -c user.email=attcggccatta@gmail.com`，與前置提交相同，不修改任何 Git 設定 |

## 測試

- A 只改文件，沒有執行測試。

## Git 與衝突

- 本批次提交：`4d86dfe` 建立進度文件；`0ea0831` 補上 Commit 編號與換行符號說明；下一個提交（Adopt the V2.1 development context and the §9 progress format）加入 context 文件，並將本文件改成 context §9 格式。
- Codex X1：分支 `feature/scheduling-optimization-analytics`（`468ad7d`、`7eb194d`、`3e3b251`、`39c234e`、`bd095d1`、`73b106e`），位於 `D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics`，不在本 repo 的分支與 `origin/*` 中，**未驗證**。舊邊界文件寫的 `feature/scheduler-analysis` 以 context 文件為準，視為同一條線。API 前綴是 `/api/v2/scheduler-demo/analytics`。
- 盡量不改的共用檔案：`SchedulerIndependentResultValidator.java`、`v2SchedulerDemoApi.ts`、`V2SchedulerDemoPage.tsx`，以及共用 security／demo configuration、API 型別、路由。本批次目前沒有修改。
- Push／Merge：否。

## 阻塞與接續

- 未完成事項／風險：遠端狀態未即時核對；Codex 分支 E 階段才需要取得；U1 驗收曾出現 Windows 上 Python 求解器子程序偶發失敗，若重現先重跑一次再判斷。
- 需要人工決定的事項：無。
- 恢復時應先檢查：`git -c core.autocrlf=true status --short --branch`、`git log -3 --oneline`、本文件任務表的下一份提示詞。
