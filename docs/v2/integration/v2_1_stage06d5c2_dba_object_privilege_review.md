# Stage 06D-5C-2｜DBA 測試物件部署與權限核查

**`STAGE_06D5C2_BLOCKED_PENDING_DBA`**

2026-11-24（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`，起始 HEAD `e04c4bfec2bd19f9d28dda2de2b6e8ba5a91b4e4`。祖先檢查通過，起始工作樹乾淨。06D-5C-1 維持 `STAGE_06D5C1_BLOCKED`，Stage 06D-2 及 06B 維持 `STAGE_06D2_BLOCKED`、`STAGE_06B_BLOCKED`。 [5C-1 實機紀錄](v2_1_stage06d5c1_oracle_readiness.md) · [06D-2D 狀態](v2_1_stage06d2d_cross_schema_isolation.md)

## 查核身分與證據範圍

本輪只使用本機 Git 和版本庫文件。尚未取得本輪 `HEALTH_CHECK_TEST` Owner 或 DBA 管道的明確管理員查核授權，因此沒有使用資料庫身分、建立 Oracle 連線或執行 SQL。前輪授權限 `HC_SCHED_TEST_RO`，其測試工作階段對四個名稱均未查到可見 TABLE／VIEW 或有效物件 `READ/SELECT`，因而沒有執行零列探測，也沒有收到 `ORA-00942`。這項證據限於前輪 Reader 的可見範圍。 [5C-1 實機紀錄](v2_1_stage06d5c1_oracle_readiness.md)

## 四個指定物件

| 預期的 `HEALTH_CHECK_TEST` 物件／類型 | 部署文件 | Reader 讀權證據 | 本輪結論 |
| --- | --- | --- | --- |
| `HC_EXECUTION`／TABLE | 測試 V2.0 DDL 定義 17 欄，測試基線部署與驗證腳本納入此表。 | 原 14 表授權清單未列入。5C-1 的 Reader 視角無物件或讀權列。 | 實際 owner、部署版本、類型、狀態、有效讀權未驗證。 |
| `HC_EXEC_EVENT`／TABLE | 測試 V2.0 DDL 定義 13 欄，測試基線部署與驗證腳本納入此表。 | 原 14 表授權清單未列入。5C-1 無物件或讀權列。 | 實際 owner、部署版本、類型、狀態、有效讀權未驗證。 |
| `HC_SCHED_EXEC_RO`／VIEW | 名稱取自 5B Repository。5A 有候選唯讀定義，版本庫 `.sql` 未找到相符的部署定義。 | 原 14 表授權清單未列入。5C-1 無物件或讀權列。 | 實際部署、有效性、相依與讀權未驗證。 |
| `HC_SCHED_EXEC_EVENT_RO`／VIEW | 名稱取自 5B Repository。5A 有候選唯讀定義及 `BOUND_EXECUTION_ID`，版本庫 `.sql` 未找到相符的部署定義。 | 原 14 表授權清單未列入。5C-1 無物件或讀權列。 | 實際部署、有效性、相依與讀權未驗證。 |

[測試 DDL](../phase-02b/health-check-test/V2000_001_tables.sql) · [測試基線部署階段](../phase-02b/health-check-test/scheduler-readiness/README.md) · [Reader 14 表授權腳本](../phase-02b/health-check-test/scheduler-readiness/03_grant_reader.sql) · [5B 查詢](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

## 欄位與候選 view 相依

下列為版本庫預期。DBA 需逐欄回報 `COLUMN_NAME`、`DATA_TYPE`、`DATA_PRECISION`、`DATA_SCALE`、字元長度、`NULLABLE` 及欄位順序，並比較實際 view 定義與下列契約。基表約束用測試 V2.0 DDL 與已核准部署清冊對照。

| 來源 | 預期欄位型別／可空性重點 | 相依與相容性 |
| --- | --- | --- |
| `HC_EXECUTION` | `EXECUTION_ID/TASK_ID/VISIT_ID/SESSION_ID/RULESET_ID/EXAM_DEF_ID/ROW_VERSION` 為 `NUMBER(19,0)` 必填，`OFFERING_ID` 同型別可空。`ATTEMPT_NO` 為 `NUMBER(10,0)` 必填。`STATUS/SOURCE_KIND` 為 `VARCHAR2(24 CHAR)` 必填。`QUEUED_AT/STARTED_AT/ENDED_AT` 為 `TIMESTAMP(6) WITH TIME ZONE` 可空。 | `PK_EX`、`U_EX_01(TASK_ID, ATTEMPT_NO)`、Task／Offering 關聯需與測試 DDL 對帳。 |
| `HC_EXEC_EVENT` | `EVENT_ID/TASK_ID` 為 `NUMBER(19,0)` 必填，`EXECUTION_ID` 同型別可空。`OCCURRED_AT` 可空，`RECORDED_AT` 必填，均為 `TIMESTAMP(6) WITH TIME ZONE`。`EVENT_TYPE/SOURCE_KIND` 為 `VARCHAR2(24 CHAR)` 必填，`PAYLOAD_HASH` 為 `VARCHAR2(64 BYTE)` 必填。 | `PK_EE`、`F_EE_02(EXECUTION_ID, TASK_ID)` 保持精確事件歸屬。基表無 `BOUND_EXECUTION_ID`。 |
| `HC_SCHED_EXEC_RO` | 投影上列 Execution 契約欄位，排除管理欄位。View 實際 metadata 及型別待驗證。 | 同 owner 的 `HC_EXECUTION` 內聯結 `HC_VISIT_EXAM`，聯結 Task、Visit、Session、Ruleset、Exam，候選定義為 `WITH READ ONLY`。 |
| `HC_SCHED_EXEC_EVENT_RO` | 投影 Event 契約欄位，以 Task 加入必需的 `SESSION_ID/RULESET_ID/VISIT_ID`，並提供可空的 `BOUND_EXECUTION_ID`。排除 `ACTOR_REF/REQUEST_KEY/DETAIL_JSON`。 | 同 owner 的 `HC_EXEC_EVENT` 內聯結 `HC_VISIT_EXAM`，以 Execution／Task 左聯結 `HC_SCHED_EXEC_RO`。缺對應 attempt 時保留空值及既有缺件診斷。候選定義為 `WITH READ ONLY`。 |

5B 在兩個 view 上再聯結原有 `HC_VISIT`，依授權 Session、Ruleset、Visit 讀取，並回查 Task、occurrence 與 attempt。View 的欄位裁剪與 Java 參數範圍同時保留。資料庫列級授權若有額外要求，由 DBA 與治理另行核定。 [完整候選 view 定義](v2_1_stage06d5a_wiring_gap_review.md#候選-ddl權限與風險控制) · [測試鍵](../phase-02b/health-check-test/V2000_002_keys.sql) · [測試外鍵](../phase-02b/health-check-test/V2000_004_foreign_keys.sql)

## DBA 待查矩陣與最小處置

1. **同 owner 存在性與版本。** 具核准的測試 Owner 可用 `USER_OBJECTS/USER_TAB_COLUMNS/USER_DEPENDENCIES/USER_VIEWS`。受核准的 DBA 可用對應 `DBA_*` 字典，限定 owner 及四個名稱，取得 `OBJECT_NAME/OBJECT_TYPE/OWNER/STATUS`。物件 metadata 與實際部署紀錄、V2.0 允許的結構，以及 5A 候選版逐一比對。若需辨識其他測試 owner，先由 DBA 提供核准測試 owner 白名單，只針對相同四個名稱查核。正式 owner 排除，不做跨 Schema 資料探測。
2. **有效讀權。** 先從管理員可見的權限字典核對四個物件的直接 `READ/SELECT`、`PUBLIC`、角色／巢狀角色及角色實際可用性，並確認有無可跨物件的系統權限及會話限制。另行核准的同身分 Reader 會話再以 `SESSION_ROLES/SESSION_PRIVS` 核對實際啟用狀態。帳號無直接 grant 時仍須檢查其他有效來源。若查到角色、PUBLIC 或過廣系統權限，回報實際來源與範圍，由 DBA 判斷是否符合測試隔離。
3. **View 有效性。** 如已部署，讀取定義、相依與有效狀態，核對是否唯讀及是否與 5A 投影相符。兩個候選皆使用同 owner 基表，檢查 owner 自有權限與依賴即可。若實際定義依賴其他 owner，確認定義者的直接基表權限與是否有轉授要求，並另行審核任何不在核准範圍的依賴。

| DBA 證據 | 歸類及最小修復候選 |
| --- | --- |
| 核准的 DBA／Owner 字典在目標位置確認無物件 | 標記尚未部署。基表欠缺時先核對該測試 schema 的 V2.0 基線部署。基表齊備而 view 欠缺時，僅提案按 5A 順序部署兩個 view。 |
| 目標物件存在且結構相符，Reader 無任何有效讀權 | 標記權限缺口。5B 的最小運行權限是兩個 view 各自對測試 Reader 的物件 `READ`，保留現有 14 表清單。基表確認可由 DBA 回報，5B 執行不需要新增基表權限。 |
| 四個名稱只在另一個已核准測試 owner 查到 | 標記 owner 不符。由 DBA 核對部署紀錄與既有測試端點，再決定是否需要補足目標 owner 的部署。 |
| 同類物件名稱不同、同名類型不符、view INVALID 或投影有差異 | 標記契約／部署差異，保存預期與實際的欄位及相依。優先審查測試 owner 的最窄相容投影。 |

目前缺少的是 **本輪管理員查核授權及部署／讀權證據**。需補部署或新增哪項 grant 仍無法判定。上表均為修復候選，部署與權限調整須另案核准。

## 下一階段實機驗收進入條件

- 取得本輪測試 Owner／DBA 的明確查核核准，完成四物件逐項結論，並確認測試端點。若需修復，另行核准並完成後再驗收。
- 另行核准以 `HC_SCHED_TEST_RO`／`scheduler-oracle-test` 對兩個 view 做零列 JDBC 型別、可空性及 5B 查詢驗證，並保留唯讀交易與隔離證據。5C-1 原有四物件放行條件維持。若後續採用 DBA 核對基表、Reader 只驗兩個 view 的最小權限拆分，須先由使用者核定調整驗收範圍。
- 如需非零列端對端驗證，使用另行核准的合成 Session／Visit 批次。既有清冊對 Execution 和 Event 的預期各為零列，故需另有可證實的合成來源與版本／撤銷證據。正式求解與發布仍未開放。 [合成部署清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json) · [5C 阻塞報告](v2_1_stage06d5c_execution_oracle_verification.md)

本輪只核查版本庫資料，未調整資料庫任何內容。停止於 06D-5C-2，等待具權限的測試管理者查核。
