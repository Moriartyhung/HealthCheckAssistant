# V2.1 Stage 05A 動態重排契約

2026-11-21｜人工審核稿｜適用於單場次離線合成資料。既有能力以 review/v2.1-scheduler-demo 的 HEAD a76d698 為準，第四階段 Chrome 複驗另見工作樹內的驗收報告。本稿定義候選契約，實作及政策核定另行放行。

## 1. 沿用架構與版本

維持 Java 組裝與授權、既有 Python stdio Adapter 與 CP-SAT、Java 獨立驗算、受控展示 API 和 byVisit／byStation。提案為明確選用的 `hc-scheduler-dynamic/0.1`，能力 `DYNAMIC_REPLAN`。它沿用 v0.2 實體、時間、約束與候選語意，以及 v0.3 策略表達，使用獨立的輸入、輸出及事實投影。新模式不以刪除已完成項目或偽造 PENDING 的方式塞入舊 envelope，這會遺失固定占用、HARD 時間錨點及版本證據。

- `hc-scheduler/0.2` 與 `hc-scheduler-offline/0.3` 的 schema、hash 投影、入口、狀態及舊 fixture 沿用。現有 parser 會拒絕非初排能力或非空 locks。動態呼叫由明確的版本分派處理，未知版本或能力回 `UNSUPPORTED_CONTRACT`／`UNSUPPORTED_CAPABILITY`，無自動降級。
- v0.3 四種策略的既有名稱與輸出保留。動態 profile 需獨立驗收計量政策，首個展示案例可只核定一種策略。相同快照內的多策略比較共用事實摘要，各自綁定策略、限制與驗算版本。舊版等待公式不直接用來宣稱動態結果具有同一計量母體。

[v0.2 統一契約](28_scheduler_unified_contract_proposal.md) · [v0.3 策略契約](v2_1_stage03c_strategy_contract.md) · [現行 strict parser](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/StrictSchedulerJsonReader.java) · [Java/Python Adapter](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/PythonSubprocessSolverAdapter.java) · [Java 獨立驗算](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineStrategyValidator.java)

## 2. 請求與快照

下列為動態 wire 的必要欄位群及語意。採 strict UTF-8 JSON、v0.2 安全整數秒與字串 ID；同一場次 epoch、有效時域及時區須與基準一致。有效區間採半開 [start, end)。`replanAtSec` 是本次重排的事實截點；`capturedAt` 是一致讀取的時間，顯式區別。Java 驗證事件發生時間不晚於截點，未來的容量修訂或預計結束須有獨立的生效時間及來源。重排時點、資料有效期與工作的存活時間各有獨立語意。

| 欄位群 | 必要內容與檢核 |
| --- | --- |
| Envelope | `contractVersion`、`hashProfile`、`correlationId`、`snapshotId`、`snapshotHash`、`inputHash`、`payload`；拒絕未知欄位、重複鍵及未知能力。 |
| `payload.baseline` | `baselineRunId`、`baselineRevision`、`baselineResultHash`、`baselineKind`（本階段僅接受 `SYNTHETIC_REFERENCE`）、不可變的逐 Task 基準指派及其取證來源。基準與快照須同場次、相同時域；其日曆版允許與最新日曆不同，差異須可追溯。基準未涵蓋的 Task 只在選擇／需求已核定且契約明確支援該變更時加入，首版拒絕臨時增項。 |
| `payload.facts` 的場次與對象 | `dataClass=SYNTHETIC`、`capturedAt`、`time`、`replanAtSec`、session、ruleset、calendar、visits、tasks。Task 使用 `taskId` 並驗證 `(visitId, examDefId, occurrenceNo)` 唯一，保留 variant、required、selection 與硬界線。身份只帶不透明 alias。 |
| `payload.facts.observations` | 逐 Visit 的到場證據、最新可出發位置／時間與放行時間。逐 Task 的完成紀錄、目前 attempt、實際起訖、固定的預計結束及其證據。取消／略過保留狀態、原因與生效事件。適用且啟用 T11 合成加權時必須帶相符的合成進食來源。 |
| `payload.facts.fixedOccupancies` 與 `locks` | 逐 Task 引用有效 execution 或人工鎖，固定 Offering／站點／location、起訖與 resourceDemand。人工鎖另綁基準 run、基準指派、revision、有效區間及核定來源。實際執行和人工鎖一致時只占用一次，證據分開保留。 |
| `payload.facts` 的資源與規則 | locations、stations、offerings、capacityWindows、來源日曆與開放／關閉事實、travelEdges（方向、profile、所選秒數）、constraints（occurrence 綁定的 START／END、最短／最長 lag）、softPreferences、policies。HINT、猜測反向邊及無來源的零秒不進可行域。 |
| `payload.facts.revisionVector` 與證據 | 分項綁定基準 run、場次、Ruleset、日曆與容量、需求／選做、Task／Execution、到場／位置／進食、鎖、動線、政策與授權 scope。每項必要來源有 ref、revision、digest、適用 scope、有效起迄、完整性聲明與可供 Java 核對的撤銷識別。空集合須有完整性證據；缺失與確知不存在有不同語意。 |
| 派生資料及求解參數 | `payload.executionMode=DYNAMIC_REPLAN`、`effectiveOfferWindows`、`candidates`、`run`（新 runId、parentRunId、capabilities、solverLimits）、`strategy`、`objectivePolicy`。Java 產生候選與證據引用，Python 只從其選取。 |

建議沿用 `JCS-SHA256`，事實投影另名 `hc-scheduler-dynamic-facts/0.1`。令 H 為同一 canonical hash 函數：

- `snapshotHash = H({snapshotProfile, baseline: payload.baseline, facts: payload.facts})`。
- `baseRevisionHash = H(payload.facts.revisionVector)`，作版本向量比較摘要並在結果回傳。
- `inputHash = H({contractVersion, hashProfile, correlationId, snapshotId, snapshotHash, payload})`，綁定派生候選、時限與策略。獨立固定預期 hash 後才能接受 Solver 回覆。Hash 驗證內容一致性；授權、證據效期及撤銷由 Java 的可信來源驗證。

在組裝前、送入 Solver 前及 Java 接受結果前核對作用範圍與完整版本向量。回應有效結果時亦須能確認版本仍有效，避免輪詢／重用跨版本。若觀測在受理時已過期，或求解中基準、事件、容量、日曆或政策改版，回 `STALE_SNAPSHOT`。若授權被撤銷，回 `ACCESS_DENIED`。來源時間先後矛盾或資料不足時，回有原因的拒絕，禁止取舊快照替代。未來若有正式採用操作，需在權威交易內再驗授權與所有依賴版本，另走正式 Roadmap。

[現有來源驗證](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/FormalSnapshotAssembler.java) · [現有 Hash 投影](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SchedulerContractHashes.java) · [正式整合 Roadmap](scheduler_v02_formal_integration_roadmap.md)

## 3. 求解與 Java 驗算

1. 依[狀態矩陣](v2_1_stage05a_state_observation_matrix.md)決定歷史錨點、固定占用、可排 Task 和阻擋項。已完成 Task 不回到候選指派，必要的已知實際 START／END 保留用於前置。執行中固定已知 Offering 與實際開始，以有版本的預計結束作未來占用與後繼時間錨點，結果須標示其估計性質。
2. 站點容量以最新合成日曆的明確區段為準，在時窗內逐段加總固定占用與新指派。容量變動本身不切斷連續開放窗；確知關閉區間依 v0.2 以 gap 處理。固定占用若已超出新容量或與有效人工鎖矛盾，先回固定事實衝突，由人工決定，Solver 不移動占用來製造可行結果。
3. 受檢者延遲採有證據的 release 與可出發錨點。未開始服務的下界取重排截點、場次／Visit／Task／Offering 硬下界，以及可出發錨點加有向移動時間的最大值。進行中下一段以已固定的預計結束與站點出發，避免個人重疊。欠缺可信當前位置、時間或必要方向邊時回缺件。若合法候選在完整資料下耗盡，才回已證明無解。
4. Python 求剩餘任務，Java 以同一份凍結快照重新驗證結果繫結、可排 Task 完整性、較新版本、固定資料、個人不重疊、容量／開放窗、方向移動及所有 HARD 約束。Java 另重算策略分數與已啟用的 SOFT 偏離；原生最優性狀態與 Java 可行性驗算各自呈現。對前置依賴已取消或略過的 Task，只有未來核定且可追溯的例外才可改寫約束。首版擋下相關請求。

## 4. 結果、差異及下一站

- 結果繫結請求的版本、correlationId、snapshotId、snapshotHash、inputHash、baseRevisionHash、基準 run／revision 與候選 run／revision。Java 提供 `outcome`、`solverStatus`、`javaValidation`、限量 issues（code、欄位或合成 alias、原因），且一律 `publicationStatus=NOT_PUBLISHED`。
- `CANDIDATE_READY` 只在 Solver 回 `OPTIMAL` 或符合試行政策的 `FEASIBLE`，且 Java 驗算、授權及版本回查通過後出現。指派含 `taskId`、occurrence、visitId、candidateId、offeringId、站點、起訖、順序與 `lockKind`。仍有效的固定未來指派與可變指派以同一份資料產生 byVisit／byStation；執行中獨立標示，歷史不進候選。沒有未處理的已選 Task（含執行中或固定的未來服務）時回 `NO_REMAINING_TASKS`，保留完成證據及基準版本，不呼叫 Solver、不產生候選 run。
- 差異使用 Task occurrence，列原／新站點、時間、順序與原因。明確區分 `UNCHANGED`、`MOVED`、`COMPLETED_SINCE_BASELINE`、`CANCELLED_SINCE_BASELINE`、`SKIPPED_SINCE_BASELINE`，並附固定或變更證據。沒有可追溯觸發原因時，只呈現結果變動與策略，不揣測因果。基準在最新快照失效時標註失效原因；兩者都可行且同一計量範圍時才展示可比較的差值。
- 下一站有兩個獨立來源。依基準顯示用 `BASELINE_PLAN`，讀有效、獲准的計畫並核對當前狀態，沿計畫順序找下一指派，不啟動 Solver。合成基準清楚標示 `SYNTHETIC_REFERENCE`。重排推薦用 `REPLAN_CANDIDATE`，從已驗算且版本仍有效的新路線取第一個未執行的指派。兩者回各自的版本、Task、站點、可出發時間、服務區間與原因。可出發時間尚未到時標示等待。前置未滿足或站點失效時，不跳過受約束項或以候選替換基準。拒絕結果不提供重排推薦。
- 不可變基準與候選分開保留，候選記錄 parent、採用的事實版本、原因、策略、Solver／驗算版本、操作者的合成識別、請求 ID、時間及結果摘要。在記憶體淘汰後重新以版本固定的合成情境重播；持久保存、授權與保留期另行核定。Java 的接受只代表技術驗算。

| `outcome` | 判定與可回傳內容 |
| --- | --- |
| `DATA_INCOMPLETE` | 缺必要事實、來源、充足的剩餘時間或方向邊。回缺件 code，Solver 未啟動。 |
| `STALE_SNAPSHOT` | 版本不一致、事實或來源效期已過。保留診斷及已知求解狀態供稽核，丟棄候選。 |
| `INFEASIBLE` | 完整 HARD 事實足以證明所有時窗無解，或 Solver 附有適用的證明理由。分別保留 `NOT_RUN` 與原生 `INFEASIBLE`。 |
| `UNKNOWN` | Solver 如實回報未證明有解或無解。無可靠終止證據時保留未指明原因。 |
| `SOLVER_TIMEOUT`／`SOLVER_ERROR` | Adapter 逾時或程序啟動、傳輸、程序失敗。與原生 `UNKNOWN` 分開；無可信 Solver 回覆時 `solverStatus=null`。 |
| `CHECK_FAILED` | Java 發現綁定、指派、硬約束或分數錯誤，`javaValidation=FAILED`。 |
| `ACCESS_DENIED` | 身分、scope、場次、權限或資料分類不允許。輸出安全原因，不透露範圍外存在性。 |
| `POLICY_UNRESOLVED`／`FIXED_ASSIGNMENT_CONFLICT` | **提案新增的診斷**。前者適用 QUEUED 或終止狀態的 HARD 前置尚未核定，後者適用鎖及實際事實互斥或固定占用已違反版本化容量。均先阻擋，保留有界出處。 |

上述失敗皆令 `candidate=null`、`assignments=[]`、`byVisit=[]`、`byStation=[]`、`diff=[]`、`recommendation=null`。基準如仍獲授權可獨立查閱。拒絕情形不產生新排程結果版本。

## 5. 受控展示 API 草案（05D）

沿用 `/api/v2/scheduler-demo` 的安全邊界。提案新增 `POST /scenarios/{id}/replans/{stepId}/{strategy}`，伺服器白名單決定完整 baseline、事件步驟及快照，沿用無 body、無 query、獨立 CSRF、同源、loopback、本機測試身分及 `Cache-Control: no-store`。回 202 與 jobId，在既有同一身分的 `GET /jobs/{id}` 讀結果。動態結果使用獨立的版本化分支，舊工作回應及既有 API 形狀沿用。重用鍵另綁身分、情境、策略、基準 run／revision、snapshotHash、版本向量及策略版本；重用前回查效期。

基準下一站查詢提案為 `GET /scenarios/{id}/steps/{stepId}/baseline-next/{visitAlias}`，只讀取白名單合成情境所屬 Visit。查詢回自身計畫版本與觀測時點，授權與 freshness 驗證後才顯示。以 401／403 表示驗證或授權失敗，未知或不可見的資源按既有邊界回 404，超過工作上限回 429，展示停用回 503。提交前偵測舊版次可回 409；已受理工作在 200 工作結果內以 `STALE_SNAPSHOT` 報告，不把所有 Solver 退回映射成 HTTP 錯誤。動態 wire 由 Java 內部組裝。正式核准計畫讀取、寫入和發布另外審核。

[現有展示 API](v2_1_stage04_scheduler_demo.md) · [現有工作重用與結果映射](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/SchedulerDemoService.java) · [第四階段驗收](v2_1_stage04_scheduler_demo_acceptance.md) · [案例](v2_1_stage05a_scenario_test_plan.md) · [未決事項](v2_1_stage05a_open_decisions.md)
