# V2.1 Stage 06D-2｜Option 1 合成來源提供者與完整 Stage 05 草稿（離線）

> **SYNTHETIC_TEST_ONLY。** 本文件的來源、政策與結果只用於 `HEALTH_CHECK_TEST` 合成場次 904400501 的離線測試，結果一律 `SYNTHETIC / NOT_PUBLISHED`。不是正式醫療政策、不是正式資料來源，也不能代替老師或業務責任人的核定。

狀態：`OFFLINE_PASSED_ON_WINDOWS`（2026-12-01 15:08，Asia/Taipei；見 §9）。第二輪（政策核定、P02、真實 JDBC 驗收）見 [v2_1_stage06d2_jdbc_acceptance.md](v2_1_stage06d2_jdbc_acceptance.md)。分支 `review/5d2-r2-path2`，不在 PR #18。**06D-2、06B 維持 BLOCKED**；本輪沒有連線 Oracle，沒有 DML、DDL、GRANT、Data Pump，沒有新增 Oracle 證據版本表，也沒有啟用正式 OraclePlanStore。真實 JDBC 完整快照驗收留待下一輪授權。

## 1. 範圍與 Commit

| 子項 | 內容 | Commit |
| --- | --- | --- |
| A | 5D-2 正式結案（PASS／CLOSED，保留兩項限制） | `59bc381` |
| B | Stage 05 投影缺口：已完成 Task 的時間窗、C2 動線取值 | `8ede225` |
| C／D | 版本化合成來源提供者、共同讀視圖（兩輪讀取） | `162c2d4`，另有修正 Commit：wire 識別字只允許 `[A-Za-z0-9_.:-]` |
| E | 904400501 離線整合測試與本文件 | 本文件所在 Commit |

## 2. B：投影缺口的修正（只限 SYNTHETIC_TEST_ONLY）

`OracleStage05DraftProjection.Supplement` 新增兩個明確政策。舊的五參數建構子保留，預設值與修改前完全相同。

| 政策 | 預設（正式） | 合成值 | 行為 |
| --- | --- | --- | --- |
| `TravelSelection` | `NONE`：範圍仍回 `POLICY_UNRESOLVED / TRAVEL_SELECTION_UNRESOLVED` | `SYNTHETIC_MAX`（C2） | 動線為範圍時取 `MAX_SEC`；單一值不變。兩種模式下 `min<0` 或 `min>max` 都回 `INPUT_INVALID / TRAVEL_EDGE_INVALID`（新增的檢查） |
| `EndedTaskWindow` | `REQUIRED`：每個 Task 都需要 Oracle 時間窗 | `SYNTHETIC_VERIFIED_HISTORY` | 只有在證據閘門的 execution 路徑上才生效，條件是 `COMPLETED`、Oracle 兩個時間窗都是 NULL，而且 attempt、`STARTED`、`TASK_COMPLETED` 和 `COMPLETED_AT` 都已互相佐證。符合時用實際 `[start, end]` 當時間窗 |

不放寬的部分：

- `PENDING`、`QUEUED`、`IN_PROGRESS`、`CANCELLED`、`SKIPPED` 仍然必須有 Oracle 時間窗。
- Oracle 有時間窗時，一律用 Oracle 的值。
- 只有 Facts 的公開路徑 `project(Facts, …)` 沒有已驗證的歷史，所以這個政策在那裡不會生效。
- 兩個政策都只能用在 `SYNTHETIC` 草稿；`FORMAL` 在前面就被拒絕。

**契約衝突（照指示保留契約，沒有移除任何檢查）：** Python 動態契約 `scheduler-offline/dynamic_contract.py` 第 178–192 行要求每個 Task（包括已結束的）都有整數 `earliestSec` 與 `latestEndSec`。所以「已結束的 Task 不需要時間窗」不能直接做成「省略時間窗」。本輪的做法是：只對 `COMPLETED` Task 填入已驗證的實際區間，滿足契約的格式要求。這個區間不會產生 candidate（`deriveCandidates` 只處理 PENDING），所以不會讓已完成的 Task 被重排。**這是「衍生時間窗」政策，需要開發者核定**（見 §7）。

## 3. C：版本化合成來源提供者（Option 1）

`SyntheticSourceRegistry`（行程內，沒有 Oracle 表，也不寫入任何地方）：

- **11 項版本：** `baseline session ruleset calendar demands executions observations locks travel policy scope`。
- **Token 綁定：** `authorityId + sourceRef + scopeRef + revision + contentDigest（JCS-SHA256） + revocationGeneration`，另外加上永不重複的 `issueSeq`。所以版本換掉又換回原值（ABA）時，仍然會是不同的 token。
- **版本不可變：** 同一個 revision 改用不同內容重新發行，會回 `SOURCE_REVISION_REUSED`。
- **撤銷與效期：**
  - 撤銷後回 `STALE_SNAPSHOT / SOURCE_EVIDENCE_REVOKED`。
  - 效期以 `SyntheticClock` 判斷（半開區間）；過期或尚未生效回 `SOURCE_EVIDENCE_INACTIVE`。
  - 缺少來源回 `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`。
- **完整性：** 每次讀取都會從規範化位元組重新計算 hash；不一致回 `SOURCE_CONTENT_CHANGED`。
- **合成標記：** 每個內容都必須帶 `"approval":"SYNTHETIC_TEST_ONLY"`，否則回 `ACCESS_DENIED / SYNTHETIC_MARKER_MISSING`。`FORMAL` 模式在建構時就被拒絕。
- **重播：** 只能附加的 history，加上依 digest 存放的內容庫，可以重播。重播時會重新計算每個 digest，`issueSeq` 也必須完全重現；被竄改的內容回 `SOURCE_CONTENT_CHANGED`。

### 八類來源與 11 項版本的實作狀態

| 八類來源 | 版本分項 | Option 1 的實作 | 狀態 |
| --- | --- | --- | --- |
| 1. 受檢者與場次授權 | `scope`、`session` | `SCOPE-SYN-501-R1`（principal、P01 別名）；`session` token 的 revision 必須等於 `HC_SESSION` ROW_VERSION 8，並帶完整 Oracle Version | 已實作，離線 |
| 2. 個人需求與選做 | `demands` | `DEMAND-SYN-501-R1`（`D01-SYN-R1`、`SUPP-SYN-501`、checklist 與逐 occurrence 決策）；06D-6B reconciler 只從這個 token 建立 | 已實作，離線 |
| 3. 報到、位置、現場觀測 | `observations` | `OBS-SYN-501-R1`（900 秒）；另有 `OBS-SYN-501-R2-PROPOSED`（1800 秒，**待核定**） | 已實作；R1 依規格拒絕 08:22 的擷取 |
| 4. 檢查執行與固定占用 | `executions` | `EXEC-SYN-501-R1`（綁 5D-2 的 Execution／Event digest）＋`EST-SYN-501-R1`；proof 效期至 08:24，與估計同時結束 | 已實作，離線 |
| 5. 站點容量與營運時窗 | `calendar` | token revision 必須等於 `ACTIVE_CAL_REV` 2 | 已實作（Oracle 值） |
| 6. 動線與先後規則 | `ruleset`、`travel` | ruleset token revision＝ROW_VERSION 3；`TRAVEL-SYN-501-R1`＝`SYNTHETIC_MAX`，HINT 不用 | 已實作 |
| 7. 合成政策包 | `policy` | `POLICY-SYN-501-R1`：run、strategy、visitDueSec 7200、出發＝最新有效觀測、HARD 先後規則逐 Visit 展開、ended-window 政策、QUEUED 未核定、T11 不用 | 已實作 |
| 8. 基準排程與人工鎖 | `baseline`、`locks` | `BASELINE-SYN-501-R1`（三段，P01 範圍取 701／702，703 列為範圍外）；`LOCK-SYN-501-R1` 是明確的空集合，非空一律 `LOCK_POLICY_UNRESOLVED` | 已實作 |

11 項全部由 token 提供，並寫進 revision vector 與 sources 列：

- 只有 `executions` 與 `demands` 兩列的 `contentHash` 用既有契約要求的承諾值，分別是 06D-5B 的事實 digest 與 06D-6A 的決策承諾。
- 其他九列用 token 的內容 digest。

## 4. D：共同讀視圖（06C-1）

`SyntheticSnapshotAssembler.assemble` 依序執行：

1. 拒絕 `FORMAL`。
2. 第一輪讀取 11 個 token：缺件、撤銷、過期、被竄改都會拒絕，而且不會讀 Oracle。接著綁定版本：`session`、`ruleset`、`calendar` 的 token 必須等於 token 內固定的 Oracle Version。
3. 呼叫既有的 `OracleExecutionSnapshotService`：
   - Oracle 事實在一個唯讀交易內讀取。
   - scope、demands、executions 三個 proof 每次呼叫都從 registry 重建。
   - 服務本身的前後兩次 resolve 必須相等；`Lifecycle.generation`＝`issueSeq.revocationGeneration`，所以 ABA 也會被抓到。
4. 完整投影，然後檢查：
   - 觀測時效：`observedAtSec + validitySec > capturedSec`。
   - 每一項 revision 都和 token 相同。
   - 最後呼叫 `prepare`。
5. 第二輪讀取 11 個 token，結果必須和第一輪完全相同。版本變更、撤銷或 ABA 都回 `STALE_SNAPSHOT`。

**一致性聲明：** `CROSS_SOURCE_DOUBLE_READ / ORACLE_FACTS_SINGLE_READ_ONLY_TRANSACTION / NOT_SINGLE_SCN`。

- Registry 不是 Oracle 物件，所以合成來源與 Oracle 事實**不是在同一個 SCN 讀取**。
- 兩輪讀取只證明「Oracle 交易進行期間，沒有任何 token 改變」。
- 06C-1 的契約不要求 Oracle 讀視圖必須包含外部合成來源，所以本輪沒有新增 BLOCKER。但若日後正式契約要求「所有來源在同一個 Oracle 讀視圖」，Option 1 就不能滿足，必須改走 Option 2（Oracle 證據版本表，需要另行授權 DDL）。

`live(snapshot)` 提供 `DynamicReplanFlow.solve` 需要的即時證據。只要有任何 token 改變、被撤銷或過期，revision hash 就對不上，solve 在送進 Solver 前回 `STALE_SNAPSHOT`。

## 5. E：904400501 離線整合

`SyntheticSnapshot501IntegrationTest` 的 Oracle 端是 02F4C 加上 5D-2 R2 在 `HEALTH_CHECK_TEST` 的 904400501 列（P01 範圍）。這些列由正式 repository 的 SQL，在一個合成唯讀交易內提供。**這不是真實的 JDBC 讀取。**

正向（使用 `OBS-SYN-501-R2-PROPOSED`，擷取時間 08:22）：

| 項目 | 預期 |
| --- | --- |
| Task 701 | `COMPLETED`，時間窗＝歷史 [660,960]，observation 660–960 |
| Task 702 | `IN_PROGRESS`，Oracle 時間窗 [1020,6300]，`ACTUAL [1200,1800)`（Offering 313） |
| 其餘排程輸入 | Visit release 300／deadline 7200；位置 L1 觀測 360；Offering 4；容量 2；動線 60／70（C2 最大值）；先後邊 701→702 END→START 60；鎖 0；candidates 0（P01 已沒有 PENDING Task） |
| 三種 hash | `baselineResultHash`＝hash(assignments)，`snapshotHash`、`inputHash` 都獨立重算比對；revision hash＝hash(revisionVector) |
| Solver（需要 `scheduler.dynamic.python`） | `CANDIDATE_READY / PASSED / NOT_PUBLISHED`：702 的 ACTUAL 是固定占用，所以 CP-SAT 會實際執行；唯一可行解是 702 留在 [1200,1800)，經 Java 獨立驗算後才接受 |

拒絕情況（全部是自動測試）：

| 情況 | 預期 |
| --- | --- |
| 核定的 `OBS-SYN-501-R1`（900 秒） | `DATA_INCOMPLETE / OBSERVATION_EVIDENCE_EXPIRED` |
| 11 項中任缺一項 | `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`，Oracle 交易數為 0 |
| `FORMAL` | `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE` |
| 讀取中 travel 或 demands 換版 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED` |
| 讀取中 policy 或 executions 被撤銷 | `STALE_SNAPSHOT / SOURCE_EVIDENCE_REVOKED` |
| 讀取中 ABA（換版後換回，或撤銷後以相同內容重發） | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED` |
| 08:24 估計失效 | `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`（08:23:59 仍可組成） |
| executions proof 晚於估計失效 | `DATA_INCOMPLETE / EXECUTION_ESTIMATE_MISSING`（既有契約） |
| session token 與 Oracle 列版不符，或 calendar token 與 Version 不符 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED` |
| travel 改 `NONE`、ended-window 改 `REQUIRED`、鎖集合非空 | 分別回 `TRAVEL_SELECTION_UNRESOLVED`、`TASK_EVIDENCE_MISSING`、`LOCK_POLICY_UNRESOLVED` |
| 組成後 token 改變 | `solve` 回 `STALE_SNAPSHOT`，不會呼叫 Solver |

## 6. Option 1 是否滿足 06D-2 契約

**結論：在離線、合成範圍內，Option 1 可以支撐 06D-2 的契約。但還不能解除 06D-2，原因如下：**

1. 離線回歸已在 Windows 全部通過（§9），但這仍只是離線、合成的證明。
2. 正向完整草稿用的是**待核定**的觀測效期 R2。依已核定的 R1，08:22 的擷取會被正確拒絕。
3. 真實 JDBC 完整快照驗收（§8）還沒做。
4. 一致性只到「跨來源兩輪讀取＋Oracle 單一唯讀交易」，沒有同一 SCN。若契約要求同一 Oracle 讀視圖，就需要 Option 2。
5. P01 範圍內沒有剩餘 PENDING Task，Solver 只能驗證「保留 702 的 ACTUAL」，沒有可重排的 Task。P02 無法納入，因為 704 是 `SKIPPED`、沒有時間窗，也沒有終止證據（規格未定義）。

## 7. 待核定（開發者）

- [ ] `OBS-SYN-501-R2-PROPOSED`：觀測效期 1800 秒（或改用其他擷取時間）。
- [ ] `EndedTaskWindow.SYNTHETIC_VERIFIED_HISTORY`：已完成 Task 以已驗證的實際區間作為契約要求的時間窗。
- [ ] P02 的 704 `SKIPPED`：是否補合成終止證據（state、occurredAt、reason、sourceRef）與時間窗政策，讓 P02 703 成為可重排的 Task。
- [ ] BASELINE 範圍投影：P01 範圍內略過 703 的 baseline 時段（目前會計數並回報）。

## 8. 下一輪真實 JDBC 完整快照驗收的條件

1. 本輪四個 Commit 的 Windows 離線回歸全部通過，包括定向測試、完整 Java 回歸、Python、Web，以及 `Stage05fDynamicBenchmarkTest` 的 12 個動態情境。
2. 使用者核定 §7 的各項（至少觀測效期，以及 ended-window 政策）。
3. 書面授權：
   - Reader `HC_SCHED_TEST_RO`；`scheduler-oracle-test` profile；只限唯讀。
   - 沿用 5D-3 的 SYSDBA catalog 前後比對與密碼洩漏檢查。
4. 新的 opt-in IT，用真實 DataSource 取代本輪的 proxy，其他（registry bundle、assembler）不變：
   - 擷取時間必須落在 08:22–08:23:59（估計效期內）。
   - 確認 HEALTH_CHECK_TEST catalog 前後相同。
5. 重跑拒絕情況：缺件、FORMAL、換版、撤銷、ABA、過期。
6. 結果只證明測試環境，06B 不因此解除；06D-2 是否解除仍須人工核准。

## 9. Windows 離線回歸結果（2026-12-01 14:58–15:08，`adb70ae`）

腳本為 `backend/target/06d2-offline/run-06d2-offline.ps1`（不進版本庫）。執行時清除 Oracle 相關環境變數，沒有連線 Oracle。

| 項目 | 結果 |
| --- | --- |
| 06D-2 定向測試 | 10 個測試類別全部通過；`SyntheticSnapshot501IntegrationTest` 12／12、`SyntheticSourceRegistryTest` 6／6、`OracleStage05DraftProjectionTest` 12／12 |
| 完整草稿 | `SYN501_FULL_DRAFT|PASS`；snapshotHash `c229940b…`、inputHash `bcb12676…`、baselineResultHash `6d387a0a…` |
| 送解與 Java 驗算 | `CANDIDATE_READY / OPTIMAL / PASSED / NOT_PUBLISHED / PROVEN_OPTIMAL`（702 保留 ACTUAL [1200,1800)） |
| Python | fixtures check、offline unittest、probe-replan、prototype pytest、stage03 全部 exit 0 |
| 完整 Java 回歸 | 1,489 項，失敗 0、錯誤 0、跳過 3；所有 Oracle IT 都跳過（`ORACLE_IT_EXECUTED=NO`） |
| Stage 05 的 12 個動態情境 | `Stage05fDynamicBenchmarkTest` 通過（12 個情境皆 `CANDIDATE_READY`） |
| Web | `npm test`、`npm run build` exit 0 |

第一次執行（`f1e5451`）時，送解測試曾因 `revocationRef` 含 `#` 被 Python 契約判為 `INPUT_INVALID`；`adb70ae` 已修正。本表為修正後的結果。
