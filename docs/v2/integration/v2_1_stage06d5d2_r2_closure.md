# V2.1 Stage 06D-5D-2 R2｜904400501 七筆合成 DML 寫入與驗收結案（2026-12-01）

判定：**5D-2 R2 寫入、交易內逐筆驗收、提交後檢查與 Reader 唯讀驗收全部 PASS**（`5D2R2=PASS`）；5D-3 第六項 **Java JDBC 唯讀驗收 PASS**（`JDBC_READER_IT=PASS`，2026-12-01 13:54）。5D-3 六項條件均已完成，使用者於 2026-12-01 14:03（Asia/Taipei）正式核准解除 5D-2 BLOCKED：**5D-2＝PASS／CLOSED**（第 10 節；保留兩項驗收限制）。

範圍：只有 Oracle 測試 Schema `HEALTH_CHECK_TEST` 的合成場次 904400501；只執行一次，沒有重跑。本文件只是結案摘要，不含密碼、憑證、資料庫識別碼、本機路徑或原始日誌；原始證據保留在本機的驗收資料夾，不提交 GitHub。

依據：`v2_1_stage06d5d2_r2_path2_revision.md`（路徑 2 審核資料與核定表）、`v2_1_synthetic_source_spec_for_review.md`（SYNTHETIC_TEST_ONLY 規格）、`v2_1_stage06d5d3_isolated_fixture_environment.md`（解除條件）。

## 1. 執行順序

| 步驟 | 時間（Asia/Taipei） | 結果 |
| --- | --- | --- |
| 唯讀前置檢查 | 13:29 | FAIL：檢查腳本自身的預期值少列 `HC_EXEC_EVENT`（資料庫無問題）；修正預期值後重跑 |
| 唯讀前置檢查（重跑） | 13:30 | PASS |
| R7 匯出與還原演練 | 13:30–13:32 | `R7=PASS` |
| 七筆 DML、提交後檢查、Reader 驗收 | 13:37 | `5D2R2=PASS` |

第一次執行 R7 腳本時，守門機制因前置檢查尚未 PASS 而在第一步停止（未讀取目錄、未寫入、未匯出），該紀錄改名保留。

## 2. R7 備份與還原演練

| 項目 | 結果 |
| --- | --- |
| 匯出 | `HC_TEST_PRE5D2_R7.DMP`，3,260,416 bytes，SHA-256 `1B9582A8D72FFF52C869E4C409013D8999D391013FEEE74FB1DA3E6E5DBF81F9`；30 張表、185 列，與目錄逐表比對差異 0；無 ORA-；使用 FLASHBACK_TIME；備份含 View、物件授權、序列、外鍵 |
| 演練目標 | 新建 `HC_RESTORE_R7_DRILL`（NO AUTHENTICATION、LOCKED、無權限、USERS 配額 100 MB） |
| 預覽 | DBMS_DATAPUMP SQL_FILE：擁有者只有演練 Schema，30 張表、20 個序列，無原 Schema 參照、無禁止語句 |
| 匯入 | DBMS_DATAPUMP IMPORT（REMAP_SCHEMA）COMPLETED、0 錯誤；補建 3 個 IX_* 索引 |
| 嚴格比對 | 2,111 項 0 差異：表定義 30、欄位 328、索引 113、索引欄位 218、函數索引運算式 19、約束 586、約束欄位 760、序列 20、LOB 3、物件 4；每張表資料摘要相同，還原 185 列；116 個索引 VALID，586 個約束 ENABLED／VALIDATED |
| 未改變 | 原 Schema 目錄、V1 快照、HC_RESTORE_DRILL、既有 6 份匯出檔；R7 檔匯出後也未改變 |

依設計（同 R4），View、View 欄位、唯讀 View 約束與授權不還原到演練 Schema，只在匯出時確認存在於備份。演練 Schema 保留，未刪除。

## 3. 實際執行的 SQL

| 檔案 | SHA-256 |
| --- | --- |
| R2 候選 SQL（已核准、實際執行） | `afccbd1dc1e3650dd5729c348295c969897557a16057b1256fe5c8ef1ca83d27` |
| 原已審核 SQL（保留、未執行） | `60f6f013393accf1a3170b7fd026f07e224d6cb7c16b0ef4db8ff68b593eaaa5` |

候選 SQL 不含 COMMIT；以 Owner 獨立工作階段、關閉自動提交執行；區塊後在同一工作階段完成逐筆驗收，全部通過才提交（唯一的 COMMIT 在驗收之後）。

## 4. 七筆 DML 逐筆驗收（交易內）

| # | 內容 | 結果 |
| ---: | --- | --- |
| 1 | `HC_SESSION` 904400501：ROW_VERSION 7→8、STATE_REV 9→10、更新時間 08:20 | PASS |
| 2 | `HC_VISIT_EXAM` 904400702：PENDING→IN_PROGRESS、ROW_VERSION 1、時間窗不變；904400701 未改變 | PASS |
| 3 | `HC_EXECUTION` 904450101：Task 701、Offering 311、attempt 1、COMPLETED、08:11–08:16、ROW_VERSION 2 | PASS |
| 4 | `HC_EXECUTION` 904450102：Task 702、Offering 313、attempt 1、IN_PROGRESS、08:20 開始、ROW_VERSION 1 | PASS |
| 5 | `HC_EXEC_EVENT` 904450201：TASK_COMPLETED 08:16，payload 內容與雜湊相符 | PASS |
| 6 | `HC_EXEC_EVENT` 904450202：STARTED 08:11 | PASS |
| 7 | `HC_EXEC_EVENT` 904450203：STARTED 08:20 | PASS |
| 合計 | 904400501 範圍 Execution 2；全表 Execution 11、Event 21；兩個 View 在 501 為 2／3 列、Event 全部綁定；範圍外指紋與前置檢查相同 | PASS → COMMIT |

執行身分為 Owner、非 DBA；無 ORA-／PLS-／SP2-。提交後唯讀判斷資料庫狀態為 `APPLIED`。所有時間為合成的 2035-01-15（+08:00）。

## 5. 提交前後資料差異

| 項目 | 提交前 | 提交後 |
| --- | --- | --- |
| 資料總列數 | 185 | 190 |
| HC_SESSION | 6 列 | 6 列（只有 904400501 內容改變） |
| HC_VISIT_EXAM | 41 列 | 41 列（只有 904400702 內容改變） |
| HC_EXECUTION | 9 | 11 |
| HC_EXEC_EVENT | 18 | 21 |
| 其餘目錄（結構、約束、授權、序列、其他表） | — | 差異 0 |

## 6. Reader 權限與唯讀驗收

- 權限：Reader 只有 CREATE SESSION、14 張表與兩個 View 的 READ（不可轉授）；沒有角色、沒有 Execution／Event 基表權限、沒有 DML 權限。
- 唯讀驗收（Reader 工作階段、READ ONLY 交易、直接查兩個 View）：兩筆 Execution、三筆 Event 逐欄正確；Event 綁定正確、發生時間＝記錄時間；501 範圍 2／3 列；其他場次查不到這些 ID；讀取 Execution 基表被拒（ORA-00942）。`READER=PASS`。

## 7. 保護結果

| 項目 | 結果 |
| --- | --- |
| 非目標場次 | 904400501 以外列的指紋（HC_SESSION、HC_VISIT_EXAM、HC_EXECUTION、HC_EXEC_EVENT）寫入前、交易內、提交後都相同，含 503／504／506 的歷史 |
| V1 `HEALTH_CHECK` | 快照不變 |
| 權限 | Writer（14 項表權限、12 項欄位）不變；Reader 不變；Owner 無 DBA 角色與 ANY 權限 |
| 序列 | SQ_EX 10、SQ_EE 19 不變（七筆使用固定 ID） |
| 備份與演練 | 7 份匯出檔（含 R7）雜湊不變；兩個演練 Schema 不變 |
| 其他寫入者 | 測試帳號無連線；無交易、鎖、Data Pump 作業；本機無 Java 程序 |
| 清理 | 無；七筆合成紀錄保留 |

## 8. Schema／場次層級隔離的限制

- 隔離只到 Schema 內的場次：表、序列、View 與 Owner 帳號和 503／504／506 的開發驗證資料共用；5D-3 的 B 方案（專用 PDB 或獨立 Instance、全表空白）未達成，由使用者接受路徑 2。
- 交易內指紋只看得到已提交的資料；排他寫入依時段與盤點，不是資料庫強制。
- 接收端為 non-CDB，無容器識別可用；以資料庫識別碼與既有紀錄交叉核對。
- 已提交後若需把原 Schema 還原，需另行審核的程序（本次演練只證明 R7 可完整還原到另一個 Schema）。

## 9. 5D-3 第六項：Java JDBC 唯讀驗收

測試：`OracleExecutionReaderOracleIT`（預設不執行，`-Dhc.execution-reader-it=R2-904400501`），commit `fd9c4c8`；只執行這一個 Oracle IT，執行一次。

**路徑**：Reader `HC_SCHED_TEST_RO` → 產品的唯讀交易（`SET TRANSACTION READ ONLY`）→ `OracleSchedulingReadRepository` 的 Execution 讀取 → `OracleExecutionSnapshotService`（含 06D-6B 需求核對閘門）→ `OracleExecutionProjection`。授權、範圍、需求清單、選擇決定與估計 `EST-SYN-501-R1` 都是 SYNTHETIC_TEST_ONLY 的測試權威（`v2_1_synthetic_source_spec_for_review.md`）；時間是固定的合成時鐘（2035-01-15，+08:00）。範圍：904400501 的受檢者 P01（Visit 904400601、Task 904400701／904400702）。

| # | 測試 | 結果 |
| ---: | --- | --- |
| 1 | Reader 身分與唯讀：資料庫、服務、帳號、非 DBA、非代理；權限只有 CREATE SESSION、無角色；16 項 READ（14 張表＋2 個 View，不可轉授）；交易為唯讀 | PASS |
| 2 | 產品讀取：Execution 2 筆、Event 3 筆、Task 2 筆，版本 8／10；逐欄比對 attempt、Offering、狀態、時間、列版本；Event 類型、時間、綁定、payload 雜湊；Visit 以別名呈現、不含病人代碼 | PASS |
| 3 | 需求閘門＋投影：合成時鐘 08:22 與 08:23:59 都產生 **Task 904400702、Offering 904400313、`ACTUAL [1200,1800)`**；歷史：701 為 [660,960)，702 觀測 1320、預計結束 1800 | PASS |
| 4 | 效期：08:24（估計效期結束，半開區間）回 `STALE_SNAPSHOT / EXECUTION_ESTIMATE_INACTIVE`；FORMAL 模式回 `ACCESS_DENIED` | PASS |
| 5 | 完整 Stage 05 草稿投影（`OracleStage05DraftProjection.project`）結果照實記錄：**`REFUSED / DATA_INCOMPLETE / TASK_EVIDENCE_MISSING`**（見下方說明） | PASS（記錄） |
| 6 | Reader 可見的 904400501 列（場次、5 個 Task、2 筆 Execution、3 筆 Event，共 11 列）指紋前後相同 | PASS |

合計 6 項：PASS 6、FAIL 0、ERROR 0、SKIP 0；SYSDBA 目錄前後雜湊相同（`5749B0F8…`），V1 與 R7 備份不變；輸出檔沒有密碼。執行前的離線測試（OracleExecution 系列、Stage 05 草稿投影、需求核對、動態投影等 8 個類別）0 失敗，新 IT 在離線時全部略過；IT 原始碼沒有寫入語句。

**固定占用的驗證層級**：`ACTUAL [1200,1800)` 由產品的 `OracleExecutionProjection` 從真實 JDBC 資料與合成估計算出，並由產品的 `applyTo` 寫入 Stage 05 草稿（與 `project()` 最後一步相同）；草稿外框是測試提供的最小合成外框，標示 `SYNTHETIC`，沒有走任何發布路徑。

**完整 Stage 05 草稿被拒的原因（資料缺口，不是讀取路徑問題）**：`project(Facts…)` 要求每個 Task 都有 `EARLIEST_START_AT`／`LATEST_END_AT`，而 02F4C 的 Task 904400701（已完成）沒有時間窗；此外動線是 30–60 秒的範圍，若繼續執行也會因取值政策未核定而停止。這兩項屬於 06D-2 的範圍：需要修改投影規則（例如已完成的 Task 不要求時間窗）或實作經核定的動線取值政策，都需另行授權。

## 10. 5D-3 六項解除條件

| # | 條件 | 狀態 |
| ---: | --- | --- |
| 1 | 隔離層級核准、目標身分核對 | 完成：路徑 2 由使用者接受；目標與身分核對通過 |
| 2 | 基準與還原演練 | 完成：R7 PASS |
| 3 | 904400501 範圍重驗 | 完成：前置檢查 PASS |
| 4 | 人工核准與 SHA-256 核對 | 完成 |
| 5 | 單一交易、逐筆驗收後才提交 | 完成 |
| 6 | `scheduler-oracle-test`＋Reader 的 JDBC 非零列驗收與 `ACTUAL` 固定占用 | 完成：`JDBC_READER_IT=PASS`（第 9 節）；完整 Stage 05 草稿因資料缺口被拒，列入 06D-2 |

**人工核准**：使用者於 2026-12-01 14:03（Asia/Taipei）正式核准解除 5D-2 BLOCKED，標記為 **PASS／CLOSED**。保留的驗收限制：

1. 只完成 Schema／場次層級隔離（路徑 2），未完成獨立環境（專用 PDB 或獨立 Instance）驗收。
2. 完整 Stage 05 草稿仍有資料與政策缺口（已完成 Task 701 無時間窗、動線為範圍），轉由 06D-2 處理。

5D-2 結案後不再重跑任何 5D-2 實機測試；七筆合成紀錄保留在 904400501。同日授權進入 06D-2 開發（離線實作與驗證）。

06D-2、06B 維持 BLOCKED；正式 OraclePlanStore 未啟用；合成結果維持 `SYNTHETIC / NOT_PUBLISHED`。
