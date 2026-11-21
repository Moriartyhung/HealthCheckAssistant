# Stage 06C-1｜Execution、事件與位置觀測

**EXISTING。** `HC_EXECUTION` 定義 attempt、Offering、狀態、開始／結束及 `ROW_VERSION`。`HC_EXEC_EVENT` 定義事件與發生／記錄時間；`HC_VISIT_EVENT` 定義報到、位置、空腹／進食及 scope 變更。正式排程 Reader 目前只查 Visit Event 的 `ARRIVED`／`LOCATION_OBSERVED`，未查 Execution 與 Execution Event。06A-2 的 Execution 投影證據來自固定合成資料列。 [V2.0 DDL](../phase-02b/production/V2000_001_tables.sql) · [DDL 約束](../phase-02b/production/V2000_003_checks.sql) · [狀態矩陣](v2_1_stage05a_state_observation_matrix.md) · [06A-2](v2_1_stage06a_offline_snapshot_validation.md)

## Task 與 attempt 判定

**PROPOSED。** 以 Task occurrence 作排程鍵，Execution ID 與 attempt 序號作執行鍵。每個納入事實須綁同場次、Visit、Ruleset、Exam、Task 及 Offering（若適用）。先驗證來源完整性與事件水位，再把已知有效的事件按權威版本重播。排序使用來源水位與事件因果關係；跨來源的同時事件須有核定採信順序或報衝突。

| 狀態 | 可信事實與投影 | 缺件或拒絕條件 |
| --- | --- | --- |
| Task `PENDING` | 待做且已選者可進待排集合；已有有效 MANUAL 鎖的指派固定。已中止的舊 attempt 只留歷史，其後續 Task 轉態須有核定。 | 若有已核對仍活躍的 attempt，屬固定事實衝突；缺 attempt 完整性或狀態證據回 `DATA_INCOMPLETE`。 |
| Task／Execution `QUEUED` | `QUEUED` 事件與 `QUEUED_AT` 只證明排入，保留其 Offering 承諾與隊列證據。 | 回 `POLICY_UNRESOLVED`，待業務核定撤隊、承諾與可否移動。 |
| Task／Execution `IN_PROGRESS` | 必須有唯一有效 LIVE attempt、Offering、實際 `STARTED_AT`、可追溯的 `STARTED` 事件或等效權威佐證、有效預計結束。產生 `ACTUAL` 占用，固定站點與實際開始，保留預計結束的估計性質。 | 缺 attempt、開始、位置或估計回 `DATA_INCOMPLETE`；估計已過期或改版回 `STALE_SNAPSHOT`；已確認的多個活躍 attempt 或相斥占用回 `FIXED_ASSIGNMENT_CONFLICT`。 |
| Task／Execution `COMPLETED` | 使用已確認的 `HC_EXECUTION.ENDED_AT` 和 `TASK_COMPLETED`，核對 Task `COMPLETED_AT`。保留可用的實際 START／END 歷史錨點。若只有經核可的歷史完成事件，只投影已證明的完成時刻。現場位置仍須由可信位置或已核准的出發錨點決定。 | 已完成項目退出候選與未來占用。必要 START／END 或位置缺失回 `DATA_INCOMPLETE`。 |
| Execution `ABORTED` | `ABORTED` 事件與可信停止時刻結束單次 attempt。其後可重試、跳過或取消，須由核定的 Task 轉態記錄決定。 | 停止時刻未證明時保留未解除占用的疑義。已確認仍執行卻要求移除占用回 `FIXED_ASSIGNMENT_CONFLICT`；後續政策未核定回 `POLICY_UNRESOLVED`。 |
| Task `CANCELLED`／`SKIPPED` | 分別提供可信終止事件、理由、操作者及生效點；排除新指派，保留實際事實與歷史。 | 若仍有活動 attempt 或互斥有效鎖回 `FIXED_ASSIGNMENT_CONFLICT`；若已選 HARD 後繼依賴該 Task，回 `POLICY_UNRESOLVED`。 |

**時間來源。** 實際開始、完成及停止由具站點執行權的操作人員或核定設備回報，連結一次 attempt、一個核對過的站點及事件版本。投影必須核對狀態列與同一可見水位的事件；兩者互斥時阻擋。輸入可能只有 `RECORDED_AT` 或歷史匯入時間，缺少真正發生時間時該錨點留缺。WS1 確認碼的產生時間只屬確認碼流程；WS2 歷史完成最多提供其能證明的完成事實。 [Stage 05 觀測依據](v2_1_stage05a_state_observation_matrix.md)

## 執行中預計結束

**PROPOSED。** 由站點核定人員或已核定的設備來源回報 `estimateRef, estimateRevision, attemptId, offeringId, observedAt, recordedAt, expectedEndAt, methodRef, validFrom, validUntil, approverRole, revocationRef`。若來源提供剩餘秒數，須有明確觀測基準，Java 僅可在核定語意下以該時點加精確整秒轉換。估計須晚於觀測與重排截點；驗證時若已到預計結束而狀態仍為進行中，需取得更新估計或完成證據。缺估計回 `DATA_INCOMPLETE`；到期、已引用新版或撤銷回 `STALE_SNAPSHOT`。Offering 的標準時長與 STARTED_AT 不可直接推估剩餘時間。

## 報到、位置與觀測異動

| 事件 | PROPOSED 可用性 |
| --- | --- |
| `ARRIVED` | 對應到場／報到事實。另須獨立證明位置與可出發條件；到場順序來自 `ARRIVAL_SEQ` 及其核定政策。 |
| `LOCATION_OBSERVED` | 要求 `locationId, observedAt, recordedAt, sourceRef, observationRevision, validUntil`，並核對可出發時間與 release。遲到更新 release 需帶核定事件，保留變更生效點。 |
| `FOOD_INTAKE`、`FASTING_STARTED`、`FASTING_REPORTED` | 僅在業務核定類型、效期與 T11 政策適用時使用。領餐與未知回報不推成進食、空腹或新的 HARD 約束。 |
| `SCOPE_CHANGED` | 記錄相容模式與世代。DDL 的 `SCOPE_GENERATION` 限這個類型；不能當成所有觀測的 revision 或正式授權。 |
| `LEGACY_IMPORTED`／`ASSIGNMENT_REMOVED`（Execution Event） | 前者保留歷史來源，後者記錄移除指派。只有具相應核定的專屬事件可證明現場停止、取消或略過。 |

更正與撤銷以新事件引用原事件，載明有效時點、記錄時點、原因及操作者／權限，提升集合 revision 與事件水位。已納入快照的資料即失效。新快照依核定規則重播；如無合法且仍有效的替代證據，回 `DATA_INCOMPLETE`。在有效期終點 `validUntil` 或權威撤銷已生效後，舊快照回 `STALE_SNAPSHOT`；若被撤銷的是資料存取權，回 `ACCESS_DENIED`。可影響當前狀態的遲報不得使用較新的記錄時間冒充發生時間。

**BLOCKED。** 未見正式的 V2 Execution 轉態、位置／延遲、T11、估計或取消／略過命令接點，也沒有完整的集合版及事件覆蓋證明。正式 DB 權限與資料可用性仍待 06B。

**REQUIRES_APPROVAL。** 站點主管核定設備／人員與估計效期；場務核定位置優先序、時間校準與 release；健檢規則主管核定排隊、取消、略過、重試與 T11；DBA 核定 Execution／Event 最小權限、讀視圖及異動一致性。 [回歸情境與服務候選](v2_1_stage06c_gap_matrix.md)
