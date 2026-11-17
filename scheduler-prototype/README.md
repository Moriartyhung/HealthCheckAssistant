# HealthCheckAssistant V2.1 OR-Tools 排程原型（第一階段）

> **PROTOTYPE_SYNTHETIC，不是正式排程。** 只接受合成資料（`dataClass=SYNTHETIC`、受檢者 ID 以 `SYN-` 開頭），
> 輸出一律標示 `isOfficialSchedule=false`。容量、移動時間、場次時段與目標權重都是**合成假設**，
> 不是老師核定的正式營運規則。不得輸入真實病患資料。

本目錄是獨立的 Python 專案：不連 Spring Boot、Oracle 或任何正式 API，也不修改 backend／frontend／mobile-app／ios-app／database。
唯一讀取的專案檔是老師的站點定義 `../docs/v2/reference/checkpoint_utf8.txt`（唯讀，驗證 SHA-256）。

## 1. 環境（Windows PowerShell）

需求：Windows x64、**64 位元一般版（GIL）Python 3.14**。OR-Tools 9.15.6755 在 PyPI 有 `cp314-win_amd64` wheel。
只安裝在本目錄的 `.venv`，不動系統 Python；直接呼叫 `.venv\Scripts\python.exe`，不需要 `Activate.ps1`（避開執行原則限制）。

```powershell
cd C:\Users\attcg\Projects\HealthCheckAssistant\scheduler-prototype

# 1) 確認 Python：應顯示 3.14.x、AMD64、64 bit、GIL build
py -3.14 -c "import sys,platform,struct; print(sys.version); print(platform.machine(), struct.calcsize('P')*8, 'bit'); print('free-threaded' if getattr(sys,'_is_gil_enabled',lambda:True)()==False else 'GIL build')"

# 2) 建立專用虛擬環境並安裝
py -3.14 -m venv .venv
.\.venv\Scripts\python.exe -m pip install --upgrade pip
.\.venv\Scripts\python.exe -m pip install -r requirements.txt

# 3) 確認可匯入
.\.venv\Scripts\python.exe -c "import ortools; from ortools.sat.python import cp_model; print('ortools', ortools.__version__)"

# 4) 鎖定實際安裝版本（含 numpy／protobuf 等相依套件）
.\.venv\Scripts\python.exe -m pip freeze > requirements-lock.txt

# 5) 測試與效能紀錄
.\.venv\Scripts\python.exe -m pytest
.\.venv\Scripts\python.exe -m pytest -m "not slow"     # 略過 50 人情境
.\.venv\Scripts\python.exe scripts\run_benchmark.py    # 產生 out\benchmark.json
```

一次完成驗收（環境資訊、pytest JUnit、`requirements-lock.txt`、效能紀錄，全部寫入 `out\`）：

```powershell
.\.venv\Scripts\python.exe scripts\run_acceptance.py
```

2026-11-10 實測（Windows 11、Python 3.14.0 64 位元、OR-Tools 9.15.6755、8 執行緒）：87 passed／0 skipped／0 failed；
5／20／50 人情境皆在時限內回 **FEASIBLE**（未證明最優），全部通過 checker。結果為合成資料，不是正式排程。

若第 2 步失敗：

| 現象 | 原因 | 處理（不改系統 Python） |
|---|---|---|
| `No matching distribution found for ortools==9.15.6755` | 32 位元 Python，或 free-threaded（3.14t）版本沒有 wheel | 安裝 64 位元一般版 3.14；或另裝 Python 3.13 x64，改用 `py -3.13 -m venv .venv`（9.15.6755 也支援 3.13） |
| SSL／proxy 錯誤 | 公司／學校網路 | 依網路設定 `pip --proxy`，不要關閉憑證驗證 |
| 匯入時 DLL 錯誤 | 缺 MSVC runtime | 安裝 Microsoft Visual C++ Redistributable x64 |

未安裝 OR-Tools 時，求解器相關測試（`test_solver.py`、`test_scenarios.py`）會自動 skip，其他測試照常執行；
`solve()` 會回 `SOLVER_UNAVAILABLE`，不會產生排程。

## 2. 目錄

```
scheduler-prototype/
  requirements.txt        ortools==9.15.6755、pytest==8.4.2（安裝後另產生 requirements-lock.txt）
  pytest.ini
  src/hc_sched/
    catalog.py            讀取並驗證老師 checkpoint 檔（43 站／28 類／hash）
    domain.py             場次、檢查定義、站點、移動、需求、task、結果狀態
    validate.py           求解前驗證：INPUT_INVALID／DATA_INCOMPLETE／WARNING
    model.py              CP-SAT HARD 限制
    objective.py          PROTOTYPE_ONLY 加權目標（含 SOFT 偏好）
    solve.py              驗證→建模→求解→結構化結果→checker 複驗
    checker.py            獨立驗證器（不用 OR-Tools）
    synthetic.py          固定種子合成資料
    reschedule.py         第一階段未實作（回 RESCHEDULE_NOT_IMPLEMENTED）
    __main__.py           命令列
  scripts/generate_data.py   重新產生 data/synthetic/
  scripts/run_benchmark.py   5／20／50 人運算時間
  data/synthetic/         合成情境（5／20／50 人，以及 PET 缺件範例）
  tests/
```

命令列：

```powershell
.\.venv\Scripts\python.exe -m hc_sched generate --patients 20 --seed 20261110 -o data\synthetic\my.json
.\.venv\Scripts\python.exe -m hc_sched solve data\synthetic\synthetic_p020_seed20261110.json -o out\p020.result.json
.\.venv\Scripts\python.exe -m hc_sched check data\synthetic\synthetic_p020_seed20261110.json out\p020.result.json
```
（`-m hc_sched` 需在 `src` 目錄下執行，或先設定 `$env:PYTHONPATH="src"`。）

## 3. 合成假設（全部 PROTOTYPE_ONLY）

| ID | 假設 | 正式狀態 |
|---|---|---|
| A1 | 每站容量 = 1 | 老師未提供容量；正式資料缺件 |
| A2 | 同位置（同樓層／同區域）移動 = 1 分鐘 | 未提供 |
| A3 | 跨位置移動明確列出：10F／11F／7F／8F 之間 10 分鐘，與放射科之間 15 分鐘（取老師提示區間上限，雙向各一筆有向邊） | 老師只給 5～10／5～15 分鐘提示，無起終點與方向 |
| A4 | 場次 08:00–17:00，日期 2099-01-01（虛構） | 08:00 為老師規則；結束時間未提供 |
| A5 | 受檢者、需求、到達時間由固定種子產生（預設 20261110） | 個人需求來源未核定 |
| A6 | 每人需求明列櫃檯（首）與後櫃檯（末） | 首末補齊政策未核定，程式不自動補 |
| A7 | 預設不排 PET | PET 位置未知 |
| A8 | MRI variant 隨機為 UNKNOWN／GENERAL／ABDOMEN | 個人 variant 未提供 |
| A9 | 目標權重：makespan 1、totalFlow 0、waiting 1、T05 2、T10 5 | 沒有正式權重或優先順序 |

已採用的老師規則（來源 `docs/v2/phase-02a/07` §2）：43 站／28 類／分鐘、同類擇一、首站櫃檯、末站後櫃檯、08:00 開始、位置分區（HARD）；
10F 中午前、腹部超音波 09:30 前（SOFT，只進目標函數）；空腹優先（SOFT，只保留資料、不建模、不推測進食時間）。

## 4. 輸入 JSON（`hc-sched-input/0.1`）

完整範例見 `data/synthetic/synthetic_p005_seed20261110.json`。時間一律為當地 `HH:MM`。

```jsonc
{
  "schemaVersion": "hc-sched-input/0.1",
  "dataClass": "SYNTHETIC",                 // 其他值 → INPUT_INVALID
  "scenarioId": "SYN-P005-S20261110",
  "provenance": { "generator": "synthetic/0.1", "seed": 20261110,
                  "catalogSourceRef": "docs/v2/reference/checkpoint_utf8.txt",
                  "catalogSha256Lf": "0460…6683", "assumptions": [ {"id":"A1","text":"…"} ] },
  "session": { "sessionId": "SYN-SESSION-…", "date": "2099-01-01", "timezone": "Asia/Taipei",
               "startLocal": "08:00", "endLocal": "17:00" },        // endLocal 缺 → DATA_INCOMPLETE
  "examDefs": [ { "examCode": "REGISTRATION", "name": "櫃檯", "kind": "SERVICE", "flowRole": "FIRST",
                  "fastingPreferred": false, "fastingVariant": null } ],
  "checkpoints": [ { "checkpointCode": "11", "name": "櫃檯1", "examCode": "REGISTRATION",
                     "durationMin": 5, "capacity": 1, "locationCode": "HC_10F", "sourceLine": 1 } ],
  "travel": { "sameLocationMin": 1,
              "edges": [ { "fromLocation": "HC_10F", "toLocation": "HC_11F", "minutes": 10 } ] }, // 有向，不推對稱
  "softRules": [
    { "ruleCode": "T05_10F_BEFORE_NOON", "kind": "LOCAL_END_PREF", "strength": "SOFT",
      "localTime": "12:00", "locationCode": "HC_10F", "examCodes": [] },
    { "ruleCode": "T11_FASTING_PRIORITY", "kind": "PRIORITY_PREF", "strength": "SOFT",
      "examCodes": ["BLOOD_DRAW","ABDOMINAL_US","MRI","PET","CORONARY_CT"] }        // 只保留，不建模
  ],
  "patients": [ { "patientId": "SYN-P001", "arrivalLocal": "08:05",
                  "demands": [ {"examCode": "REGISTRATION"}, {"examCode": "MRI", "variant": "UNKNOWN"},
                               {"examCode": "CHECKOUT"} ] } ],                   // variant 預設 UNKNOWN
  "objective": { "policy": "PROTOTYPE_ONLY",
                 "weights": { "makespan": 1, "totalFlow": 0, "waiting": 1,
                              "softRules": { "T05_10F_BEFORE_NOON": 2, "T10_ABDOMINAL_US_BEFORE_0930": 5 } } },
  "solver": { "maxTimeSec": 10, "numWorkers": 8, "randomSeed": 61110, "maxDeterministicTime": null }
}
```

位置代碼沿用 02C：`HC_10F`、`HC_11F`、`RADIOLOGY`、`HC_7F`、`HC_8F`；PET 為 `null`。
`examCode` 沿用 `docs/v2/phase-02c/01-source-manifest.md` 的 28 個內部代碼。

## 5. 輸出 JSON（`hc-sched-result/0.1`）

以下數值為示意，實際值以求解結果為準。

```jsonc
{
  "schemaVersion": "hc-sched-result/0.1",
  "planKind": "PROTOTYPE_SYNTHETIC", "isOfficialSchedule": false, "disclaimer": "…",
  "scenarioId": "…", "inputHash": "<輸入 canonical JSON 的 SHA-256>",
  "status": "OPTIMAL",          // 見下表
  "issues": [ { "code": "SOFT_RULE_NOT_MODELED", "category": "WARNING", "blocking": false,
                "path": "softRules[2]", "message": "…" } ],
  "solver": { "engine": "OR-Tools CP-SAT", "ortoolsVersion": "9.15.6755", "statusName": "OPTIMAL",
              "wallTimeSec": 0.8, "objectiveValue": 123, "bestObjectiveBound": 123,
              "params": { "maxTimeSec": 10, "numWorkers": 8, "randomSeed": 1, "maxDeterministicTime": null },
              "modelStats": { "patients": 5, "tasks": 53, "candidateIntervals": 110, "orderLiterals": 150, "stations": 30 } },
  "objective": { "policy": "PROTOTYPE_ONLY",
                 "components": [ { "name": "makespan", "weight": 1, "value": 180, "weighted": 180 },
                                 { "name": "soft:T10_ABDOMINAL_US_BEFORE_0930", "weight": 5, "value": 0, "weighted": 0 } ] },
  "schedule": {                  // 只有 OPTIMAL／FEASIBLE 才有，否則 null
    "timeUnit": "MINUTE_FROM_SESSION_START", "sessionStartLocal": "08:00", "sessionEndLocal": "17:00",
    "patients": [ { "patientId": "SYN-P001", "arrivalLocal": "08:05", "arrivalMin": 5,
                    "finishMin": 120, "finishLocal": "10:00", "flowMin": 115, "serviceMin": 90,
                    "travelMin": 23, "waitMin": 2,
                    "tasks": [ { "orderNo": 1, "taskId": "SYN-P001#REGISTRATION", "examCode": "REGISTRATION",
                                 "flowRole": "FIRST", "variant": "UNKNOWN", "checkpointCode": "11",
                                 "checkpointName": "櫃檯1", "locationCode": "HC_10F",
                                 "startMin": 5, "endMin": 10, "startLocal": "08:05", "endLocal": "08:10",
                                 "durationMin": 5, "travelBeforeMin": 0, "waitBeforeMin": 0,
                                 "fastingPreferred": false, "softDeviationMin": { "T05_10F_BEFORE_NOON": 0 } } ] } ] },
  "metrics": { "patients": 5, "tasks": 53, "makespanMin": 180, "makespanLocal": "11:00",
               "totalFlowMin": 0, "totalWaitMin": 0, "totalTravelMin": 0, "softDeviationMin": { } },
  "checker": { "ok": true, "violations": [], "softDeviationMin": { }, "totalTravelMin": 0, "totalWaitMin": 0 },
  "timing": { "validateSec": 0.01, "buildSec": 0.05, "solveSec": 0.8, "totalSec": 0.9 }
}
```

| status | 意義 | 有 schedule？ | 有呼叫求解器？ |
|---|---|---|---|
| `INPUT_INVALID` | 格式錯誤、重複或衝突資料、非合成資料、把 SOFT 標成 HARD | 否 | 否 |
| `DATA_INCOMPLETE` | 缺結束時間、容量、時間、位置（PET）、移動邊、首末需求、權重… | 否 | 否 |
| `SOLVER_UNAVAILABLE` | 未安裝 OR-Tools | 否 | 否 |
| `OPTIMAL` | 已證明為此 PROTOTYPE 目標下的最優解 | 是 | 是 |
| `FEASIBLE` | 時限內找到可行解，未證明最優 | 是 | 是 |
| `INFEASIBLE` | 已證明在 HARD 限制下無解 | 否 | 是 |
| `UNKNOWN` | 時限內沒找到解，也沒證明無解 | 否 | 是 |
| `MODEL_INVALID` | 模型建立錯誤（程式缺陷） | 否 | 是 |

主要 issue code：`SESSION_END_MISSING`、`CAPACITY_MISSING`、`DURATION_MISSING`、`LOCATION_MISSING`、`NO_USABLE_CHECKPOINT`、
`TRAVEL_EDGE_MISSING`、`FIRST_LAST_DEMAND_MISSING`、`OBJECTIVE_WEIGHT_MISSING`、`ARRIVAL_MISSING`（DATA_INCOMPLETE）；
`DUPLICATE_PATIENT_ID`、`DUPLICATE_DEMAND`、`DUPLICATE_CHECKPOINT_CODE`、`DUPLICATE_EXAM_CODE`、`TRAVEL_EDGE_CONFLICT`、
`NON_SYNTHETIC_DATA_REJECTED`、`NON_SYNTHETIC_PATIENT_ID`、`ARRIVAL_OUTSIDE_SESSION`、`VARIANT_INVALID`、
`SOFT_RULE_STRENGTH_INVALID`、`OBJECTIVE_POLICY_NOT_APPROVED`、`EXAM_LOCATION_NOT_UNIQUE`（INPUT_INVALID）。
站點層級缺件只在該類檢查被需要時阻擋；沒人需要時只回 WARNING。

## 6. 模型

時間單位為分鐘，0 = 場次開始。每個需求一個 task（同類多站共用），每個候選站一個 optional interval。

**HARD**

1. 同類擇一：候選站 presence 恰一個為真。
2. 受檢者一次只做一項，相鄰兩項間至少隔移動時間（成對排序布林＋冗餘 `NoOverlap`）。
3. 站點同時人數 ≤ 容量（容量 1 用 `NoOverlap`，>1 用 `Cumulative`）。
4. 櫃檯先於其他所有項目、後櫃檯晚於其他所有項目（含移動時間）。
5. 開始 ≥ 到達時間；結束 ≤ 場次結束。
6. 未知 MRI variant 不視為 ABDOMEN（只影響空腹偏好旗標，不改 HARD 限制）。

**目標（PROTOTYPE_ONLY）**：minimize `w_makespan·makespan + w_flow·Σ總耗時 + w_wait·Σ等待 + Σ_rule w_rule·Σ max(0, 完成 − 目標時刻)`。
等待 = 完成 − 到達 − 檢查時間，**包含移動**；它與總耗時只差常數，擇一調整即可。

**checker**：只取每筆指派的站點與起訖，由輸入重新計算擇一、時長、到達、場次邊界、重疊、移動、首末、容量及軟性偏離。
每次 OPTIMAL／FEASIBLE 都會附上 checker 結果。

**可重現**：合成資料固定種子；求解可設 `numWorkers=1` 與 `maxDeterministicTime`，得到與機器速度無關的結果。

## 7. 未來 Spring Boot 整合方向（尚未實作）

- Java 端組出 `hc-sched-input` JSON（資料來自核可的 ruleset／日曆／需求），以子程序或獨立服務呼叫本模組；
  結果的 `inputHash`、`solver`、`objective` 對應 `HC_PLAN_RUN`，`schedule.tasks` 對應 `HC_PLAN_TASK`。
- 正式資料進來前，必須拿掉 `SYNTHETIC` 限制並另行核可容量、日曆、移動、個人需求與目標政策；本原型不提供正式排程 API。

## 8. 第一階段限制

- 重新排程未實作；一類檢查每人只支援一次；只排 `required=true`。
- 同類候選站必須位在同一位置（目前老師資料皆如此）。
- 未建模：空腹優先、檢查間前置／間隔、休息與時段例外、跨場共用資源、行動能力別移動時間、先到先排公平性。
- 100 人效能測試留待下一階段。

## 9. v0.2 契約層（第一階段，`src/hc_sched/v02/`）

依 `docs/v2/integration/28_scheduler_unified_contract_proposal.md`（遠端分支 `feature/v2-phase02f4c-demand-import` @ `d605519f`）實作
**JSON → 嚴格解析 → Domain → Hash／時間驗證 → 結構驗證**。v0.1 的 model／objective／checker／solve 完全未改；v0.2 求解器見第 10 節。

| 模組 | 內容 |
|---|---|
| `wire.py` | 嚴格 JSON：重複 key、NaN／Infinity、非整數 lexeme（1.0、1e0、-0）、BOM、非法 UTF-8、lone surrogate、大小上限；契約 schema（未知欄位拒絕、缺鍵／不可 null → DATA_INCOMPLETE、bool 不冒充 int、ID 為十進位字串）；未知 contractVersion／hashProfile → UNSUPPORTED_CONTRACT |
| `canonical.py` | JCS-SHA256-V1（RFC 8785 子集：UTF-16 key 排序、JCS escaping、不 normalize）；`snapshotHash`（facts 白名單）、`inputHash`（六個 envelope key）、`baseRevisionHash` |
| `timebase.py` | 原始字串先驗（小數最多 6 位）、整數微秒 Instant、整數秒差、region／offset 一致、跨午夜與 DST、還原保留原精度；`lossless_scale()` 為無損 GCD 縮放預留介面 |
| `domain.py` | Visit／Task／Offering／Candidate／Run 等；ID 原樣保存、occurrence 獨立、required 與 selectionDecision 分開；`trusted` 永遠 False |
| `validate.py` | profile／capability／executionMode、三層 Hash 重算、時間軸、唯一性與自然鍵、每 run 每 subjectRef 一個 Visit、父子與 revisionVector、參照完整性、選做規則、L／U 界線、容量與有效時窗、有向移動邊覆蓋、HARD／SOFT／目標分量、candidate 一致與完整性 |
| `issues.py` | `INPUT_INVALID`／`DATA_INCOMPLETE`／`INFEASIBLE`（前處理 HARD_WINDOW_EMPTY）／`WARNING`（一律不阻擋）與 failureCode |

```powershell
.\.venv\Scripts\python.exe -m pytest tests\v02
```

`tests/v02/local_data/` 的兩個 JSON 是從 28 號文件 §8／§9 原樣複製的範例，只供 Python 本地測試，**不是 Java／Python 共用 golden fixture**；
共用 fixture 待 Codex 依 29 號文件建立後再做跨語言一致性測試。

### v0.2 共用 fixture 驗證（`tests/v02/shared/`）

`tests/v02/shared/hc-scheduler-0.2/` 是 Codex 分支 `385adde` 的 `shared-contract-fixtures/hc-scheduler-0.2/` 原始 Git bytes（`-text`，不得修改）。
`tests/v02/test_v02_shared_fixtures.py` 逐案比對 manifest 預期與 Python 結果；`scripts\v02_shared_fixture_report.py` 產生 `out\v02_shared_fixture_report.json`。
選做項目的 `selectionEvidenceRef` 只有在呼叫端注入非 wire 的 `SyntheticSelectionEvidence`（測試 harness）時才算核實；Python 驗證通過不代表 Java 的可信 Snapshot 核定。

## 10. v0.2 CP-SAT 求解器（`model.py`／`objective.py`／`checker.py`／`solve.py`／`cli.py`）

流程：`validate_json` → 求解前能力檢查 → 建模 → `CpSolver.solve` → 擷取（乘回 GCD 單位，精確整數秒）→ **獨立 checker** → result JSON。
checker 不讀模型變數，只用輸入 envelope 與 result 重算；不通過時一律回 `CHECK_FAILED`、`assignments: []`、`acceptanceStatus: REJECTED`。

| 模組 | 內容 |
|---|---|
| `model.py` | 只排 SELECTED task；每 task 恰一個 Java candidate（optional interval）；每 Visit `AddCircuit`（node 0 起點；首站移動、實際相鄰有向移動，不假設三角不等式）＋冗餘 NoOverlap；station 依容量時段的 Cumulative（固定占位區間）；HARD PRECEDENCE min／max lag（含 Java 展開的 FIRST／LAST）；無損 GCD 縮放 |
| `objective.py` | `MAKESPAN`＝最大 endSec；`END_BY:<id>`＝Σ max(0, end − target)（`AddMaxEquality` 精確等式）；建模前 int64 上界檢查 |
| `checker.py` | 身分與 Hash／revision／run 綁定、limits 回聲、覆蓋與 omission、candidate 綁定、時窗、orderNo／重疊／首站與相鄰移動、容量掃描、PRECEDENCE、FIRST／LAST、目標重算與 bound／gap（12 位 HALF_EVEN）；違規代碼與 Java 獨立驗證器同名 |
| `solve.py` | 狀態對映：OPTIMAL→PROVEN_OPTIMAL、INFEASIBLE→PROVEN_INFEASIBLE、MODEL_INVALID→MODEL_REJECTED、FEASIBLE／UNKNOWN→UNSPECIFIED（**FEASIBLE 不是 OPTIMAL，UNKNOWN 不推定為 TIME_LIMIT**）；未安裝 OR-Tools → SOLVER_UNAVAILABLE |
| `cli.py` | 程序邊界（下述） |

```powershell
# stdin：input JSON；stdout：只有 result JSON（exit 0 時一次寫出）；stderr：每行一個 JSON 診斷
# 用 cmd 轉向，確保 stdin／stdout 是原始 bytes（PowerShell 管線會轉碼）
$env:PYTHONPATH = "src"
cmd /c ".venv\Scripts\python.exe -m hc_sched.v02.cli < tests\v02\shared\hc-scheduler-0.2\F01\normal.json > out\f01_result.json 2> out\f01_diag.jsonl"
$LASTEXITCODE
# 選項：--scale gcd|none（預設 gcd）、--synthetic-selection-evidence FILE（測試用選做核實 port）
```

exit 0＝已產生完整 result（任何 resultStatus，**不代表 Java 驗收**）；1＝程序異常；2＝輸入無法綁定成 result（stdout 空白）。

不支援（明確拒絕，`UNSUPPORTED_CAPABILITY`／`INPUT_INVALID`）：非 PLANNED Visit、空腹規則、未展開的 FIRST／LAST、
同一 task 重複出現在多個 END_BY、`INITIAL_PENDING_ONLY` 以外的 executionMode、PRECEDENCE 以外的 HARD 限制。

測試：`tests\v02\test_v02_solve_offline.py`（不需 OR-Tools；checker、狀態、CLI 協定）、
`tests\v02\test_v02_cpsat.py`（**真正 CP-SAT 求解**：F01、跨位置、有向移動、非三角、分時段容量、PRECEDENCE、FIRST／LAST、INFEASIBLE、CHECK_FAILED、UNKNOWN、CLI 子程序）。

## 11. v0.2 合成情境產生器與 benchmark（SYNTHETIC）

- `tests/v02/synth_v02.py`：可重現產生器（同 n／seed → byte-identical input）。12 種合成檢查、每人只排明確 SELECTED 項目，
  另含 UNDECIDED／EXCLUDED task；明確的站點容量時段、服務時長、有效時窗、有向不對稱移動、HARD PRECEDENCE（含 maxLag）。
  也提供負面情境：超載、移動不足、HARD 循環、maxLag 不可能。
- `tests/v02/test_v02_synthetic_bench.py`：產生器合法性、5 人 × 3 真正求解、可重現、GCD 對照、負面情境不可行證明、
  竄改真正解後 checker 抓到超載／移動不足／HARD 違反；20 人案例標 `slow`。
- `scripts/v02_benchmark.py`：5／20／50 人 benchmark；紀錄與分析在 `benchmarks/v02/README.md`。
  主表約需 65 分鐘（單執行緒、50 人每次跑滿 300 秒 wall 上限）；`--sizes 5` 快速版約 1 分鐘。

## 12. 路徑 DP 下界與最佳化證據

- `model.py` 預設加入每 Visit 路徑 DP 下界（`ModelOptions.route_dp_bound`）：唯一最晚 task 的 end ≥ atSec + 不排隊時的最短路徑時間。
  這是冗餘限制，不改路徑、容量或目標的建模；`ModelOptions.baseline()` 可完全回退到初版模型。
- `hint.py`：可解釋的貪婪排程，經獨立 checker 驗證可行；作為 CP-SAT hint（`SolveStrategy.greedy_hint`）實測沒有幫助，預設關閉。
- `scripts/v02_diagnose.py`：SOLVER_OBJECTIVE_SLACK 逐解證據、容量／worker／hint／DP 對照。
- 證據與數據：`benchmarks/v02/optimization_evidence.md`。

## 13. 實驗性動態重新排程（`src/hc_sched/v02_reschedule/`，SYNTHETIC）

`hc-reschedule/0.1-experimental`：**不是** v0.2 正式契約；不放寬 v0.2 parser、不改共用 schema、結果永遠 NOT_PUBLISHED。

- 輸入：未修改的 v0.2 base input（currentTime 當下已套用事件後的事實）＋實驗 overlay（每個 task 的
  COMPLETED／IN_PROGRESS／LOCKED／PENDING／CANCELLED、currentTimeSec、受檢者目前位置、原排程、穩定性權重）。
- 已發生事實原樣保留；進行中任務剩餘占用計入容量；鎖定固定；PENDING 不早於 currentTime；路徑自目前位置起算；
  HARD 以「已發生＋新排程」整體判定；事實本身違反 HARD 時回 INFEASIBLE 而不求解。
- 目標：原 MAKESPAN／END_BY ＋ 穩定性（時間變動、換站、變動任務數；合成權重，不是醫療政策）。
- 獨立 checker：`v02_reschedule/checker.py`（拒絕竄改歷史、移動鎖定、排入取消、排在過去）。
- CLI（實驗）：`python -m hc_sched.v02_reschedule.cli < request.json`（request = {base, overlay}）。
- 契約差異提案（供 Codex 審查）：`docs/dynamic_rescheduling_contract_proposal.md`。
- 測試：`tests/v02/test_v02_reschedule.py`（1～2 人）。
