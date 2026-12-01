# V2.1 Stage 07A｜Oracle 19c 接收端搬移與 OraclePlanStore 實機整合測試結案（2026-11-29）

## 結論

| 項目 | 結果 |
| --- | --- |
| Oracle 跨電腦搬移（`HEALTH_CHECK_TEST` 合成資料＋Reader `HC_SCHED_TEST_RO`） | **PASS** |
| R4 Schema 備份還原演練（獨立空白 Schema `HC_RESTORE_DRILL`） | **PASS** |
| OraclePlanStoreOracleIT R1（#1–#11） | **7 PASS／4 FAIL**（失敗原因為 IT 測試程式缺陷） |
| OraclePlanStoreContinuationOracleIT R2（#8–#11） | **4 PASS** |
| OraclePlanStore 開發環境實機驗證 | 11 項**累計**取得 PASS 證據（R1 的 #1–#7 加 R2 的 #8–#11）；**不是單次執行 11/11 PASS** |
| Stage 07A 正式驗收 | **尚未完成**：本次在同一個開發用 Oracle Instance 的測試 Schema 進行，不符合設計 §8 的獨立 Instance／PDB 要求 |
| 正式 Spring Boot API 接線 | **尚未接入**：`OraclePlanStore` 不是 Spring Bean，預設停用 |
| 06D-2、06B、5D-2 | **維持 BLOCKED** |

## 環境

- 接收端：Oracle 19.3 non-CDB，AL32UTF8／AL16UTF16，NOARCHIVELOG。
- V1 `HEALTH_CHECK`（接收端既有，供 V1 後端使用）完整保留，全程未修改；來源的 HEALTH_CHECK 結構未部署。
- 只搬移 `HEALTH_CHECK_TEST`（合成資料），建立 Reader `HC_SCHED_TEST_RO`。
- 驗收證據（目錄快照、雜湊、Data Pump 檔、執行日誌）保存在接收端本機，不上傳 GitHub。

## 搬移與還原演練

| 階段 | 結果 |
| --- | --- |
| 接收端預檢（唯讀） | 搬移套件 16 檔雜湊全符 |
| 匯入 | 28 表／62 筆逐表比對 PASS；111 索引、555 約束；欄位定義與來源相同（三個 `IX_*` 索引改以 SQL*Plus 補建，原因為來源索引建立順序） |
| View 與 Reader | 2 個 READ ONLY View、16 筆不可轉授 READ；Reader 實際登入 PASS，V1 表被拒 |
| 基準匯出 | 一致性快照匯出 PASS |
| R4 還原演練 | impdp 用戶端以 OS 驗證登入失敗三次（R1–R3，未連上資料庫）；R4 改用 `DBMS_DATAPUMP`：預覽審查、匯入 0 錯誤、補建 3 索引 → 111 索引；2,013／2,013 項定義 0 差異、62 筆 → **PASS** |

## OraclePlanStore 寫入前準備（皆經個別授權）

1. 寫入前匯出測試 Schema 備份。
2. `V2100_001`：`HC_PLAN_VERSION`、`HC_PLAN_SLOT` 與 5 個索引（含 `X_PV_ACTIVE`）。第一次部署後驗證因驗證 SQL 自身 ORA-01785 未完成，修正後唯讀重驗 PASS，DDL 未重跑。
3. Writer `HC_SCHED_TEST_RW`：CREATE SESSION＋14 項表權限＋12 項欄位 UPDATE。原始驗收因 Oracle 預設 `INHERIT PRIVILEGES ON USER … TO PUBLIC` 判 FAIL，查證後依授權接受為唯一例外；重判腳本 R1 因 PowerShell 缺陷 FAIL、R2 PASS。各次紀錄保留。
4. 合成場次 904400503：場次 OPEN、Visit 611／612 CHECKED_IN、613 PLANNED、Task 904400711–719 PENDING，無任何執行歷史；時窗由資料庫時鐘產生（2026-11-28 22:31 → 11-29 10:31 +08:00）。

## R1（2026-11-28 22:49，commit 60d4a8f）：7 PASS／4 FAIL

| # | 測試 | R1 |
| --- | --- | --- |
| 1 | existingSessionsAreRefusedAndNeverWritten | PASS |
| 2 | anOfferingForAnotherExamIsRefusedBeforeAnythingIsWritten | PASS |
| 3 | theFirstPlanIsActivatedAndSurvivesARestart | PASS |
| 4 | aVisitThatIsNotCheckedInCannotStart | PASS |
| 5 | anActualTimeAfterTheDatabaseClockIsRefused | PASS |
| 6 | startAndCompletionAreIdempotentAndWriteTheStage06Shape | PASS |
| 7 | staleRevisionsAndVersionsChangeNothing | PASS |
| 8 | aFailureInsideTheTransactionRollsEverythingBack | **FAIL**：Expected IllegalStateException, nothing was thrown |
| 9 | concurrentWritersApplyExactlyOnce | **FAIL**：[STALE_PLAN ×4]，expected 1 APPLIED |
| 10 | theFunctionBasedUniqueIndexesHoldOnOracle | **FAIL**：expected APPLIED but was STALE_PLAN |
| 11 | aReplanKeepsExecutedSlotsAndARestartRestoresEverything | **FAIL**：expected APPLIED but was NOT_STARTED |

原因（IT 測試程式缺陷）：#8 的故障注入只覆寫 `queryForObject(String, Class, Object...)`，`OraclePlanStore.nextId` 使用兩參數版，注入未觸發，712 正常完成（合法寫入）。#8 中止後測試內快取的 revision 停在 4（資料庫為 5），#9–#11 以過期修訂寫入，`OraclePlanStore` 正確回 STALE_PLAN／NOT_STARTED 且未寫入。R1 之前另有一次啟動腳本缺陷造成的前置檢查誤停，未連線、未寫入。

R1 後狀態：IT-V1 ACTIVE、Execution 2、Event 4、STATE_REV 5；寫入範圍外差異 0。

## 修正（commit 76cbdcf，僅測試程式）

- `OraclePlanStoreContinuationOracleIT` 只跑 #8–#11，需同時 `-Dhc.planstore.oracle-it=scheduler-oracle-test` 與 `-Dhc.planstore.oracle-it.continue=R1-904400503-711-712`，預設停用。
- 寫入前核對 R1 歷史；每項自 Oracle 讀 STATE_REV；每次寫入前以資料庫時鐘檢查時窗（不延長）；前一項未通過則後續在寫入前停止。
- 故障注入覆寫兩種 `queryForObject` 並記錄執行順序；#10 以不消耗序號的固定 ID 觸發唯一索引。
- 離線：`OraclePlanStoreContinuationGuardTest` 5 項；完整回歸 1,438 項 0 失敗 0 錯誤 18 略過。產品程式未改。

## R2（2026-11-28 23:30，commit 76cbdcf）：4 PASS

| # | 驗證內容 | R2 |
| --- | --- | --- |
| 8 | 注入錯誤在「Execution 已更新 1 筆之後、取事件序號時」觸發；失敗前後 Execution、Event、Task、STATE_REV、事件序號完全相同；之後正常完成 713 | PASS |
| 9 | 714：4 執行緒同時 start、再同時 complete，執行時間重疊；各恰 1 個 APPLIED，其餘 ALREADY_STARTED／ALREADY_COMPLETED | PASS |
| 10 | `X_EX_ACTIVE`、`X_EX_SUCCESS`、`X_PV_ACTIVE` 皆以 ORA-00001 拒絕重複；筆數、STATE_REV、序號不變 | PASS |
| 11 | 移動已執行時段被拒且不寫入；啟用 ITC-V2 保留已執行時段；全新 DataSource／Store 讀回一致；完成 715 後重啟，replanPending=true | PASS |

## 最終狀態（904400503，保留，不清理）

- Plan：IT-V1 SUPERSEDED；ITC-V2 ACTIVE（parent IT-V1，9 時段）
- Task：711–715 COMPLETED；716–719 PENDING
- Execution 5、Event 10（皆合法）；STATE_REV 12；SQ_EX 6、SQ_EE 11
- 其他場次、V1 `HEALTH_CHECK`、`HC_RESTORE_DRILL`、Reader／Writer 權限、備份檔皆未改變；寫入範圍外的目錄差異 0
- 未清理、未重設序號、未原地還原

## 剩餘事項

1. Stage 07A 正式驗收：在符合 §8 的獨立 Instance／PDB 重跑。
2. Stage 06 baseline 正式來源：待 DBA、系統管理員／資料治理、業務責任人核定（見 06D-3、06D-5A）。
3. 正式 Reader View／GRANT：目前只有測試 Reader；正式權限與查證待 06B。
4. 正式 Spring Boot API 接線：`OraclePlanStore` 未註冊為 Spring Bean、未接入正式 API；Execution 轉態、位置／延遲、取消／略過等命令接點未定；CHECKED_IN 求解待 D01。

PR #18 維持 Open，不 Merge。06D-2、06B、5D-2 維持 BLOCKED。
