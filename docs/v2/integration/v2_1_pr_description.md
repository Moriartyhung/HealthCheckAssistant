# PR：V2.1 三端產品化整合（feature/v2-client-integration → main）

> 建立 PR 時把本檔內容貼到 GitHub 的 PR 說明。合併由專題負責人審查；本分支不自行合併。

## 摘要

把 V2.1 本機合成展示做成可操作的三端產品：Web（管理員／工作人員／受檢者）、Patient App、Staff App 共用同一個後端狀態，支援 100 人場次的初排、即時開始／完成、自動動態重排、手動重排候選與套用、受檢者獨立帳號與求解進度。全部是合成資料，不連 Oracle，不解除正式部署凍結。

## 成果

| 項目 | 內容 |
|---|---|
| A1 | Web／Android／iOS／OpenAPI 與 P1–P4 實際契約對齊；未實作功能一律標示「V2.1 待完成」 |
| A2 | 本機展示提供 P1–P4，與 WS1／WS2 共用狀態；專用寫入帳號（只限本機、獨立 CSRF） |
| A3 | P5 伺服器產生並驗算重排候選、P6 只套用伺服器自己的候選 |
| U1 | P001～P100 受檢者帳號，Web 與 Patient App 同一身分，只能看自己 |
| U2 | 初排、自動重排、重排候選的真實求解階段與伺服器計時，不使用假百分比 |
| M2 | Patient App 白話狀態、版本更新提示、有上限的重試、登入切換隔離 |
| W1 | Web 工作人員 P2／P3／P4、管理員 P5／P6、C02／C04 |
| M1 | Staff App 站點作業 P2–P4、P5／P6 |
| F1 | 修正兩項以上檢查同時進行、反向完成時重排失敗：單調遞增的場次模擬時間（不改 CP-SAT 目標、硬限制與 Java 驗算） |
| F2 | 統一啟動器 `tools\Start-IntegratedSchedulingDemo.ps1`（寫入帳號、受檢者帳號、Web、環境與連接埠檢查、帳密安全處理）與 `tools\Stop-IntegratedSchedulingDemo.ps1` |
| F3 | 從 Android 模擬器內部經 10.0.2.2 實測 P2／P3／P5／P6（15／15），不需修改後端 |
| F4 | 完整回歸與 10／100 人實測（加入反向與交錯完成） |
| F5 | 繁體中文操作指南 `docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md` |

詳細：`docs/v2/integration/v2_1_client_batch_closing_report.md`（A1–M1）、`docs/v2/integration/v2_1_final_fixes_report.md`（F1–F6）。

## 自動化測試（2026-12-04，Windows，離線）

| 範圍 | 結果 |
|---|---|
| Python | 原型 481、Stage 03 模型、排程離線 14：全部通過；fixture 一致性 EXIT 0 |
| Java 全回歸 | 1,534 項：0 失敗、0 錯誤、3 略過（既有，需另外的系統屬性） |
| Web | 320 項：319 通過、1 略過（既有）；正式建置通過 |
| Patient App | 58 項 0 失敗；Debug APK |
| Staff App | 70 項 0 失敗；Debug APK |
| F1 修正前後 | 新的真實求解測試在 `06f48d0` 失敗（REPLAN_FAILED／INPUT_INVALID），修正後通過 |

## 100 人實測（經正式啟動器）

38／38 通過：632 項初排 FEASIBLE＋Java PASSED（96 秒）；100／100 帳號隔離；P001、P002 同時進行並**反向完成**；三位交錯完成；兩次自動重排（15.8／11.9 秒，FEASIBLE＋Java PASSED）；P5 候選（14.8 秒）與 P6 套用；五個用戶端路徑版本一致；已完成紀錄在重排與 P6 後逐欄不變。FEASIBLE＝時間上限內的可行解，未證明最佳；10 人場次全部 OPTIMAL（38／38）。

## Android 人工驗收（尚待確認）

模擬器與 Chrome 的畫面點擊沒有由 Claude 執行。請依操作指南 §4：Patient App 登入／重排中提示／版本更新／斷線重試；Staff App 寫入帳號開始、反向完成、P5／P6；三端同時開著確認版本一致。

## 可能與 Codex 發生衝突的檔案

Codex 分支 `feature/scheduling-optimization-analytics`（`719d2cf`）不在本機，**未實際比對**。依開發邊界的靜態判斷：

| 檔案 | 本分支 | 建議 |
|---|---|---|
| `frontend/src/App.tsx` | U1 改 `/patient` 路由 | Codex 若新增分析頁路由：保留雙方 |
| `frontend/src/pages/admin/AdminPage.tsx` | W1 新增 `ReplanPanel` | 保留雙方 |
| `backend/.../security/SchedulerDemoSecurityConfiguration.java` | U1 受檢者角色與 `/me` | 合併後確認分析 API 仍是 `V2_READ`＋`V2_PREVIEW`、受檢者帳號 403 |
| `backend/.../demo/IntegratedDemoService.java`、`IntegratedDemoFixture.java` | A2／A3／U1／U2／F1 | Codex 依邊界不修改；若有修改需人工比對 |
| `backend/.../demo/SchedulerDemoConfiguration.java`、`security/PlanStoreWriteSecurityConfiguration.java`、`oracle/OraclePlanStoreApiService.java` | A2／A3／F1 | 同上 |
| `tools/Start-IntegratedSchedulingDemo.ps1` | F2 大幅改寫 | Codex 若也改啟動方式，以本分支版本為基礎合併，避免兩套啟動器 |
| `docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md` | F5 新增 | Codex 補上最佳化分析頁的操作段落 |
| `SchedulerIndependentResultValidator.java`、`v2SchedulerDemoApi.ts`、`V2SchedulerDemoPage.tsx` | 未修改 | 無 |

兩個 PR 都合併後，請在 `main` 重跑 `tools\v2_1_live_integration\Invoke-V21LiveIntegration.ps1` 與 Java／Web 回歸。

## 已知限制

- 模擬時間是展示用的場次時間，不是臨床量測；不考慮站點間移動時間。
- 寫入只開放本機與 Android 模擬器（10.0.2.2）；實體手機經 Wi-Fi 會被拒（設計如此）。
- C01、C03、M4、D04、D08、結束受檢、受檢者名冊尚未實作；C02／C04 需要 Oracle 測試資料。
- 正式部署（06B、Stage 07A、正式 OraclePlanStore、TLS、Release）維持凍結。

## 下學期

雲端部署、QR Code 識別、完整健檢業務管理（登記／詳情／報到／排入／中止／結束受檢／名冊）、混合式排程引擎接入、iOS V2.1、多人實體場域實驗。

🤖 Generated with [Claude Code](https://claude.com/claude-code)

https://claude.ai/code/session_01CLHe89XLJDJe4hSMSBzgGK
