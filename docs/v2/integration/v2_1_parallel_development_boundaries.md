# V2.1 並行開發邊界：排程最佳化成效分析（Codex）與產品主線（Claude）

日期：2026-12-02。依據 `main`＝`d89b8bf` 加上 A1（`feature/v2-api-alignment`）的程式碼。

## 1. 分工

| 線 | 負責 | 內容 |
| --- | --- | --- |
| X1 排程最佳化成效分析 | Codex | 一般排程與最佳化排程比較、四種排程策略比較、量化指標、甘特圖 |
| A2、A3、U2、U1、W1、M1、M2 | Claude | P1–P6 進入展示 profile、排程進度提示、受檢者測試帳號、三個用戶端改接 V2 API |

兩條線都在本機合成展示環境（`v2-local-dev`）進行，結果維持 `SYNTHETIC`。兩條線都不修改既有排程演算法，也不新增底層驗收階段。

## 2. Codex 可以自由新增的位置（獨佔）

| 層 | 位置 |
| --- | --- |
| 後端程式 | 新 package `com.healthcheckassistant.v2.scheduling.analysis`，以及 `backend/src/test/java/.../scheduling/analysis` |
| 後端 API | 只用 `/api/v2/scheduler-demo/analysis/**`。這個前綴已經在既有的 `SchedulerDemoSecurityConfiguration` 保護範圍內（`V2_READ`＋`V2_PREVIEW`；POST 沿用 `/api/v2/scheduler-demo/csrf`），**不需要改任何安全性設定**。Controller 的 `@Profile` 與啟用條件照抄 `SchedulerDemoController`，不要修改原檔 |
| 後端資料 | 新目錄 `backend/src/main/resources/scheduler-analysis/` |
| Python | `scheduler-offline/` 底下以 `analysis_` 開頭的新檔案，例如 `analysis_baseline.py`、`analysis_metrics.py`、`test_analysis_*.py` |
| Web | 新目錄 `frontend/src/pages/analysis/`、新檔案 `frontend/src/api/v2SchedulerAnalysisApi.ts` 與其測試 |
| 文件 | 新目錄 `docs/v2/analysis/` |

## 3. Codex 只能讀取、不要修改的部分

### 3.1 排程演算法與契約（已完成，不重新開發）

- `scheduler-offline/strategy.py`（`VERSION`、`STRATEGIES` 四個名稱、目標式）、`dynamic_contract.py`、`dynamic_replan.py`、`dynamic_analysis.py`、`generate_demo_fixtures.py`、`generate_dynamic_demo_fixtures.py`、`stage03*.patch`
- `backend/.../scheduling/contract/**`、`SchedulingInput*.java`、`SchedulingResult.java`、`SchedulingValidation*.java`
- `backend/src/main/resources/scheduler-v02/*.json`（逐位元組比對的 schema）、`scheduler-demo-fixtures/**`、`scheduler-demo-dynamic.json`、`shared-contract-fixtures/**`
- `docs/v2/contracts/v2-enums.json`

要使用求解器或驗算器時，**呼叫**既有的 `OfflineSolverFlow`、`PythonSubprocessSolverAdapter`、`SchedulerIndependentResultValidator`，或在 Python 端 import `strategy.py`，不要複製後修改。

### 3.2 Claude 接下來會修改的部分（衝突風險最高）

| 位置 | 會被哪一項修改 |
| --- | --- |
| `backend/.../scheduling/demo/IntegratedDemo*.java`、`SchedulerDemoWorker.java`、`SchedulerDemoService.java`、`SchedulerDemoController.java`、`DynamicDemo*.java` | A2（共用 `InMemoryPlanStore`）、A3（P5／P6）、U2（工作的真實狀態與時間） |
| `backend/.../scheduling/persistence/**`、`scheduling/oracle/**` | A2、A3 |
| `backend/.../v2/security/**` | A2（Plan-Store 寫入鏈的展示版）、U1（受檢者帳號） |
| `backend/src/main/resources/application*.yml`、`backend/pom.xml` | A2、U1 |
| `frontend/src/api/v2/**`、`frontend/src/api/v2SchedulerIntegratedDemoApi.ts`、`frontend/src/types/**` | A2、U2、W1 |
| `frontend/src/pages/integrated/**`、`pages/patient/**`、`pages/staff/**`、`pages/v2/**`、`pages/admin/AdminPage.tsx` | U1、U2、W1 |
| `mobile-app/**`、`ios-app/**` | M1、M2、U1 |
| `PROJECT_STATUS.md`、`docs/HANDOFF_TO_CLAUDE.md`、`docs/v2/integration/**` | 狀態文件由 Claude 維護；Codex 的結果寫在 `docs/v2/analysis/`，再由 Claude 摘要進狀態文件 |

### 3.3 可以引用、不要修改的既有元件

- Web：`frontend/src/pages/admin/SchedulerTimeline.tsx`（甘特圖可以 import 重用）、`V2SchedulerDemoPage.tsx`、`V2SchedulerDynamicDemo*.tsx`、`frontend/src/api/v2SchedulerDemoApi.ts`。如果需要不同的甘特圖，請在 `pages/analysis/` 另寫新元件。
- 後端：`SchedulerDemoService` 的四策略比較（`POST /api/v2/scheduler-demo/scenarios/{id}/comparisons`）可以呼叫，不要修改它的回應格式。

## 4. 不得改變的 API

以下路徑的方法、請求、回應格式與錯誤碼都維持不變：

- `/api/v2/scheduler-demo/strategies`、`/scenarios`、`/scenarios/{id}/runs/{strategy}`、`/scenarios/{id}/comparisons`、`/jobs/{id}`、`/csrf`
- `/api/v2/scheduler-demo/dynamic/**`、`/scenarios/{id}/replans/**`、`/scenarios/{id}/steps/**`
- `/api/v2/scheduler-demo/integrated/**`（包含 `mobile/**`、`initial`、`apply`、`ws1`、`ws2`、`retry`）：U1、U2 會由 Claude 修改，Codex 不要依賴其中的受檢者名冊（U1 會移除受檢者端的全員清單）
- P1–P4 與 P5／P6：`/api/v2/sessions/{sessionId}/plan-state`、`/api/v2/tasks/{taskId}/executions`、`/api/v2/sessions/{sessionId}/tasks/{taskId}/start|complete`、`/api/v2/plan-store/csrf`
- `/api/v2/sessions/**`、`/api/v2/rulesets/**`、`/api/v2/visits/**`
- V1：`/api/ws1/check`、`/api/ws2/complete`、`/api/patients/**`、`/api/admin/progress`

## 5. 不得改變的資料模型

- 四種策略的名稱：`MIN_TOTAL_WAITING_TIME`、`MIN_MAKESPAN`、`MIN_MAX_WAITING_TIME`、`MIN_TOTAL_TARDINESS`。如果要加入「一般排程」，請另外命名（例如 `BASELINE_ARRIVAL_ORDER`），只在 analysis 內部使用，不要加進 `STRATEGIES`，也不要加進 `/strategies` 的回應。
- `SchedulingInput`／`SchedulingResult`／`UnifiedSchedulingInput`／`UnifiedSchedulingResult`、`hc-scheduler-dynamic/0.1` 契約與 JCS-SHA256 雜湊欄位。
- `PlanStore` 與 `InMemoryPlanStore` 的 record（Plan、Slot、Start、Done、Outcome）。
- 整合展示的行動端 DTO（`patientId`、`taskId`、`stationId` 等欄位名稱）。
- `docs/v2/contracts/v2-enums.json` 的所有列舉值。

分析需要的新欄位（例如各指標、甘特圖的資料列）請定義成 analysis package 自己的 DTO，不要擴充上面的模型。

## 6. 建置與相依套件

- 不要修改 `backend/pom.xml`、`frontend/package.json`、`frontend/package-lock.json`、`mobile-app/**/build.gradle*`、Python 的相依清單。需要新套件時先提出，由專題負責人決定，避免兩邊同時改 lock 檔。
- 唯一需要動到共用檔案的地方是註冊新頁面：`frontend/src/App.tsx` 新增一個 route，以及管理頁導覽列新增一個連結（`frontend/src/pages/admin/AdminPage.tsx`）。各自只新增一行，不要改其他內容；合併時如果有衝突，保留雙方新增的行即可。

## 7. 公平比較的要求（建議）

- 一般排程與四種策略要用**同一組**合成資料，並用**同一個**評估函式計算指標（總等待時間、最長等待時間、完成時間、延誤）；各結果都要通過 `SchedulerIndependentResultValidator`，才能放進比較表。
- 一般排程要是可重現的確定性規則，例如依到達順序、先到先服務的貪婪排程，並在文件中寫清楚規則。
- 結果標示 `SYNTHETIC`，不要宣稱代表真實健檢中心的成效。

## 8. 分支與合併

- Codex 從最新的 `main` 建立 `feature/scheduler-analysis`。
- 兩條線各自開 PR，由專題負責人 Moriartyhung 審查與合併；合併前各自先 rebase 到最新的 `main`，再跑一次自己的測試。
- 如果真的需要改動 §3.2 的檔案，先在 PR 或群組說明，由 Claude 在主線上加入需要的擴充點，不要兩邊同時修改。
