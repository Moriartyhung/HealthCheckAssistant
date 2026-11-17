# 動態重新排程契約差異提案（供 Codex／Java 審查；實驗性，SYNTHETIC）

狀態：Python 原型 `hc_sched.v02_reschedule`（`hc-reschedule/0.1-experimental`），只供合成資料離線實驗。
本文件**不是**已核定契約。它不修改 v0.2 共用 schema，也不放寬 v0.2 parser 或 Java 驗收器。
所有欄位名稱、狀態語意與權重，都要等 Java 審查、老師核定業務規則後才能進入正式版本。

## 1. 現況與界線

- v0.2 正式支援的範圍只有 `INITIAL_PENDING_ONLY`：Task 全部 PENDING、`locks=[]`、`initialObservationsComplete=true`、Visit 為 PLANNED（28 §6、Java `SchedulerIndependentResultValidator`）。
- 28 §6 已預留的後續 execution profile：`actualInterval`、`manualLock`、`inProgress`；並註明剩餘時長與可調整性須老師核定、CANCELLED 對既有 plan 的影響另議。
- 原型因此採用「**未修改的 v0.2 base input ＋ 實驗 overlay**」兩份文件：
  - base 仍是合法 v0.2 input，只描述 currentTime 當下、已套用事件後的事實（容量時段、offering 時長、有效時窗、candidate），由呼叫端提供。
  - overlay 描述執行狀態。
  - 結果是獨立的 `hc-reschedule-result/0.1-experimental`，不是 v0.2 result，也不會被 v0.2 CLI 或 Java 驗收器接受。

## 2. 原型的 overlay（實驗性）

| 欄位 | 型別 | 語意（原型） | Java 需要提供／決定 |
|---|---|---|---|
| experimentalContract | 字串 | `hc-reschedule/0.1-experimental` | 正式名稱與版本規則 |
| dataClass | 字串 | 只接受 `SYNTHETIC` | 正式資料分類 |
| baseInputHash | 64 hex | 綁定同一份 base 的 inputHash | 是否改為 snapshot 內欄位、雜湊範圍 |
| currentTimeSec | 整數秒 | 重排基準時間；PENDING 不得早於它 | 可信時間來源、與 session 時鐘的關係 |
| taskStates[] | 物件 | 每個 SELECTED task 恰一筆；缺少即 DATA_INCOMPLETE | 狀態來源（Task.status 與觀察紀錄的對應） |
| ・COMPLETED.actual | offeringId、startSec、endSec | 已發生，原樣保留；endSec ≤ currentTime | actualInterval 的來源、observationRevision、修正流程 |
| ・IN_PROGRESS.inProgress | offeringId、startSec、expectedEndSec | 不移動、不中止；[currentTime, expectedEnd) 占用容量 | **剩餘時長證據**（remainingDurationEvidence）與延長規則 |
| ・LOCKED.lock | candidateId、startSec、endSec | 固定 candidate 與時間；必須 ≥ currentTime 且落在 candidate 內 | manualLock 的權限、lockRevision、鎖定過期 |
| ・PENDING | — | 可重排 | — |
| ・CANCELLED | — | 不排入；相關 HARD 限制移除（見 §4） | 取消對後續 task 的影響 |
| positions[] | visitId、locationId、atSec | 受檢者目前位置與可出發時間；有待排／鎖定任務者必填；atSec ≥ currentTime；進行中者必須在該站、atSec ≥ expectedEnd | 位置觀察來源、移動中狀態如何表達 |
| baselinePlan[] | taskId、checkpointId、startSec | 原排程，用於穩定性 | 原排程應以哪一版已接受結果為準（runId） |
| stabilityWeights | 三個整數字串 | 合成實驗權重 | **不是醫療政策**；正式權重或字典序需核定 |

## 3. 原型的處理規則

1. base 先走 v0.2 `validate_json`＋`precheck`，規則完全不變。
2. overlay 的檢查規則：
   - 嚴格結構：未知欄位 → INPUT_INVALID，缺件 → DATA_INCOMPLETE，非 SYNTHETIC → UNSUPPORTED。
   - 一致性：歷史不得重疊、位置不得早於 currentTime、鎖定不得在過去等。
3. 已知事實先檢查，有違反就直接回 INFEASIBLE（`solveStatus=NOT_RUN`），不呼叫求解器、不修正事實：
   - 固定任務彼此違反 HARD → `FIXED_HARD_VIOLATED`。
   - 後續任務已開始、前置任務卻未做 → `HARD_PREDECESSOR_NOT_DONE`。
   - 進行中任務的剩餘時間落在已關閉或容量不足的時段 → `FIXED_LOAD_EXCEEDS_CAPACITY`。
   - 鎖定之間超出容量 → `LOCKED_LOAD_EXCEEDS_CAPACITY`。
4. CP-SAT 殘餘模型：重用 v0.2 `build_model`，未修改它。
   - PENDING 與 LOCKED 進入路徑與容量；LOCKED 的 candidate 與時間固定。
   - 路徑從 positions 起算。
   - IN_PROGRESS 的剩餘占用從容量時段扣除；COMPLETED 不占未來容量。
   - 一端固定的 HARD 先後以常數 anchor 進入線性限制。
   - 時間單位 1 秒，不做 GCD。
5. 目標由兩部分組成：
   - 原 v0.2 分量（MAKESPAN、END_BY），在「已發生＋新排程」的整體上計算；
   - 穩定性分量：
     - `STABILITY:TIME_SHIFT`：Σ|新開始 − 原開始|；
     - `STABILITY:STATION_CHANGE`：換站數；
     - `STABILITY:MOVED_TASKS`：有任何變動的任務數，用來避免單一異常導致全面改動。

   以上都只計 PENDING，並以精確重算值回報。
6. 獨立 checker 只讀 base、overlay 與 result，檢查：
   - 歷史原樣保留、鎖定不變、取消不排入、不排在過去；
   - 候選時窗、自目前位置起算的路徑與移動、含進行中占用的容量；
   - 以整體判定的 HARD、目標與穩定性重算。

   不通過時一律 CHECK_FAILED，且不附排程。

## 4. 尚待核定的業務規則

1. **進行中任務的剩餘時長**：expectedEndSec 由誰提供、以什麼證據；延長的上限與通知。
2. **站點在進行中關閉**：原型直接拒絕（INFEASIBLE），不中止也不截斷進行中的檢查。正式流程需定義：讓它做完、移到他站，或人工處理。
3. **CANCELLED 的影響**：原型移除與它相關的 HARD 限制，並在 `droppedConstraints` 列出。若移除會切斷先後鏈（A ≺ X ≺ B，且剩餘規則推不出 A ≺ B），就回 UNSUPPORTED，不自行推定。
4. **鎖定的權限與效期**：鎖定是否可被系統建議解除；鎖定與 HARD 衝突時的處理。原型直接回 INFEASIBLE。
5. **受檢者位置**：移動中、離開現場、暫時離開等狀態目前無法表達；原型只接受「在某位置、某時刻起可出發」。
6. **穩定性與原目標的取捨**：加權和或字典序、權重值、是否允許延後其他受檢者以吸收單一異常。
7. **原排程版本**：baseline 應對應哪一個已接受的 run，重排結果是否要回填 parentRunId。
8. **事件的表達**：原型假設 Java 已依事件重建容量時段、offering 時長與 candidate。若要讓 Python 依事件推導，需另定事件 schema，但不建議這樣做。

## 5. 對 Java 的建議（尚未實作）

- 新 executionMode（例如 `EXECUTION_STATE_V1`），而不是放寬 `INITIAL_PENDING_ONLY`。
  - `locks`、`actualIntervals`、`inProgress`、`positions` 都作為 payload facts，納入 snapshotHash（新的 snapshotProfile）。
  - `currentTimeSec`、`baseline` 與穩定性權重納入 inputHash（類似 run／objective）。
- 結果：新增 `preserved`（已發生事實的原樣回聲）與 `stability` 區塊；omission reason 新增 `CANCELLED`；新增 `droppedConstraints`。
- Java 獨立驗收器需新增的檢查：
  - 歷史回聲完全相等、鎖定不變、PENDING ≥ currentTime；
  - 自 positions 起算的路徑；
  - 容量包含進行中剩餘占用；
  - HARD 以整體判定。
- 在 Java 核定前，Python v0.2 CLI 與共用 fixtures 不接受任何上述欄位。
