# Stage 06D-5D-1｜Oracle 合成資料現況實機查核

**`STAGE_06D5D1_BLOCKED`**

2026-11-24（Asia/Taipei）。工作目錄 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `5e3d0bd99f04e4ab4426e56cd96472771a15d8d7`，祖先檢查通過，起始工作樹乾淨。本輪核准限定測試 Schema 的唯讀查核。Stage 06D-2 與 06B 維持 `BLOCKED`。 [5D 提案](v2_1_stage06d5d_execution_event_live_integration.md) · [5C-5 View 驗收](v2_1_stage06d5c5_test_view_deployment.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 合成識別與基準

查核範圍限原批次 `SYNTH-02F4C-R1` 及候選寫入鍵。唯讀啟動器會以 Owner 查核場次、來源批次摘要及 Legacy map 的合成來源關聯，確認後才輸出經核准範圍的版本與彙總。Reader 查核只從兩個既有 View 取彙總筆數與 Event 的相符／空綁定數，不從基表取得受檢者識別或事件內容。兩個帳號各使用 `scheduler-oracle-test` 對本機 ORCL 的唯讀交易，使用 SID 固定連線設定並核對實際登入身分。 [固定清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json) · [fixture](../phase-02b/health-check-test/synthetic-scheduling/fixture-data.mjs)

| 範圍 | 版本庫基準 |
| --- | --- |
| Batch、Session、Ruleset | `904400980`、MAIN `904400501`、Ruleset `904400101`，Session `OPEN`，列版 7、狀態版 9、有效日曆 2 |
| Visit | `904400601`，`CHECKED_IN`、列版 2、occurrence 1，合成別名 `synthetic-subject-1` |
| Task、Exam、Offering | `904400701` → `904400301` → `904400311`，`COMPLETED`、列版 3，實際完成 08:16。 `904400702` → `904400302` → `904400313`，`PENDING`、列版 0，時窗 08:17–09:45。兩個 Task 均為 occurrence 1 |
| 候選 Execution、Event | Execution `904450101`、`904450102`，Event `904450201`–`904450203`。原清冊兩張基表都預期零列 |

## 本輪實機結果

本輪已獲限定唯讀核准。工作環境沒有 Owner 或 Reader 登入憑證，且截止紀錄時本機終端機未產生任何實機輸出。本輪未建立 Oracle 連線。

| 查核項目 | 實際結果 |
| --- | --- |
| `HC_EXECUTION`、`HC_EXEC_EVENT` 指定 scope 筆數 | 未查，實際筆數未知 |
| `HC_SCHED_EXEC_RO`、`HC_SCHED_EXEC_EVENT_RO` 指定 scope 筆數及 Event 綁定 | 未查。5C-5 的歷史零列型別驗收仍有效 |
| 合成批次摘要、Visit／Task 來源關聯、Session／Task 版本、Offering | 未查，版本庫基準待實機核對 |
| 候選 ID／request key 衝突、已存在的 attempt、有效約束及索引 | 未查，無法確認現行庫內沒有衝突 |

本輪使用版本庫清冊與 DDL 完成離線核對。待兩個既有測試帳號完成安全互動登入，再記錄實際筆數、來源和版本。

## 候選 DML 相依與修正

以版本庫 V2.0 測試 DDL 核對約束。Execution 的複合外鍵須同時命中 Task 的 Task、Visit、Session、Ruleset、Exam 五鍵及 Offering 的 Ruleset、Exam、Offering 三鍵。Event 須命中 Task 及 `(EXECUTION_ID,TASK_ID)`。Scope 應保留於 Session `904400501`、Visit `904400601` 與兩個指定 Task。 [外鍵定義](../phase-02b/health-check-test/V2000_004_foreign_keys.sql)

重複鍵檢查涵蓋 Execution／Event 主鍵、`U_EX_01 (TASK_ID, ATTEMPT_NO)`、`U_EE_01 (REQUEST_KEY,TASK_ID,EVENT_TYPE)`，以及 `X_EX_ACTIVE`／`X_EX_SUCCESS` 對同 Task 的活動及已完成 attempt 限制。Session 的條件更新須從 `OPEN / ROW_VERSION=7 / STATE_REV=9 / ACTIVE_CAL_REV=2` 到列版 8、狀態版 10。FOLLOW Task 須從 `PENDING / ROW_VERSION=0 / OCCURRENCE_NO=1 / COMPLETED_AT IS NULL` 到 `IN_PROGRESS / ROW_VERSION=1`。兩個 UPDATE 都須精確命中一列。 [主鍵與唯一鍵](../phase-02b/health-check-test/V2000_002_keys.sql) · [唯一索引](../phase-02b/health-check-test/V2000_005_indexes.sql) · [5D 候選 SQL](v2_1_stage06d5d_execution_event_live_integration.md)

**寫入核准前須修正 Event INSERT。** `HC_EXEC_EVENT.CREATED_BY` 在測試 DDL 為 `NOT NULL` 且無預設值，5D 提案的欄清單漏列。下一版須補 `CREATED_BY` 並傳入固定合成 actor `SYNTH-06D5D-R1`。建議同時明列 `CREATED_AT`，使用該事件的固定時間以保持資料可重現。未執行任何候選 DML。 [測試表定義](../phase-02b/health-check-test/V2000_001_tables.sql)

## 下一輪寫入的精確前置條件

1. 由資料責任人以建立紀錄確認使用可還原的隔離副本，並驗證 02F4C 原清冊的筆數及摘要。此輪範圍彙總只能判斷指定兩個 Task 與候選鍵。5D 草案另要求副本的兩張 Execution／Event **全表** 均空，此條件待隔離後另行核對。停用對該副本的其他寫入。
2. 實機確認合成批次摘要、兩筆合成 Task 的來源對照、Offering 家族、場次與 Task 的條件版本、兩個基表對應筆數，以及候選主鍵、attempt、事件 request key 和活動／已完成限制無衝突。確認相關約束均啟用且驗證，兩個唯一索引有效，兩個 View 為 `VALID`。有資料或版本差異時重新核定提案。
3. 將修正後的 SQL、兩筆 Execution、三筆 Event、Session 與 FOLLOW Task 各一筆條件更新，以及還原與核對方式一起送獨立人工核准。維持 Owner 寫入與 Reader 唯讀的分工。尚缺獨立估計、觀測效期及來源／撤銷證據時，只能核對關聯與投影，固定占用仍待驗收。 [5B Reader 契約](v2_1_stage06d5b_execution_reader_wiring.md)

離線核對已重建 02F4C 基線，62 筆、22 張有資料的表、28 份摘要與三種 scope 各 12 個 Repository 查詢均通過。本機互動啟動器已編譯，密碼在 Java 終端機遮蔽輸入，不寫入檔案或環境變數。啟動器及其輸出位於 Git 忽略的 `backend/target/stage06d5d1-audit/`。

本輪未執行資料寫入、DDL、GRANT 或 Migration，未連線正式 Schema，也未啟用正式 Solver 或發布。停止等待人工審核。
