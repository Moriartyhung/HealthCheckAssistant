# Stage 06D-2C｜Oracle 合成資料快照實機整合

2026-11-22（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `cb9c1cd8c9de8b771d07a40d8d44c6b3b369696b`，祖先檢查成功，工作樹乾淨。06D-2B 已通過其核准範圍。正式環境維持 `STAGE_06B_BLOCKED`。 [06D-2B](v2_1_stage06d2b_reader_live_verification.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 本輪授權

使用者另行明確核准 06D-2C，限既有 `HC_SCHED_TEST_RO`、`scheduler-oracle-test`、`HEALTH_CHECK_TEST` 的既有合成批次，使用唯讀 JDBC 交易及所需 SELECT。核准排除跨 Schema 探測、正式環境及寫入。使用者透過本機 `Read-Host -AsSecureString` 提供現有憑證，執行程序結束時清除程序內設定。

## JDBC、快照接點與診斷

**本輪實機缺件診斷驗收通過。** 三個合成範圍的實際 JDBC 讀取均符合既有證據，且 06D-1 拒絕不完整的來源。未產生可送解的 JDBC 快照。

實機入口 `OracleSchedulingSnapshotEvidenceIT` 重用 Reader 與 06D-2B 的投影檢查。資料物件一律限定測試 Schema，使用固定批次清冊限制讀取場次與合成受檢者範圍。清冊提供預期版本、投影摘要與測試授權範圍。其預期資料沒有寫回 Reader 結果、填入缺件欄位或用來核定來源。 [測試入口](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingSnapshotEvidenceIT.java) · [清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)

| 流程 | 核對及結果 |
| --- | --- |
| 測試 Reader 與 JDBC | 實際登入與工作階段核對通過。資料字典確認預期 14 表 READ，12 組零列欄位投影共用同一唯讀 JDBC 連線並 rollback。非空庫三個範圍各 12 組，共 36 組投影與清冊相符。 |
| Session／Visit／Task | 關聯、occurrence、數值 ID 的字串轉換、alias、時區與時間精度依三個合成範圍的既有投影清冊核對。實際批次的 ID 數值範圍以清冊為準。 |
| 規則、日曆與資源 | 同場次／Ruleset／active Calendar、Checkpoint、Offering、容量窗、ALLOW／BLOCK，以及具方向的 EDGE 依既有摘要核對；以實際 JDBC 時間值檢查半開界線。 |
| 實際資料接入 06D-1 | 以 JDBC 場次與 Ruleset ID 綁定測試 scope，將 JDBC 取得的 Ruleset／Calendar 版本、來源 ref 與摘要帶進既有 `OfflineEvidenceSnapshotValidator.integrate`。證據標示 `UNAPPROVED`，缺少的其他來源及快照 Hash 保持空缺。 |
| 八類證據、11 項向量及 Stage 05 | 三個範圍皆回 `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`，`javaValidation=NOT_RUN`。缺完整證據時於組裝前停止；測試以拒絕式 transport 確認未呼叫 Stage 05。 |
| 版本及授權 | Reader 對目前日曆不符的預期舊版回 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`，跨場次 scope 回 `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE`。實際讀取前通過 scope，讀取後由測試 resolver 模擬撤銷，回 `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`。 |

匯入批次屬 `SYNTHETIC`。證據預檢未放行時沒有 wire 快照、Hash 回執或指派，回應維持 `NOT_PUBLISHED`。正式模式回 `ACCESS_DENIED`。本輪未將實機拒絕的 JDBC 輸出替換為另一份合成快照後宣稱求解成功。 [06D-1](v2_1_stage06d1_offline_snapshot_integration.md)

## 八類來源覆蓋

「有欄位」表示 JDBC 返回相應事實，完整來源仍須有適用範圍、核定與撤銷等證據。本輪可供完整動態快照的可信證據為 **0／8 類**。測試入口的 scope 是受控合成授權。

| 來源 | 實機資料及缺口 |
| --- | --- |
| 場次及受檢者授權 | JDBC Reader 帳號、合成 scope 與 alias 實測。正式 principal、核定與撤銷來源缺。 |
| 需求及選做 | 有 Task occurrence、required 與狀態；缺個人需求及選做的獨立核定。 |
| 報到、位置及現場觀測 | 有 ARRIVED／LOCATION_OBSERVED；缺跨來源確認、觀測效期和撤銷鏈。 |
| Execution 與固定占用 | Task 有完成時間；現有 Reader 不查 Execution／Execution Event，缺 attempt、實際起訖及預計結束來源。 |
| 站點容量及營運時窗 | 有 active 日曆、容量及服務時窗；缺動態資料範圍的完整性與獨立核定。 |
| 動線及先後規則 | 有 Ruleset、EDGE、規則事實；缺正式動線覆蓋與核定的逐 occurrence 規則展開。 |
| 正式政策 | Ruleset 含部分到場政策；缺正式動態政策版及核定。 |
| 基準與人工鎖 | 缺權威基準、鎖版本及空鎖集完整性；沒有從查無鎖資料推定鎖集為空。 |

## 11 項 Revision Vector 覆蓋

JDBC 可核對 **3／11 個分項**的直接 Oracle 版次來源（session、ruleset、calendar）；其中 Ruleset 和 Calendar 以未核定證據送入驗證器。場次識別與 Ruleset ID 用來綁定 scope。**0／11 個分項具有本次能放行動態快照的完整證據，整組依賴驗證未放行。**

| 分項 | 本輪證據 |
| --- | --- |
| `baseline` | 缺；預檢第一個缺件。 |
| `session` | JDBC 場次 `ROW_VERSION`、`STATE_REV`。 |
| `ruleset` | JDBC `ROW_VERSION`、來源 ref 與摘要；證據為 `UNAPPROVED`。 |
| `calendar` | JDBC `ACTIVE_CAL_REV`、日曆 row version、來源 ref 與摘要；證據為 `UNAPPROVED`。 |
| `demands` | 有 Task 資料，缺需求及選做集合版。 |
| `executions` | 無權威 Execution／估計集合版。 |
| `observations` | 有現場事件，缺觀測整體版本與撤銷證據。 |
| `locks` | 缺鎖或可證明完整的空集合。 |
| `travel` | 有向 EDGE 可核對，缺獨立圖版本。 |
| `policy` | 缺政策集合版。 |
| `scope` | 測試 grant 有固定 scope 版；正式 scope 與跨來源撤銷未驗證。 |

本輪用舊日曆查詢預期版與目前值錯配、以及在實際 JDBC 讀取前後替換測試授權，驗證拒絕機制。沒有啟動 writer 或變更 Oracle 版本；真實查詢期間的併發提交與跨系統原子視圖仍未驗證。

## 命令與回歸

```powershell
& $mvn -o -f backend/pom.xml test-compile
& $mvn -o -f backend/pom.xml '-Dtest=OracleSchedulingSnapshotEvidenceIT' '-Dscheduler.oracle.snapshotEvidence=true' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=DynamicReplanIntegrationTest,OfflineEvidenceSnapshotValidatorTest,OfflineOracleSnapshotIntegrationTest,Stage05fDynamicBenchmarkTest' '-Dscheduler.dynamic.benchmark=true' test
& $py -B -m unittest discover -s scheduler-offline
```

| 測試 | 通過 | 失敗／錯誤 | 跳過 |
| --- | ---: | ---: | ---: |
| Oracle 實機整合（1 項涵蓋三個合成範圍） | 1 | 0／0 | 0 |
| Java 06C-2、06D-1 與 Stage 05 定向回歸 | 124 | 0／0 | 0 |
| Python Solver／Validator 離線回歸 | 10 | 0／0 | 0 |

`test-compile` 成功。實機與 Java 回歸均為 Maven `BUILD SUCCESS`。Stage 05 的 12 個 5／20／50 人與四策略情境均為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。

回歸使用既有固定 Python、prototype 及子程序 stub 設定。完整重現的 `$javaArgs` 定義見 [06D-1 實際命令](v2_1_stage06d1_offline_snapshot_integration.md#實際執行的回歸)。實機與離線證據各自記錄。

## 06D-2 的剩餘阻塞

- 本輪未執行跨 Schema 實機探測。使用資料字典核對測試 Reader 的權限範圍，尚未重驗越界查詢是否遭 Oracle 拒絕。
- 實際 JDBC 已接到 06D-1 來源預檢，缺可信來源的拒絕可作本輪診斷成果。若要形成可送 Stage 05 的實機資料快照，仍須補齊各來源核定、完整性、效期及版本依賴。
- 06D-2 整體狀態保留 `STAGE_06D2_BLOCKED`；06B 保留 `STAGE_06B_BLOCKED`。停在 06D-2C，等待人工審核。
