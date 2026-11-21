# V2.1 Stage 05A 狀態與觀測矩陣

2026-11-21｜人工審核稿。以下「首版處理」是合成動態契約的安全預設，涉及現場轉態、例外或臨床判斷仍待核定。

## Task、Execution 與指派的欄位分工

Task 反映受檢項目狀態。Execution 反映一次 attempt，列舉為 QUEUED、IN_PROGRESS、COMPLETED、ABORTED。指派鎖沿用 V2.1 設計的 `LOCK_KIND=NONE/ACTUAL/MANUAL`，與 Task 狀態分開，無 `LOCKED` Task 列舉。既有 V1 兩態與 WS1／WS2 不能延伸成 V2 觀測協議。

| Task | 現有支援 | 首版處理 | 阻擋條件 |
| --- | --- | --- | --- |
| `PENDING` | V2 Task／GET 與 DDL；v0.2 初排能力 | 已選、適用且無有效人工鎖才建立可變候選。有鎖則固定原指派。未選項目保留原決策與證據。 | 選擇或適用性不明，應有的版本、候選事實或鎖證據缺失，Task 顯示待排但存在進行中 attempt。 |
| `QUEUED` | V2 Task 與 Execution，欄位含 QUEUED_AT；操作目前只有合成 UI | `POLICY_UNRESOLVED`，首版拒絕有關 Task 的重排請求。進入待做或固定兩種行為需要核定。 | 缺到站承諾、撤隊權限及排入後的移動政策。 |
| `IN_PROGRESS` | V2 Task，LIVE Execution 可記 Offering 與 STARTED_AT | `ACTUAL`。固定實際站點、開始時間與可信來源給出的預計結束。於重排截點以後持續占用容量，完成預估作後繼時間錨點。 | attempt 缺失或重複、剩餘時間缺失、時點不一致、占用與有效鎖或現行容量衝突。已回報中止時須有已核定的 Task 投影。 |
| `COMPLETED` | V2 Task COMPLETED_AT、Execution ENDED_AT／完成事件；舊 WS2 可能只記完成 | 保留歷史及有來源的實際 START／END。排除候選與未來占用。當前位置依可信位置來源或契約允許的可出發錨點。 | 若 HARD 依賴實際 START 或路線依賴位置且事實不可確認，`DATA_INCOMPLETE`。 |
| `CANCELLED` | V2 Task 列舉；取消／原因入口尚未接通 | 保留終止狀態、來源、原因與生效時點。從新指派移除。 | 若仍有已選 HARD 後繼引用，`POLICY_UNRESOLVED`。有效鎖或尚在執行的 attempt 衝突時阻擋，不能因移除指派而抹除占用。 |
| `SKIPPED` | V2 Task 列舉；略過／原因入口尚未接通 | 保留與取消不同的原因與證據。從新指派移除。 | 同樣保留 HARD 依賴阻擋，兩種狀態是否可成為正式例外須各別核定。 |

人工鎖必須回指同場次基準 run 和精確的 Task occurrence／基準指派。固定 Offering、站點與起訖，不隨候選 ID 重建而失效。解鎖由可信來源提供新版本及生效證據；Solver 不能解鎖。仍有效的鎖已超過預定開始或和已執行事實不一致時回衝突。可證明相同服務只計一次占用，不能以覆蓋或混用兩段時間化解矛盾。已完成時若有一致的鎖證據，保留作歷史；有衝突仍顯式回報。

[共用列舉](../contracts/v2-enums.json) · [DDL 約束](../phase-02b/production/V2000_003_checks.sql) · [執行欄位與 V2.1 預留設計](../phase-02a/02-v2-schema-and-erd.md) · [V2.0 DDL 排除項](../phase-02b/05-final-sql-review.md)

## 觀測來源盤點

「已有可信來源」須註明資料範圍與用途。第四階段固定合成情境和 F4C 的受控測試讀取有可追溯證據；正式動態資料入口仍缺可信授權及完整性證明。欄位、真實歷史操作、合成 fixture 三者各自只能支援其證據範圍。

| 事實 | 分級與現有支援 | 動態可信來源缺口／拒絕條件 |
| --- | --- | --- |
| 報到 | **有結構、缺入口**。HC_VISIT 有 CHECKED_IN_AT／RELEASE_AT，HC_VISIT_EVENT 有 ARRIVED。排程 Reader 可按 scope 讀 ARRIVED，合成 Oracle 與純離線可驗證，正式 V2 check-in API 未實作。 | 指定報到身分、事件時點及來源範圍；確認是否可出發。WS1 確認碼不是 V2 報到證據。 |
| 延遲到場 | **缺少可信來源**。可透過既有 RELEASE_AT 表達下界，但未見延遲事件、修訂入口或權責；05B 只能新增合成情境。 | 需有延遲原因、發生／生效時間、修訂版本、可信最早可出發時間與位置。未知時不以舊基準抵用。 |
| 目前位置與觀測時間 | **有結構、缺入口**。LOCATION_OBSERVED 有 OCCURRED_AT、LOCATION_ID、來源欄位；Reader 已有唯讀投影，初排使用受控合成位置。 | 最新有效位置的認定、來源優先序、失效期限與撤銷。報到時間不能自行推導位置。 |
| 檢查實際開始／完成／中止 | **有結構、缺動態入口**。HC_EXECUTION 提供站點、attempt、STARTED_AT、ENDED_AT，HC_EXEC_EVENT 有 STARTED／TASK_COMPLETED／ABORTED。V2 報表只讀 Visit／Task，未提供 Execution GET 或相應命令。**既有可追溯歷史來源**限 V1 WS2 的完成與紀錄。 | WS2 無法提供完整 V2 實際開始、執行站點或中止後 Task 狀態。需核定 每次 attempt 與事件時間的對應方式。 |
| 執行中剩餘服務時間 | **完全缺少來源**。Offering 的服務時長與 STARTED_AT 各有欄位，兩者相加無法證明仍需多少時間。 | 需明確預計結束或剩餘秒數、觀測時點、估計方法、來源角色、有效期與撤銷。缺件回 DATA_INCOMPLETE。 |
| 站點容量變動 | **有結構、缺即時來源**。HC_CAL_REV、HC_CP_WINDOW、HC_OFFER_WINDOW 與 HC_SESSION.ACTIVE_CAL_REV 支援版本及區段。排程 Reader 有讀取；F4C 合成環境曾驗證容量和版次變動。 | 需核定發布修訂的授權者、生效窗、保留期限與進行中占用衝突政策。靜態目錄和過期視圖無法授權新容量。 |
| 人工鎖定及解鎖 | **有預留設計、缺可用來源**。HC_PLAN_TASK.LOCK_KIND 只在設計稿；V2.0 DDL 無相關表與 active plan 欄位，第四階段初始化 locks 為空。 | 需核定角色、原指派、起訖、有效區間、事件版本、修改與撤銷記錄。 |
| 取消／略過 | **有結構、缺可用事件入口**。Task DDL 含列舉；未見可信的取消／略過命令與原因來源。Execution 的 ABORTED 與 ASSIGNMENT_REMOVED 事件各有其他用途。 | 需核定取消或略過的責任人、原因、發生／生效時點、允許轉態及 HARD 例外。 |
| 進食與 T11 | **有結構、缺正式事件入口，僅有合成求解證據**。HC_VISIT_EVENT 列 FOOD_INTAKE／FASTING_STARTED／FASTING_REPORTED，現行排程 Reader 未讀取這三類；03C 合成 FOOD_INTAKE 可驗算。**已有可信規則規格**為 T11 SOFT 優先的適用類別。 | 權重、進食事實的輸入、認證與遲報／撤銷、正式適用方式待核定。領餐、未知事件和缺值不可推成進食或臨床禁忌。 |
| 動線與基準計畫 | **部分結構與合成來源**。TRAVEL_TIME 可存 EDGE／HINT，現行來源清單有 HINT；第四階段有可信合成用的情境與結果，結果僅記憶體且 NOT_PUBLISHED。 | 需有向 EDGE、mobility 及核定取值；缺正式核准計畫讀取與持久版本來源。不得推反向、同地點零秒或從 HINT 取估算秒數作正式事實。 |

必要事件至少可追到 source ref、發生與記錄時點、實際承載的作用範圍、revision、效期及撤銷；不能證明完整性時拒絕。預計結束可能在未來，其觀測時點仍須屬於本快照。已生效且後續仍有效的動態資料先在合成可重播情境驗收。正式來源維持 ACCESS_DENIED。

[Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Visit/Task 唯讀 Service](../../../backend/src/main/java/com/healthcheckassistant/v2/visit/VisitReadService.java) · [V2 端點實作狀態](../../../frontend/src/api/v2/plannedEndpoints.ts) · [V1 WS1](../../../backend/src/main/java/com/healthcheckassistant/ws1/Ws1Service.java) · [V1 WS2](../../../backend/src/main/java/com/healthcheckassistant/ws2/Ws2Repository.java) · [F4C 結案](../phase-02f/24_phase02f4c_oracle_closeout.md) · [T11 來源](../phase-02c/01-source-manifest.md) · [正式來源缺口](scheduler_v02_formal_source_gap_audit.md)
