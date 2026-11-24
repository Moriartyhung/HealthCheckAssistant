# Stage 06D-5C-1｜Oracle 測試庫唯讀預檢

**驗收狀態 `STAGE_06D5C1_BLOCKED`**

2026-11-24（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`，起始 HEAD `165607a9ec4aed3377a9e0bf773ace60979a6fd9`。祖先檢查通過，起始工作樹乾淨。 [06D-5C 盤點](v2_1_stage06d5c_execution_oracle_verification.md)

## 本次連線及範圍

本輪已核准以 `scheduler-oracle-test` 及既有 `HC_SCHED_TEST_RO` 預檢 `HEALTH_CHECK_TEST` 的四個指定物件。使用 5B Reader 原有測試端點與帳號，憑證由使用者在本機以 `Read-Host -AsSecureString` 輸入。探測程序只啟用測試 Profile，登入 Oracle JDBC 後核對本機 `ORCL` 資料庫、容器及服務。實際 `SESSION_USER` 和 `CURRENT_SCHEMA` 皆為 `HC_SCHED_TEST_RO`，無 DBA 或 proxy 身分。所有目標物件以 `HEALTH_CHECK_TEST` 限定名稱。沿用 Reader 的 `SET TRANSACTION READ ONLY` 設定，工作階段結束時 rollback 成功。 [既有測試登入檢查](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingLiveIT.java) · [憑證程序](../phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md)

## 實機結果

| 白名單物件 | Reader 的 `ALL_OBJECTS` 可見性 | 可見的生效物件 `READ/SELECT` | 零列 JDBC 欄位／型別 | Oracle 錯誤碼 |
| --- | --- | --- | --- | --- |
| `HC_EXECUTION` | 無列 | 無列 | 未執行，無欄位中繼資料 | 無，未探測 |
| `HC_EXEC_EVENT` | 無列 | 無列 | 未執行，無欄位中繼資料 | 無，未探測 |
| `HC_SCHED_EXEC_RO` | 無列 | 無列 | 未執行，無欄位中繼資料 | 無，未探測 |
| `HC_SCHED_EXEC_EVENT_RO` | 無列 | 無列 | 未執行，無欄位中繼資料 | 無，未探測 |

Reader 實機完成四個物件的資料字典判定，四個均阻塞。自 `ALL_TAB_PRIVS` 核對直接授權、PUBLIC 及當前生效角色；指定物件未見可用物件讀權。因四者皆未同時滿足可見及有讀權的前置條件，依本輪授權停止後續零列查詢。實際未取得 `ORA-00942` 或其他 Oracle 錯誤。Reader 視角的零列結果無法區分物件不存在與物件因讀權而不可見。兩個 view 的實際部署須由 DBA 從測試 owner 可見範圍核對。

## Reader 相容性與合成資料

5B 的 SQL 目標為 `HC_SCHED_EXEC_RO` 和 `HC_SCHED_EXEC_EVENT_RO`，名稱直接取自 Repository。Event view 契約包含 `BOUND_EXECUTION_ID` 及供 Session／Ruleset／Visit 範圍綁定的欄位。基表的 DDL 預期包含整數 ID／attempt／列版及 `TIMESTAMP(6) WITH TIME ZONE` 事件時間。兩個 view 的 SQL 解析及 JDBC 實際欄位相容性仍未驗證。既有合成部署清冊對兩張基表的預期均為零列。本輪只核對清冊，沒有確認即時筆數、讀取任何 Execution／Event 資料列或使用 mock。 [5B Reader SQL](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [候選 view 規格](v2_1_stage06d5a_wiring_gap_review.md) · [既有合成清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)

## 實際命令、SQL 與數量

使用既有 Oracle JDBC 驅動，探測程式置於 Git 忽略的 `backend/target/stage06d5c1/`。先以 `javac -d <該目錄> <該目錄>/Precheck.java` 編譯，再開啟本機 PowerShell 執行 `Run-Precheck.ps1`。腳本以 `java.exe --class-path <本機 Maven 快取的 ojdbc11-23.7.0.25.01.jar> Precheck.java` 執行探測，結束時移除程序內的密碼設定。輸出限身分通過標記、物件可見性、讀權及結果，無憑證與個資。

- JDBC 執行 `SET TRANSACTION READ ONLY`，以 `SYS_CONTEXT` 驗證身分與環境，最後呼叫 JDBC `rollback()`。
- 對每個固定白名單名稱，以 bind 查 `ALL_OBJECTS`（`OWNER='HEALTH_CHECK_TEST'`，限定 TABLE／VIEW）及 `ALL_TAB_PRIVS`（`TABLE_SCHEMA='HEALTH_CHECK_TEST'`，限定 READ／SELECT 及當前 Reader、PUBLIC 或 `SESSION_ROLES`）。
- 身分及唯讀交易 1 組完成。四個物件的可見性和授權預檢 4 組完成，物件放行 0、阻塞 4。零列查詢 0 次，JDBC 欄位型別驗證 0 次，Oracle SQL 錯誤 0 次。

## DBA 下一步

1. 在 `HEALTH_CHECK_TEST` 核對基表、兩個候選 view 的實際存在性、狀態、欄位及對 `HC_SCHED_TEST_RO` 的有效權限，並回報四個物件。維持現行正式 Schema 隔離。
2. 若 view 未部署或讀權不符，由 DBA 另案核定測試 owner 的兩個窄投影及最小物件 `READ`，避免因應預檢直接擴大基表權限。任何部署或授權變更均須另行核准。核對後可重跑同一唯讀預檢。

本輪未修改 Oracle、Schema、權限或資料，未使用正式 Oracle 或啟用 Solver。Stage 06B 與 06D-2 維持 `BLOCKED`，停止於 06D-5C-1。
