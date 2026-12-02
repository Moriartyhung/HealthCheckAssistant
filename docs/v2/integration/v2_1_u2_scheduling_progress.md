# V2.1 U2｜排程進度提示

狀態：`DONE / PASS`（2026-12-02 21:28 驗收，分支 `feature/v2-scheduling-progress`，接在 A3 `feature/v2-demo-replan` 的 `cb6305f` 之後；實作 commit `cc5a220`）。

## 1. 結果

初排、自動重排，以及 P5 重排候選執行期間，Web 三個角色頁面、Staff App 與 Patient App 都會顯示**真實**的工作進度：

| 項目 | 內容 |
| --- | --- |
| 工作種類 | 初始排程（INITIAL）、自動重排（REPLAN，完成後由伺服器觸發）、重排候選（CANDIDATE，P5） |
| 階段 | 已送出（SUBMITTED）→ 求解中（SOLVING）→ Java 驗算中（VALIDATING）→ 完成（DONE）或失敗（FAILED）。階段由程式實際執行到哪一步決定：呼叫求解器前進入「求解中」，求解器回傳、開始 Java 驗算前進入「驗算中」 |
| 時間 | 開始與結束時間都是伺服器時間；經過時間（`elapsedMs`）由伺服器計算：執行中為「伺服器現在 − 開始」，結束後為「結束 − 開始」，之後不再變動。畫面標示「伺服器計時」，不在用戶端自行計時 |
| 結果 | 求解狀態（例如 OPTIMAL、FEASIBLE）、Java 驗算（PASSED／FAILED）、結果代碼（CANDIDATE_READY、ACTIVATED，或失敗原因如 SOLVER_TIMEOUT） |

- **不顯示百分比。**求解器不會回報完成百分比，所以只顯示實際階段與經過時間，不使用假的進度條。
- **沒有「排隊中」。**求解工作器一次只做一件，忙碌時直接回 429，不會排隊。「已送出」只代表工作已交給求解工作器、還沒開始執行的那一小段時間。
- 只保留**最新一件**工作；新的工作開始時取代舊的。

## 2. 實作

| 位置 | 內容 |
| --- | --- |
| 後端 `IntegratedDemoService` | 新增工作紀錄，並在初排、自動重排、P5 的實際步驟更新階段。整合展示的 Web 畫面、行動端受檢者、行動端站點三種回應都多一個 `progress` 欄位（第一次工作之前為 `null`）。時間來源是可替換的 `Clock`，測試可以控制 |
| Web | `v2SchedulerIntegratedDemoApi.ts` 嚴格驗證 `progress`；欄位不存在（U2 之前的後端）時視為 `null`。`SchedulingProgress` 元件放在三個角色共用的狀態橫幅下方，隨既有的每秒查詢更新 |
| Staff App、Patient App（Debug 版整合展示） | `MobileProgress` 型別與 `progressLines()`；站點畫面與受檢者畫面顯示同樣兩行文字 |

既有欄位與狀態值都沒有改變，新欄位對舊的用戶端也相容：Web 與 Android 原本就會略過不認得的欄位。

## 3. 驗收

| 測試 | 內容 |
| --- | --- |
| `IntegratedDemoProgressTest` | 以可控時鐘與會卡住的求解器確認：初排進入「求解中」，經過時間等於伺服器時間差；釋放後變成「失敗」，結束時間固定，之後經過時間不再增加；Web、受檢者、站點三種回應的進度一致；自動重排與 P5 各自產生新的工作紀錄 |
| `IntegratedDemoReplanRealFlowTest` 新增（真實求解，10 人） | 初排、自動重排、P5 完成後，進度都是「完成」：Java 驗算 PASSED、有求解狀態、結果代碼正確（CANDIDATE_READY、ACTIVATED、CANDIDATE_READY），經過時間等於結束減開始且大於 0 |
| Web `SchedulingProgress.test.tsx` | 執行中、完成、失敗、沒有工作的顯示；不出現百分比；格式化經過時間；嚴格驗證與舊後端相容 |
| Android `ProgressLinesTest`（兩個 App） | 顯示文字、經過時間格式；從回應讀出進度；沒有進度欄位時不顯示 |
| 既有測試 | Java 全回歸（Oracle IT 全部略過）、Web 測試與建置、兩個 App 的單元測試與 Debug APK |

100 人的實際耗時，在 D1 展示排練時人工記錄一次。

結果（2026-12-02，Windows，離線）：

| 項目 | 結果 |
| --- | --- |
| U2＋A2／A3 測試組（含真實求解流程） | 87 個測試，0 失敗、0 略過 |
| Java 全回歸 | 119 個測試類別、1,522 個測試：0 失敗、0 錯誤、3 略過（原本就略過）；其中 `IntegratedDemoProgressTest` 2、`IntegratedDemoReplanRealFlowTest` 1 |
| Oracle IT | 全部略過，沒有任何 Oracle 連線 |
| Web | 31 個測試檔，294 通過、1 略過；建置通過 |
| Staff App | 61 個單元測試通過；Debug APK 建置成功 |
| Patient App | 47 個單元測試通過；Debug APK 建置成功 |

前兩次執行在 Java 全回歸中途被中斷：thread dump 顯示 Maven 收到外部的關閉訊號，不是測試失敗。改用 `Start-U2-Verify.ps1` 在獨立視窗執行後，全部通過。
