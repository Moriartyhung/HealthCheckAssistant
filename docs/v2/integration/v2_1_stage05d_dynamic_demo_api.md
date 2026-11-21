# V2.1 Stage 05D 受控動態排程展示 API

限單場次固定合成資料。Spring Boot 以第 05B 階段的 Java 硬驗算與第 05C 階段的路線及指標驗算接受 Python CP-SAT 結果。所有候選與合成基準一律 `NOT_PUBLISHED`。

[第四階段展示 API](v2_1_stage04_scheduler_demo.md) · [第四階段驗收](v2_1_stage04_scheduler_demo_acceptance.md) · [05A 契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [05B 求解與硬驗算](v2_1_stage05b_offline_dynamic_rescheduling.md) · [05C 推薦及指標](v2_1_stage05c_next_station_and_metrics.md)

## HTTP 路由

以下列出完整路徑。請求採本機既有 HTTP Basic 身分，須同時具有 `V2_READ` 與 `V2_PREVIEW`。所有展示請求維持 `Cache-Control: no-store`。動態路由的 body 與 query string 均為空。

| Method | URL | Request | Response |
| --- | --- | --- | --- |
| GET | `/api/v2/scheduler-demo/strategies` | 既有策略目錄 | 200，四個策略 ID 字串。 |
| GET | `/api/v2/scheduler-demo/csrf` | 既有 CSRF 取得入口 | 200，`{token}` 並設定展示專用 cookie。 |
| GET | `/api/v2/scheduler-demo/dynamic/scenarios` | 無選擇器 | 200，`[{id,label,steps}]`。 |
| POST | `/api/v2/scheduler-demo/scenarios/{id}/replans/{stepId}/{strategy}` | URL 選擇情境、事件步驟及策略；三個版本標頭、Visit alias 標頭及 CSRF | 202，`Job`。重送同一有效請求可取得既有 ID，回應只含工作中繼資料，`result=null`。 |
| GET | `/api/v2/scheduler-demo/dynamic/jobs/{id}` | 工作 UUID | 200，`Job`。工作執行中 `result=null`，完成後帶候選或業務結果。 |
| GET | `/api/v2/scheduler-demo/scenarios/{id}/steps/{stepId}/baseline-next/{visitAlias}` | URL 指定合成 alias，帶三個版本標頭 | 200，`Baseline`，以原計畫計算 `next`。此讀取不啟動 Solver。 |

Stage 04 的 `/scenarios`、`/scenarios/{id}/runs/{strategy}`、`/comparisons` 入口及 `/jobs/{id}` 回應格式沿用。其中比較入口的完整路徑為 `/api/v2/scheduler-demo/scenarios/{id}/comparisons`。05A 曾提議共用輪詢路由，05D 採獨立 `/dynamic/jobs/{id}`，維持舊輪詢資料形狀與查詢範圍。

### 版本標頭與選擇器

| 標頭 | 值 |
| --- | --- |
| `X-HC-Scheduler-Baseline-Run` | 目錄回傳的 `baselineRunId`。 |
| `X-HC-Scheduler-Baseline-Revision` | 目錄回傳的 `baselineRevision`。 |
| `X-HC-Scheduler-Snapshot` | 目錄回傳的 `snapshotHash`，64 位小寫十六進位。 |
| `X-HC-Scheduler-Visit` | 僅 POST 需要。由該步驟的 `visitAliases` 選一筆，例如 `SYN-V1`。基準查詢的 alias 由 URL 指定。 |
| `Origin`、`X-HC-SCHEDULER-CSRF`、`HC_V2_SCHEDULER_CSRF` | POST 使用既有安全鏈，需單一允許的 Origin、單一 token header 與對應 cookie。 |

標頭須為單值。客戶端送的是版本比對條件，輸入實體由伺服器的 classpath 白名單取得。已知路由以此驗證 Hash 及場次版本，拒絕送 body、query 或分塊傳輸。HTTP 介面無 Task、Execution、容量、觀測、鎖、醫療規則、檔案路徑、命令或求解參數等輸入欄位。

## 合成情境目錄

每個 `Step` 包含 `id,label,baselineRunId,baselineRevision,snapshotHash,observationRevision,policyRevision,visitAliases,replanAtSec,epochAt,timezoneRegion,horizonSec,evidenceValidUntilSec,hasT11Evidence`。每個步驟是獨立的合成重播，各自有基準版本。

| 情境 | 步驟 | 內容 |
| --- | --- | --- |
| `routine` | `after-first` | 同類檢查 occurrence 1 已完成。occurrence 2 的原站 S2、重排候選 S1，含固定的 T11 合成事件。 |
| `routine` | `manual-lock`、`in-progress` | 保留人工鎖或實際執行占用。 |
| `routine` | `capacity-drop`、`late-arrival` | 容量下降使原基準不可行，或延遲後重新計算最早服務時間。 |
| `edge-cases` | `missing-location`、`queue-policy` | 缺可信位置或未核定 QUEUED 規則。 |
| `edge-cases` | `occupancy-conflict`、`infeasible`、`expired-observation` | 固定占用超載、完整硬約束無解、觀測在事件截點已過期。 |

白名單及參數按固定資源讀入。一般場景最多 50 Visit、250 Task、43 站、500 個候選、4 小時合成 horizon、單一 CP-SAT worker、5 秒求解、12 秒 Java 至子程序傳輸上限。資源及單次輸入上限 512,000 位元組，stdout 512,000、stderr 32,000 位元組。既有 Adapter 僅傳允許的子程序環境欄位。操作員依第四階段方式指定 `V2_SCHEDULER_DEMO_PYTHON`、`V2_SCHEDULER_DEMO_SCRIPT_DIR`，目錄另須包含 `dynamic_analysis.py`。生成腳本可用 `--check` 驗證資源。

[固定情境資源](../../../backend/src/main/resources/scheduler-demo-dynamic.json) · [情境產生器](../../../scheduler-offline/generate_dynamic_demo_fixtures.py)

## 工作生命週期、版本、限流與授權

1. 現有 Spring Security 安全鏈先驗證本機展示旗標、`v2-local-dev`、loopback bind、停用 forwarded headers、獨立測試身分及角色。執行 POST 前驗證既有 Origin／CSRF。工作 owner 取自已認證 principal。
2. Controller 驗證版本、情境、步驟、alias 與策略。伺服器選取固定請求並由 Java 建立候選、凍結輸入與來源摘要。
3. 舊版與動態工作共用一個求解席位，競爭時回 429。同一工作在執行期間可重送取得原 ID。兩種模式各自保留最多 16 筆，合計至多 32 筆；超量先移除該模式最早保留的工作。兩種輪詢皆只准同一 owner。
4. 重用鍵含 owner、情境、步驟、Visit alias、策略、基準 run、基準 revision、snapshotHash、完整版本向量摘要及輸入摘要。觀測、政策與日曆等來源版本因此都參與比對。
5. Python 分析延伸回覆須通過 05B 指派與 05C 指標驗算。有驗算通過的候選才建立路線、兩種下一站及選用的 T11 證據。輸出前重新查詢目前版本、來源效期與授權。
6. 保留已驗算 Run 供輪詢。每次回應時從該 Run 重新驗證及投影，版本改變或證據效期已過時清空展示結果。已證明無解也須通過目前版本與效期檢查。有效候選和已證明無解可重用，其他完成狀態只短暫去重 5 秒。

每筆工作以單調時間保存完成後 15 分鐘。證據另有獨立效期，從固定合成快照的 capture 秒數起算，加上該工作的單調經過秒數。未達工作 TTL 但超過證據效期時，輪詢回 `STALE_SNAPSHOT`。重播新工作有自己的合成時間起點。這個時鐘只用於固定合成展示。正式資料的既有 `ACCESS_DENIED` 路徑沿用，白名單無 Oracle 資源。

[動態控制器](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoController.java) · [工作流程](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoService.java) · [共用求解席位](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/SchedulerDemoWorker.java)

## 回應契約與範例

`Job` 欄位為 `id,status,scenarioId,stepId,strategy,visitAlias,version,observationRevision,policyRevision,replanAtSec,epochAt,timezoneRegion,horizonSec,evidenceValidUntilSec,publicationStatus,result`。`version` 含 `baselineRunId,baselineRevision,snapshotHash`。

`Baseline` 欄位為 `scenarioId,stepId,visitAlias,replanAtSec,epochAt,timezoneRegion,horizonSec,next`。

| `Job.result` | 欄位及語意 |
| --- | --- |
| 業務及求解狀態 | `outcome,errorCode,solverStatus,javaValidation,terminationReason,capacityConflict,publicationStatus`。合法候選狀態 `CANDIDATE_READY`、Java `PASSED`。Solver 狀態只從 Java 已驗證的回覆綁定取得。 |
| 兩種下一站 | `baselineNext` 及 `candidateNext`。各自有 `source,planKind,status,visitId,stop,earliestDepartureSec,plannedDepartureSec,reason,versions,publicationStatus`。UI 只有收到 `GO_NOW` 才提示可出發；入站服務時間以 `stop.startSec` 為準。 |
| 路線及共同指標 | `comparison` 含 `versions,replanAtSec,epochAt,strategy,baseline,candidate,changes,changedCount,metricsComparable`。兩份 plan 各帶版本、可行性、診斷和 `byVisit,byStation,metrics`。原計畫失效時保留原指派及問題，`metricsComparable=false`，原指標留空。 |
| T11 | `t11` 在有可信 companion 時包含 `outcome,versions,findings,publicationStatus`。適用的 SOFT 診斷保留 `dynamicScoring=POLICY_UNRESOLVED`，未計入動態 Objective Score。 |

### 成功摘要

`routine/after-first` 與 `MIN_MAKESPAN` 的完成工作包含下列欄位值。此段節錄 `result`。

```json
{
  "outcome": "CANDIDATE_READY",
  "errorCode": null,
  "solverStatus": "OPTIMAL",
  "javaValidation": "PASSED",
  "terminationReason": "PROVEN_OPTIMAL",
  "capacityConflict": null,
  "publicationStatus": "NOT_PUBLISHED"
}
```

基準下一站為 S2。候選下一站為 S1 的 occurrence 2，開始第 50 秒、結束第 70 秒。Java 重算 Makespan 與 Objective Score 均為 70。供真實子程序回傳與輪詢使用的基準時段為 [75,95)。候選版本在 `comparison.versions.candidateRevision`，也用於 `candidateNext.versions`。

### 拒絕摘要

POST 成功受理並完成後，業務錯誤仍使用 HTTP 200 工作回應。例為固定占用在 S1 與降容衝突，以下為 `result`。

```json
{
  "outcome": "FIXED_ASSIGNMENT_CONFLICT",
  "errorCode": "FIXED_ASSIGNMENT_CONFLICT",
  "solverStatus": "NOT_RUN",
  "javaValidation": "NOT_RUN",
  "terminationReason": "NOT_STARTED",
  "capacityConflict": {"checkpointId": "S1", "startSec": 60, "endSec": 70},
  "baselineNext": null,
  "candidateNext": null,
  "comparison": null,
  "t11": null,
  "publicationStatus": "NOT_PUBLISHED"
}
```

`DATA_INCOMPLETE`、`STALE_SNAPSHOT`、`POLICY_UNRESOLVED`、`INFEASIBLE`、`UNKNOWN`、`SOLVER_TIMEOUT`、`SOLVER_ERROR`、`CHECK_FAILED`、`ACCESS_DENIED` 均有各自的終止結果。拒絕結果無候選指派及動態下一站。原生 UNKNOWN 保留其狀態，運輸逾時使用 SOLVER_TIMEOUT。沒有剩餘項目回 `NO_REMAINING_TASKS`，`errorCode=null`。

HTTP 層直接拒絕採既有 `{code,message,requestId,details}`，例為 `{"code":"STALE_SNAPSHOT","message":"合成排程版本已變更，請重新載入情境","requestId":"<UUID>","details":[]}`。

| HTTP | 代表情境 |
| --- | --- |
| 400 | `INVALID_INPUT`，body／query、標頭格式、策略不符合契約。 |
| 401／403 | `UNAUTHENTICATED`／`FORBIDDEN`，身分、角色、loopback、Origin 或 CSRF 檢查。POST 的 Origin 與 CSRF 要求先於控制器。 |
| 404 | 未知 scenario、step、Visit 或 job。未授權的其他 owner、已過期或錯路由的工作同樣回 `JOB_NOT_FOUND`。 |
| 409 | 提交或基準查詢時的預期版本與目前白名單不符。 |
| 429 | `SCHEDULER_BUSY`，任一模式已有工作。 |
| 503 | `FEATURE_DISABLED`，本機展示未開啟；關閉中的共享 worker 回 `SOLVER_UNAVAILABLE`。 |

## 05E 使用契約

先讀取動態情境與策略目錄，保存選定步驟的三個版本值與 alias。獨立的基準閱讀使用 `baseline-next`。每次要 POST 時，緊鄰提交前向既有 `/csrf` 取得新 token 與 cookie。實機驗證中，插入另一筆 Basic 認證的 GET 會清除原 CSRF cookie。POST 完成後用 job ID 輪詢 `/dynamic/jobs/{id}`，按 `status` 區分進度與完成、按 `result.outcome` 區分候選與拒絕。以 `comparison.versions` 和 `epochAt` 呈現原、新方案；`metricsComparable=false` 時顯示原方案診斷及候選獨立指標。T11 有合成證據時顯示證據狀態與政策待核定。遇到 409、404 或結果 `STALE_SNAPSHOT`，以新目錄版本重新開始，不顯示舊候選。

## 測試與重播

從專案根目錄使用固定版 Python 驗證資源，再於 `backend` 用同一 CP-SAT 環境測試。

```powershell
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
Set-Location backend
mvn -o '-Dtest=DynamicDemoApiTest,SchedulerDemoServiceTest,SchedulerDemoSecurityTest,SchedulerDemoCpsatTest,DynamicReplanIntegrationTest,DynamicRouteAnalysisTest' "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" test
```

[API 聯調與拒絕測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoApiTest.java)

### 驗證結果（2026-11-21）

- Java 17 離線 Maven `package` 完成，1,068 通過、1 略過、0 失敗、0 錯誤。略過項為未啟用的規模 Benchmark。05D API 23 項、05B S01–S12 聯調 37 項、05C 聯調 29 項均通過。另回歸現有 V1 API、第四階段控制器與安全機制。四策略數值仍為 120、165、90、15。
- Python 固定原型、動態及 v0.3 測試共 490 項通過，合成情境資源的 `--check` 通過。
- 以打包後 Spring Boot 啟動隨機 loopback 連接埠，配合實際 Python CP-SAT 驗證 CSRF cookie 與 token、HTTP 202、同身分輪詢、原站 S2、候選 S1、Java 分數 70、T11 待核定及舊情境目錄。測試後關閉該本機程序，資料庫設定只指向離線占位端點。
- 驗證同版本重送、不同策略／步驟不共用工作、deny-by-owner、嚴格 bodyless 請求、混合模式競爭、16 筆上限、工作 TTL、證據較早到期、觀測／政策換版、拒絕無解／UNKNOWN／逾時／程式失敗、授權撤回及惡意 Solver 指派或分數。拒絕結果的候選、比較及候選下一站皆為空。

本階段停在 05D 人工驗收，05E 介面與正式接入另行審核。
