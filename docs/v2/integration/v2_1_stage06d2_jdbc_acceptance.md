# V2.1 Stage 06D-2｜真實 JDBC 驗收結果與結案判定（Option 1）

> **SYNTHETIC_TEST_ONLY。** 所有合成來源、政策與結果只用於 `HEALTH_CHECK_TEST` 合成場次 904400501，結果一律 `SYNTHETIC / NOT_PUBLISHED`。不是正式醫療政策或正式資料來源，也不代表老師或業務責任人已核定。

狀態：`JDBC_ACCEPTANCE_PASS / BLOCKER_KEPT`。2026-12-01 15:29–15:35（Asia/Taipei）執行，分支 `review/5d2-r2-path2`，程式版本 `ce854e0`。**06D-2、06B 維持 BLOCKED**，是否解除由人工判定（§4）。

## 1. 授權與限制的遵守情形

- 授權：使用者 2026-12-01 15:14 核准 A（三項合成政策）、B（離線整合）、C（唯讀 IT）。
- 本輪沒有執行 Oracle DML、DDL、GRANT、Data Pump；沒有新增資料表；沒有修改或清理既有資料；沒有重跑 5D-2、W2、W3-HTTP；沒有啟用正式 OraclePlanStore；沒有 Push 或 Merge。
- 執行前後的 SYSDBA catalog 摘要相同，與 5D-2 R2 之後的值一致；V1 快照與 R7 備份檔也沒有變。

## 2. 執行流程與結果

| 步驟 | 結果 |
| --- | --- |
| Commit 與 IT 檔案固定 | 分支與 Commit 相符；IT 與 `Synthetic501World` 的 SHA-256 都和審查版本一致 |
| 離線 Java 全回歸（含 12 個動態情境） | 1,499 項：失敗 0、錯誤 0、跳過 3；所有 Oracle IT 都是跳過狀態 |
| 靜態檢查 | IT 與 world 的原始碼中，寫入語句都是 0 |
| Reader 唯讀 IT | 7／7 通過（Maven exit 0）；輸出檔案中沒有出現密碼 |
| 執行前後比對 | catalog 摘要相同；Reader 看得到的 904400501 指紋（19 列）相同；清冊筆數相同 |

### 2.1 目標、身分、權限與清冊對帳（真實 JDBC）

- **目標與身分：** 核定的測試資料庫；session 使用者是 `HC_SCHED_TEST_RO`，不是 DBA，也沒有 proxy；系統權限只有 `CREATE SESSION`；沒有角色；16 項 `READ`（不可轉授），全部在 `HEALTH_CHECK_TEST`。
- **清冊（16 個資料表與檢視，全部等於預期）：**
  - 場次層級：HC_SESSION 1、HC_CAL_REV 3、HC_VISIT 3、HC_VISIT_EXAM 5、HC_VISIT_EVENT 5、HC_CP_WINDOW 4、HC_OFFER_WINDOW 5。
  - 規則集層級：HC_RULESET 1、HC_EXAM_DEF 3、HC_LOCATION 2、HC_CHECKPOINT 2、HC_OFFERING 4、HC_EXAM_RULE 1、HC_TRAVEL_TIME 3。
  - 執行檢視：HC_SCHED_EXEC_RO 2、HC_SCHED_EXEC_EVENT_RO 3。
- **真實事實（P01＋P02 範圍）：**
  - Visit 2 筆，病人識別已遮罩。
  - Task 4 筆，狀態都和核定列一致：701 COMPLETED、702 IN_PROGRESS、703 PENDING、704 SKIPPED。
  - attempt 2 筆、event 3 筆；Oracle Version 8／10。

### 2.2 真實資料與合成來源的區分、共同讀取視圖

`SAME_READ_ONLY_TRANSACTION|transactions=1|statements=14`：一次組裝中的 14 個 Oracle 查詢，都在同一個 `SET TRANSACTION READ ONLY` 交易、同一條連線內完成，而且全部是 SELECT。

| 版本分項 | 來源 | revision | issueSeq |
| --- | --- | --- | --- |
| session／ruleset／calendar | **ORACLE_VERSION_BOUND**：token 必須等於真實列版 | 8／3／2 | 2／3／4 |
| executions | **SYNTHETIC_COMMITMENT_TO_REAL_JDBC_ROWS**：合成授權方對真實 Execution／Event 列的 digest 承諾，加上 EST-SYN-501-R1、TERM-SYN-501-R1 | 2 | 7 |
| baseline、demands、observations、locks、travel、policy、scope | **SYNTHETIC_REGISTRY** | 1、2、2、1、1、2、2 | 1、6、9、10、11、12、5 |

一致性宣稱：`CROSS_SOURCE_DOUBLE_READ / ORACLE_FACTS_SINGLE_READ_ONLY_TRANSACTION / NOT_SINGLE_SCN`。

- Oracle 事實之間：同一個唯讀交易，具備交易層級的讀取一致性。
- Oracle 事實與合成來源之間：兩輪讀取 token，加上 Execution 服務本身的前後兩次 resolve，證明讀取期間沒有任何版本改變、撤銷或 ABA。
- **不宣稱**所有來源都在同一個 Oracle SCN。

### 2.3 完整 Stage 05 草稿、送解與三種 hash（真實 JDBC＋合成來源）

| 情境 | 草稿 | 送解結果 |
| --- | --- | --- |
| P01＋P02，只用已核定來源 | **PASS**：701 歷史範圍 [660,960]、702 ACTUAL [1200,1800)、703 PENDING [1020,6300]（唯一的 candidate）、704 SKIPPED 終止點 [480,480]；`derivedWindows` 正確標示 | `DATA_INCOMPLETE / NOT_RUN / NOT_PUBLISHED`：缺同地點動線（L2→L2），求解器在建模前就拒絕 |
| 只含 P01，只用已核定來源 | **PASS** | **`CANDIDATE_READY / OPTIMAL / PASSED / NOT_PUBLISHED`**（PROVEN_OPTIMAL）：702 保留 ACTUAL [1200,1800) |
| P01＋P02，加上 **PROPOSED** 同地點 0 秒動線（未核定，另外標示） | PASS（不選用時回 `SOURCE_UNAPPROVED`） | `CANDIDATE_READY / OPTIMAL / PASSED / NOT_PUBLISHED`：702 ACTUAL [1200,1800)，703 → Offering 311 [1320,1620) |

完整範圍（已核定來源）的三種 hash：
- snapshotHash `ad4da922…`
- inputHash `1fbe2482…`
- baselineResultHash `45ce2e53…`
- revisionHash `5460c5ca…`

以上都由測試以獨立方式重新計算並比對一致。

### 2.4 真實讀取上重現的拒絕情境（全部符合預期）

- FORMAL → `ACCESS_DENIED`。
- 缺少 demands、executions、travel、policy、scope 任一項 → `SOURCE_EVIDENCE_MISSING`。
- 讀取中來源換版（travel）、需求換版（demands）→ `SOURCE_VERSION_CHANGED`。
- 讀取中撤銷 executions → `SOURCE_EVIDENCE_REVOKED`。
- 讀取中 ABA（policy 換版後換回）→ `SOURCE_VERSION_CHANGED`。
- 08:24 估計過期 → `SOURCE_EVIDENCE_INACTIVE`。
- 觀測 R1（900 秒）→ `OBSERVATION_EVIDENCE_EXPIRED`。
- Oracle 列版不符 → `SOURCE_VERSION_CHANGED`。
- 704 缺終止證據、SKIPPED 冒充 COMPLETED → `EXECUTION_HISTORY_MISSING`。
- 缺少重排前置條件政策 → `REPLAN_PRECONDITION_UNRESOLVED`。

## 3. 對照原始 06D-2 驗收條件（`v2_1_synthetic_source_spec_for_review.md` §6）

| # | 條件 | 判定 |
| --- | --- | --- |
| 1 | 書面測試授權（目標環境、profile、Reader、合成批次與 scope、Schema 級隔離） | **滿足**：2026-12-01 15:14 授權；Schema／場次層級隔離的限制沿用 5D-2 的結案 |
| 2 | 合成來源實作：不可重用的版本 token、內容 digest、效期、撤銷世代 | **滿足**（Option 1，行程內 registry；沒有 Oracle 證據版本表） |
| 3 | 真實 JDBC 完整快照，與清冊對帳 | **滿足**（§2.1） |
| 4 | 共同讀視圖：兩輪版本讀取、撤銷世代一致 | **滿足 06C-1 的雙讀定義**；**不是同一個 SCN**（§2.2） |
| 5 | 實機重現拒絕：缺件、正式模式、**跨範圍**、過期、**撤權**、來源換版、**容量／鎖衝突** | **部分滿足**：缺件、FORMAL、過期、撤銷（executions）、換版、ABA 都已在真實讀取上重現。**跨範圍**（未授權病人或 Visit）、**撤權**（scope／grant 在讀取中撤回，目前只有離線測試）、**容量／鎖衝突**（`FIXED_ASSIGNMENT_CONFLICT`）**還沒有在真實讀取上重現** |
| 6 | Stage 05 送解與驗算：三種 hash、Java 獨立驗算、`NOT_PUBLISHED`；重跑 12 個動態情境 | **P01 範圍滿足**；**完整範圍（P01＋P02）只用已核定來源時無法送解**（缺同地點動線政策），只有在加入未核定的 PROPOSED 動線時才得到 `CANDIDATE_READY / PASSED` |
| 7 | 人工審核；結果只證明測試環境；06B 不因此解除 | 待人工審核 |

## 4. 結案建議

**目前不建議解除 06D-2 BLOCKER。** Option 1 在離線與真實 JDBC 兩個層面都證明了核心機制可行，包括：完整草稿、三種 hash、雙讀一致性、撤銷與 ABA 偵測、Java 獨立驗算。但原始條件還有以下差距，不能自行降低標準：

1. **同地點動線政策未核定（條件 6）。** 02F4C 沒有 L1→L1、L2→L2 的資料。不核定 `TRAVEL-SYN-501-R2-PROPOSED`（或另一個同地點政策），完整範圍就無法以已核定來源送解。
2. **真實讀取上的拒絕情境還差三項（條件 5）：** 跨範圍、撤權（scope 撤回）、容量／鎖衝突。三項都可以用新增的唯讀 IT 測試完成，不需要寫入 Oracle。
3. **人工審核（條件 7）。**

若上述 1、2 補齊並經人工審核，我建議可以以「Option 1、雙讀一致性、非同一 SCN、Schema／場次層級隔離」的限制解除 06D-2。若正式契約要求所有來源在同一個 Oracle 讀視圖，Option 1 無法滿足，需要改走 Option 2（Oracle 證據版本表，需另行授權 DDL）。06B 不受本結果影響，維持 BLOCKED。
