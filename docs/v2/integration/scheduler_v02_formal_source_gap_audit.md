# v0.2 正式排程資料來源缺件盤點

盤點基準為 `07c448c684677715f429c9feab85cc5d298f81c7`。證據限於版本庫內的 DDL、Migration、程式、既有驗收紀錄與設計。本輪未連線 Oracle。部署版本、資料筆數與覆蓋率、實際狀態、執行帳號與權限均未驗證。下表的「存在」指有欄位或程式能力，正式核定欄指本輪可取得的證據。既有 Preparation Report HTTP 200 僅涵蓋當時的查詢驗收。

## 依據

- V1 [Schema](../../../database/health_check_schema.sql) 和後端 `PatientManagementRepository`、`PatientRepository`、`Ws1Repository`、`Ws2Repository`。
- V2 [正式版 DDL](../phase-02b/production/V2000_001_tables.sql)、[鍵](../phase-02b/production/V2000_002_keys.sql)、[檢核](../phase-02b/production/V2000_003_checks.sql)、[外鍵](../phase-02b/production/V2000_004_foreign_keys.sql)及 [來源清單](../phase-02c/01-source-manifest.md)。02B 有正式與測試腳本，02C 項目為匯入資料來源，部署與核定須各自驗證。
- [正式資料前置缺口](24_formal_data_flow_prerequisites.md)、[v0.2 契約](28_scheduler_unified_contract_proposal.md)、[實作交接](30_scheduler_v02_implementation_handoff.md)、[離線投影](scheduler_v02_offline_snapshot_projection.md)與 [F4-C 匯入說明](../phase-02f/22_patient_demand_import_implementation.md)。

## 資料對照

| 關係 | 是否存在 | 表、欄位或程式 | 完整度 | 正式核定證據 | 缺件 | 建議提供模組 |
| --- | --- | --- | --- | --- | --- | --- |
| Patient → subjectRef | 病人主檔存在，正式 alias 未接通 | V1 `PATIENT.PATIENT_ID`；`HC_VISIT.PATIENT_ID`；F3 `V2VisitScopeConfiguration`、`LocalVisitScopeResolver` | 可關聯病人。排程 alias、正式 principal 與授權來源缺少 | 本機合成授權已驗證；正式核定未驗證 | 正式身分綁定、alias 範圍與生命週期、授權撤銷。求解輸入只帶不透明 alias，避免暴露病歷號和姓名 | 正式身分與場次授權服務，Java 在匯出前驗證 |
| Session → Visit | 有 DDL 與唯讀查詢 | `HC_SESSION.SESSION_ID/RULESET_ID/STATUS/MODE/STARTS_AT/ENDS_AT/TIMEZONE_REGION/ACTIVE_CAL_REV/STATE_REV/ROW_VERSION`；`HC_VISIT.SESSION_ID/RULESET_ID/PATIENT_ID/STATUS/FLOW_MODE/ROW_VERSION`；`SessionRepository`、`VisitReadRepository` | 可作父資源關聯。場次時間、日曆與個別 Visit readiness 須檢查 | 正式可排場次及 Visit 未驗證 | 正式場次適格政策、資料涵蓋率與一個 run 每個 subjectRef 至多一個 Visit 的檢查 | 場次與 Visit 一致性讀模型 |
| Visit → Task | 有 DDL 與唯讀查詢 | `HC_VISIT_EXAM.TASK_ID/VISIT_ID/RULESET_ID/EXAM_DEF_ID/OCCURRENCE_NO/VARIANT_CODE/REQUIRED/STATUS/SOURCE_KIND/ROW_VERSION`；`VisitReadRepository`；`HC_EXECUTION`、`HC_EXEC_EVENT` 提供執行資料結構 | 可保留既有 Task ID 與 occurrence。已開始、鎖定或完成的排程投影尚未接通 | 正式建檔與狀態覆蓋率未驗證 | 初排的 PENDING 資格、實際執行與鎖定一致性、版本來源；非支援狀態拒絕 | Visit／Task 讀模型與執行狀態投影 |
| 個人需求 → Exam／Task occurrence | 離線匯入存在，正式提供者未接通 | `PatientDemandImporter`、`CatalogDemandSource`、`CatalogRegistrationPlanner`；`HC_EXAM_DEF`；V1 `PATIENT_EXAM(PATIENT_ID,EXAM_ID)`、`HC_LEGACY_EXAM_MAP`、`HC_LEGACY_PE_MAP` | F4-C JSON＋CSV 可供純 RegistrationPlan；V1 分派、完成紀錄與遷移對照只可做歷史追溯 | 個人需求來源尚待核定 | 批次版本與有效期，主檔對應，逐 occurrence 的穩定 Task ID 及需求列的可追溯關聯。不可從歷史或 28 類定義補需求 | 核定需求 Registry、登記讀模型，後續由正式登記服務保留來源 |
| Station → Offering → Capacity Window | 有 DDL | `HC_CHECKPOINT.CHECKPOINT_ID/LOCATION_ID`；`HC_OFFERING.OFFERING_ID/CHECKPOINT_ID/EXAM_DEF_ID/DURATION_SEC/RESOURCE_DEMAND`；`HC_CP_WINDOW.CHECKPOINT_ID/OPENS_AT/CLOSES_AT/CAPACITY`；`DefinitionRepository` | 位置可空；來源清單有 43 個估計時長且 `RESOURCE_DEMAND` 為空。站點容量可表示，獨立 Offering 容量上限不能從站點容量反推 | 估計和正式採用數值的核定未驗證 | 維護位置、服務秒數、需求單位、容量覆蓋區段；如需獨立 Offering 或共用資源上限，須另有可信來源與支援模型 | 營運資源與服務目錄、日曆容量提供者 |
| Calendar → Effective Window | 有 DDL，須衍生 | `HC_SESSION.ACTIVE_CAL_REV`；`HC_CAL_REV.SESSION_ID/CAL_REV/RULESET_ID/STATUS/CONTENT_HASH`；`HC_CP_WINDOW`、`HC_OFFER_WINDOW.WINDOW_KIND/OPENS_AT/CLOSES_AT` | 可表達已發布修訂與站點窗、Offering ALLOW/BLOCK。有效區間與候選要依 v0.2 規則投影。容量分段另驗，不因容量變化任意切碎有效窗 | 實際啟用修訂與時段覆蓋未驗證 | 場次起迄、同場次同 Ruleset 的 PUBLISHED 修訂、衝突／空窗／區段缺口的顯式判定 | 日曆投影，依 Session、Visit、Task 與 Offering 硬界線求有效半開區間 |
| 有方向 Travel Edge | 有 DDL，提供的草稿資料不足 | `HC_TRAVEL_TIME.RECORD_KIND/FROM_LOCATION_ID/TO_LOCATION_ID/MOBILITY_PROFILE/MIN_SEC/MAX_SEC`；02C 清單四筆 HINT | HINT 與 EDGE 表達不同事實；PET 位置仍缺。未證明首站和所有可相鄰路徑被涵蓋 | 正式路徑與秒數未驗證 | 經核准、具方向和適用移動條件的邊。由核定政策選擇唯一秒值與適用路徑 | 場地動線與移動時間提供者。缺邊拒絕，不自行套用反向、間接路徑或零秒 |
| Ruleset → HARD／SOFT | 有 DDL | `HC_RULESET.STATUS/SOURCE_REF/SOURCE_HASH/APPROVED_AT/APPROVED_BY` 及到場排序政策；`HC_EXAM_RULE.RULE_TYPE/STRENGTH/FROM_EXAM_ID/TO_EXAM_ID/APPLIES_VARIANT/FROM_ANCHOR/TO_ANCHOR/MIN_LAG_SEC/MAX_LAG_SEC/LOCAL_TIME/PENALTY` | 來源含多種規則，但需展開至實際已選 Task occurrence 並判定 v0.2 是否支援。權重不能替代 HARD | 有核定欄位，實際擬採 revision 及規則核定未驗證 | 核定版 Ruleset、例外與 variant 適用條件、每 occurrence 展開方式與 SOFT 權重 | Ruleset compiler。遇不支援規則拒絕並回報來源 |
| FIRST／LAST | 有定義與規則欄位 | `HC_EXAM_DEF.FLOW_ROLE`；`HC_EXAM_RULE` FIRST/LAST；F4-A 登記需求驗證 | 已有角色與 HARD 表達。離線驗收可檢查已展開約束。角色不能建立 Task | 正式流程、觸發條件與例外未核定 | 哪些已選服務需要 FIRST／LAST、缺服務如何阻擋、同類多筆 occurrence 如何排序 | 需求核定服務與 Ruleset compiler，禁止自動補齊 |
| required、selectionDecision、選做佐證 | required 有 DDL，選做佐證停留於離線流程 | `HC_VISIT_EXAM.REQUIRED` 的 Y/N；F4-C 需求列；v0.2 `selectionDecision/selectionEvidenceRef` 與合成 evidence port | required 可嚴格轉布林。沒有正式逐 Task 的選擇、核定版本與撤銷關聯 | 正式選做政策和核定未驗證 | 選擇人、授權、時間、決策綁定與有效期；已選無可信佐證拒絕，未選不排也不得成為 HARD 參照 | 選做決策及佐證 Registry、Java 驗證 port |
| Snapshot revision、來源撤銷 | 局部版本有 DDL；綜合版本與撤銷尚缺 | `HC_SESSION.STATE_REV/ROW_VERSION`；`HC_RULESET.VERSION_CODE/ROW_VERSION/SOURCE_HASH`；`HC_CAL_REV.CAL_REV/CONTENT_HASH/ROW_VERSION`；Visit/Task `ROW_VERSION`；`HC_COMPAT_SCOPE.GENERATION`；`DemandCatalogAccess`、`DemandCatalogRevisionGuard`；`SyntheticSnapshotEvidence` | 有多種版本與離線撤銷檢核，缺正式跨來源一致讀取與完整版本向量。v0.2 三個 Hash 僅提供內容綁定 | 正式版本與撤銷 Registry 未接通 | 授權、需求、選擇、觀測、鎖及政策版本；撤銷後失效，提交前原子比對。不得把 F4-C 不透明 generation 隱式轉整數 | Snapshot revision 與證據提供者，持久化方案待審 |
| 到場觀測與起始位置 | 有 DDL，可信投影待接 | `HC_VISIT.ARRIVAL_SEQ/CHECKED_IN_AT/RELEASE_AT/DUE_AT/MOBILITY_PROFILE`；`HC_VISIT_EVENT.EVENT_TYPE/OCCURRED_AT/LOCATION_ID/ACTOR_REF/PAYLOAD_HASH/SOURCE_REF`，允許 ARRIVED、LOCATION_OBSERVED | 有事件語彙；V1 WS1 `CHECK_CONFIRMATION` 為確認碼流程，不能代替可信起始位置。首站移動須以契約所需的初始觀測為基準 | 觀測來源、操作責任與現場寫入路徑未驗證 | 有效觀測的優先序、同時間事件取捨、位置修正與失效期限；明確區分不適用及缺資料 | 到場觀測讀模型與事件版本提供者 |
| 正式核定、效期與可信來源 | 部分狀態欄位；無端到端核定 | Ruleset 核定欄位、Calendar `PUBLISHED_AT/STATUS`、`HC_MIG_BATCH.SOURCE_DIGEST/SOURCE_SNAPSHOT_REF`；F4-C `DemandCatalogAccess`；`SnapshotProjectionValidator`、`OfflineSnapshotExporter` | Migration 摘要可追溯批次；F4-C 驗檔與離線 port 有 revision、generation 與核定／撤銷概念；Exporter 只接受明確注入的合成證據 | 正式核定者、效期和撤銷的共同持久化機制缺證 | 核定對象、scope、revision/hash、核定人與權限、有效區間、撤銷序號與稽核 | 正式來源 Registry，Java 讀取與驗證。Python 僅求解 |

## 阻擋與控制

| 等級 | 阻擋 | 現況及應採控制 |
| --- | --- | --- |
| P0 | V1／V2 雙寫 | 病人管理直接寫 `PATIENT/PATIENT_EXAM`，WS1 寫 `CHECK_CONFIRMATION`，WS2 更新確認碼與檢查紀錄。DDL 的 `HC_COMPAT_SCOPE` 為病人級 LEGACY/ADAPTER/FROZEN；只看片段狀態欄位不足以阻斷 SQL。V2 已有受控 DRAFT Session 建立，不能據此推定 Visit／Task writer 已安全。開放前必須證明帳號、直寫、批次、旁路與回滾均受 DB 所有權柵欄保護。 |
| P0 | 正式身分及個資範圍 | 目前未配置可信正式授權時拒絕，F3 合成 profile 只供本機；正式求解前必須能綁定 principal、場次、病人及撤權，且 alias 不外洩原始識別。 |
| P0 | 合成證據誤用或過期 Snapshot | v0.2 parser 現只收 SYNTHETIC；APPROVED 或 SYNTHETIC_TEST_ONLY 字串與 Hash 都無法授權。正式管線需有獨立可信證據與一致 Snapshot，求解前後重查。發布前逐來源版本與撤銷要在同一權威交易／鎖邊界確認，避免驗證後變更。 |
| P0 | 過早發布 | 目前離線輸出限 NOT_PUBLISHED，Java ACCEPTED 是技術驗收。庫內未見排程發布路徑；PR／PC／PT 仍是 V2.1 預留設計。正式寫入與發布要經另行核准的版本比較、權限、稽核、回滾與冪等測試。 |
| P1 | 未核定需求與選做自動排入 | 現有離線流程無正式輸入通道，現行風險主要是未來接線時誤用 V1 紀錄、Exam 定義、FIRST/LAST 或 wire 字串。僅投影可追溯的核定 occurrence；選做需有可信證據，缺資料阻擋。未證實此條件時不得求解正式輸入。 |
| P1 | 容量、時長、移動或 Window 缺件 | 欄位與部分草稿存在。目前無證據可使用正式預設。容量或服務需求缺失、估計未核定、方向邊缺口、不可精確轉秒均須明確拒絕；不得由測試資料補值。 |
| P1 | 規則展開、初始觀測與執行狀態未整合 | 多 occurrence、HARD 參照、FIRST/LAST、時窗與方向不能模糊展開。只在 INITIAL_PENDING_ONLY 支援範圍內驗收，超出需拒絕。 |
| P2 | 診斷、重播、營運監測 | 建立只含最小識別的缺件指標、版本指標及合成重播。診斷記錄避免帶入個資與完整 JSON。 |

P0 是正式存取或發布前的安全關卡。P1 會阻擋受影響場次使用正式資料求解。P2 在核心關卡通過後安排。
