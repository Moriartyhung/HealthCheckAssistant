# V2.1 Stage 06D-2｜結案判定（Option 1，待人工核准）

> **SYNTHETIC_TEST_ONLY。** 結果只證明 `HEALTH_CHECK_TEST` 合成場次 904400501 的測試環境，一律 `SYNTHETIC / NOT_PUBLISHED`。不代表正式醫療來源、正式政策或老師／業務責任人已核定。06B 不受影響，維持 BLOCKED。

狀態：**`PASS／CLOSED`**。使用者於 2026-12-01 16:15（Asia/Taipei）正式核准解除 06D-2 BLOCKED，保留 §8 的六項限制；沒有重跑任何實機測試。結案判定時的狀態為 `ALL_CONDITIONS_MET / RECOMMEND_UNBLOCK`（16:12）。 第一輪判定（16:00）找到的強制差距，已在 §6 補完。

## 1. 本輪執行紀錄

| 項目 | 結果 |
| --- | --- |
| 授權 | 2026-12-01 15:40：核准 `TRAVEL-SYN-501-R2`，授權補做三項真實讀取拒絕情境與結案 |
| 程式版本 | 程式 `cd6ba54`、盤點文件 `d7297df`；IT 與 `Synthetic501World` 的 SHA-256 都和審查版本一致 |
| 第一次執行 | 執行腳本有錯：IT 的啟用參數名稱被字串替換改掉，導致 IT 全部跳過，判定為 FAIL；沒有讀取任何 Oracle 資料。只修正參數名稱後重跑；第一次的輸出另存 `attempt1-property-typo-all-skipped`（不進版本庫） |
| 受影響的離線測試 | 309 項：失敗 0、錯誤 0、跳過 11（其中 10 項是預設跳過的本 IT）；包含 `Stage05fDynamicBenchmarkTest` 的 12 個動態情境。完整 Java 回歸 1,499 項已在 `ce854e0` 通過；`cd6ba54` 只改 assembler 與測試 |
| 靜態檢查 | IT 與 world 的寫入語句都是 0 |
| Reader 唯讀 IT | **10／10 通過**（Maven exit 0）；輸出檔案中沒有出現密碼 |
| 執行前後 | SYSDBA catalog 摘要前後相同，兩份檔案逐位元組相同。摘要涵蓋資料摘要、物件、欄位、限制、索引、序號（含 LAST_NUMBER）、物件與系統權限。Reader 看得到的 904400501 指紋（19 列）、16 個資料表與檢視的筆數清冊、V1 快照、R7 備份檔也都相同 |

## 2. 真實 JDBC 與合成來源的區分

| 類別 | 內容 |
| --- | --- |
| **真實 JDBC**（Reader，產品讀取路徑，`SET TRANSACTION READ ONLY`） | 904400501 的 Session、Visit、Task、Visit Event、Offering、容量、時窗、動線、規則、Execution、Event；一次組裝的 14 個 SELECT 在同一個唯讀交易、同一條連線內完成；依授權範圍只回傳對應病人的資料（P01 範圍：Visit 1／Task 2；場次清冊：Visit 3／Task 5） |
| **Oracle 版本綁定的合成 token** | session 8、ruleset 3、calendar 2：token 必須等於真實列版，否則拒絕 |
| **合成承諾** | executions：合成授權方對真實 Execution／Event 列的 digest 承諾，加上 `EST-SYN-501-R1` 與 `TERM-SYN-501-R1` |
| **合成來源**（registry） | baseline、demands、observations、locks、travel（`TRAVEL-SYN-501-R2`）、policy、scope |

## 3. 本輪結果

- **P01＋P02 只用已核定來源：**
  - 完整 Stage 05 草稿 PASS。
  - 送解結果 **`CANDIDATE_READY / OPTIMAL / PASSED / NOT_PUBLISHED`**（PROVEN_OPTIMAL）。
  - 702 保留 ACTUAL [1200,1800)；703 → Offering 311 [1320,1620)。
  - 三種 hash：snapshotHash `c77073dd…`、inputHash `fd540519…`、baselineResultHash `45ce2e53…`，revisionHash `9a79bfbc…`，都由測試獨立重算比對。
- **只含 P01：** `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。
- **只有 `TRAVEL-SYN-501-R1`（回歸對照）：** `DATA_INCOMPLETE`（缺同地點動線），符合預期。

| 拒絕情境（真實讀取上重現） | 觸發方式 | 結果 |
| --- | --- | --- |
| 跨範圍存取 | 合成 scope 比伺服器授權範圍寬；scope token 屬於其他 scopeRef；以 501 證據讀另一個場次 | `ACCESS_DENIED`（在讀 Oracle 之前） |
| 讀取期間 scope 撤回 | 讀取中撤銷 scope token；讀取中把 scope 縮小為只有 P01；讀取中收回伺服器端授權（沒有修改資料庫權限） | `SOURCE_EVIDENCE_REVOKED`／`FORMAL_SCOPE_CHANGED`／`FORMAL_SCOPE_CHANGED` |
| 鎖衝突 | 測試用內容 `LOCK-SYN-501-TEST-BASELINE-MISMATCH` | `FIXED_ASSIGNMENT_CONFLICT`，沒有容量衝突 |
| 容量衝突 | 測試用內容 `BASELINE-…-TEST-CAPACITY`＋`LOCK-…-TEST-CAPACITY`，讓 703 落在 CP2，與真實的 702 ACTUAL 重疊 | `FIXED_ASSIGNMENT_CONFLICT`，`CapacityConflict(904400212, 1320, 1740)` |
| 前一輪已重現 | FORMAL、缺少來源、換版、撤銷、ABA、估計過期、觀測 R1 過期、Oracle 列版不符、704 缺終止證據、SKIPPED 冒充 COMPLETED、缺前置條件政策 | 全部符合預期 |

## 4. 對照原始解除條件（`v2_1_stage06d5a_wiring_gap_review.md`「Stage 06D-2 解除 BLOCKED 的必要條件」）

| # | 條件原文要點 | 判定 |
| --- | --- | --- |
| 1 | 書面測試授權與 DBA 核可；釘住 `HEALTH_CHECK_TEST`、`scheduler-oracle-test`、`HC_SCHED_TEST_RO`、合成批次與 scope；核對 14 表的最小有效權限；保存隔離證據 | **滿足**：2026-12-01 15:14、15:40 授權；Reader 只有 16 項 READ 與 CREATE SESSION；Schema／場次層級隔離沿用 5D-2 結案的限制 |
| 2 | 真正 JDBC 取得完整測試場次；清冊與投影對帳；保留交易證據、精確 ID、時區秒數、半開窗；Oracle 資料不得被 fixture 補齊 | **滿足**：16 個資料表與檢視的清冊、單一唯讀交易證據、Oracle 事實沒有被替換（只有 Oracle 缺乏的來源由合成 registry 提供，並分類標示） |
| 3（16:00 判定，已於 §6 補完） | **具八類核定合成來源與 11 項有效版本的完整 proof**，驗證共同讀視圖、覆蓋及撤銷；缺件、正式模式、跨範圍、過期、撤權、來源換版在實際路徑重現；另存容量／鎖衝突 | **部分滿足**：拒絕情境全部重現；共同讀視圖（兩輪讀取）、撤銷世代、ABA 都已證明。**尚未滿足：** 06C-1 第 4 步與 06D-5A 要求的「每一來源的 dependency」與覆蓋證明。現行既有完整 manifest 驗證器（`OfflineEvidenceSnapshotValidator.validate`，含 `REQUIRED_DEPENDENCY` 的 10 條依賴邊：baseline→session、session→scope、ruleset→session、calendar→session、demands→ruleset、executions→demands、observations→scope、locks→baseline、travel→ruleset、policy→ruleset，以及每一項的 Coverage）**沒有在 Option 1 路徑上執行**。Option 1 只對 scope、demands、executions 產生 proof（已驗證 executions→demands、demands→ruleset），其餘 8 項以 token、內容 digest、Oracle 版本綁定與兩輪讀取保護，沒有宣告與驗證依賴邊和覆蓋 |
| 4 | 實際事實送入 Stage 05 契約；三種 hash；Java 獨立驗算；`SYNTHETIC / NOT_PUBLISHED`；重跑 12 個動態情境與相關回歸；保存命令與通過數；提交人工審核 | **滿足**（§3；12 個情境 PASS；人工審核待使用者） |

### 同一 Oracle SCN

原始契約**沒有**強制要求同一 SCN：
- 06C-1 第 2 步：Oracle 內資料在一個唯讀交易完成；「支援 SCN 時**可**保留核准的視圖標記」。
- 06C-1 第 3 步明文允許雙讀：先完成所有來源的第一輪版本讀取，再擷取資料，最後完整重讀。共同區間＝第一輪最後一次版本讀取，到第二輪第一次版本重查。
- 正式整合 Roadmap 的「評估 Oracle 同一讀取視圖或同一 SCN」屬於正式寫入／發布前的條件，不是 06D-2 的條件。

Option 1 符合雙讀定義，不宣稱同一 SCN；這一點不構成差距。

## 5. 第一輪結案判定（16:00，已被 §6 取代）

當時唯一的強制差距是條件 3 的「11 項完整 proof（依賴邊與覆蓋）」。使用者於 16:03 選擇補完（方案 1），不調整驗收標準。

## 6. 條件 3 補完（2026-12-01 16:03 授權，16:08–16:12 執行，`d6b85e8`）

**做法（沿用 Option 1，沒有平行的驗證機制）：** `SyntheticSnapshotAssembler` 提供既有 `OfflineEvidenceSnapshotValidator` 所需的 `Source`。
- `current()`：由 registry 目前的 11 個 token 組出完整 Manifest。
  - 每項 proof 綁定 token 的 revision、效期、lifecycle（ref 與 issueSeq.revocationGeneration）、sourceRef，以及和送解請求來源列相同的內容 digest。
  - **依賴**取自各來源內容本身的 `dependsOn` 宣告（包含在 digest 中），由驗證器比對目標的實際版本與 10 條必要依賴邊。
  - **覆蓋**取自各來源內容的 `coverage` 宣告；只有宣告筆數等於固定快照中該來源的實際筆數時才算完整。
- `read()`：重新執行完整組裝（第一輪讀 token、真實唯讀交易、投影、第二輪讀 token），產出的位元組必須重現固定的 snapshotHash／inputHash。
- 所有拒絕都是驗證器本身的診斷代碼。

**實機結果（Reader 唯讀 IT 11／11 通過；受影響的離線測試 314 項，失敗 0，含 12 個動態情境）：**

| 版本分項 | revision | 依賴（宣告＝目標實際版本） | 覆蓋（筆數，complete） |
| --- | --- | --- | --- |
| baseline | 1 | session=8 | 3，是 |
| session | 8 | scope=2 | 2，是 |
| ruleset | 3 | session=8 | 4，是 |
| calendar | 2 | session=8 | 7，是 |
| demands | 2 | ruleset=3 | 4，是 |
| executions | 2 | demands=2 | 4，是 |
| observations | 2 | scope=2 | 2，是 |
| locks | 1 | baseline=1 | 0，是 |
| travel | 2 | ruleset=3 | 4，是 |
| policy | 2 | ruleset=3 | 2，是 |
| scope | 2 | （契約沒有必要依賴） | 2，是 |

- 既有驗證器 `validate`：receipt 等於固定快照的 snapshotHash、inputHash、baseRevisionHash；驗證器的讀取是一個真實唯讀交易。
- 既有驗證器 `integrate`（含 Stage 05 送解）：**`CANDIDATE_READY / PASSED / SYNTHETIC / NOT_PUBLISHED`**。
  - snapshotHash `d6fe395c…`、inputHash `b6c98d98…`、baseRevisionHash `9a79bfbc…`。
  - Java 獨立驗算通過。
- **依賴不符：** 發行 SCOPE-SYN-501-R3 後，session 與 observations 仍宣告 scope=2 → `STALE_SNAPSHOT / SOURCE_DEPENDENCY_CHANGED`。
- **覆蓋未確認：** travel 宣告 3 條、快照實際有 4 條 → `DATA_INCOMPLETE / SOURCE_COVERAGE_UNCONFIRMED`（離線另外測試 observations 宣告 complete=false 的情況，結果相同）。
- **執行前後：** catalog 摘要前後相同（5749B0F8…，兩份檔案逐位元組相同）；Reader 可見的指紋（19 列）與清冊相同；V1 快照與 R7 備份檔沒有變。

## 7. 對照原始四項解除條件（最終）

| # | 判定 |
| --- | --- |
| 1 授權、DBA 核可、最小權限、隔離證據 | **滿足** |
| 2 真實 JDBC 完整場次、清冊對帳、交易證據、Oracle 事實沒有被 fixture 替換 | **滿足** |
| 3 八類來源與 11 項版本的完整 proof（依賴、覆蓋）、共同讀視圖、撤銷；缺件、正式模式、跨範圍、過期、撤權、換版在實際路徑重現；容量／鎖衝突 | **滿足**（§3、§6） |
| 4 Stage 05 送解、三種 hash、Java 獨立驗算、`SYNTHETIC / NOT_PUBLISHED`、12 個動態情境與相關回歸、人工審核 | **滿足**；人工審核即本次最終核准 |

同一 Oracle SCN 不是 06D-2 的條件（§4 引述 06C-1 第 2、3 步）。

## 8. 最終建議

**建議解除 06D-2 BLOCKER，並保留下列限制：**
1. Option 1：行程內版本化合成來源 registry，沒有 Oracle 證據版本表。
2. 合成來源以兩輪版本核對（含撤銷世代與 issueSeq，可偵測 ABA）。
3. Oracle 事實位於單一 `SET TRANSACTION READ ONLY` 交易。
4. 不宣稱所有來源位於同一 SCN。
5. 只有 Schema／Session 層級隔離（沿用 5D-2 結案）。
6. 不代表正式醫療來源、正式政策或老師／業務責任人已核定；所有合成政策（OBS-R2、歷史範圍、TERM、TRAVEL-R2、前置條件）只限 SYNTHETIC_TEST_ONLY，FORMAL 一律拒絕。

解除 06D-2 不影響：06B 維持 BLOCKED；正式 OraclePlanStore 維持停用；P5／P6 仍未開始；不得 Push 或 Merge，直到另行指示。**2026-12-01 16:15 使用者核准：06D-2＝PASS／CLOSED，六項限制保留。** 06B、Stage 07A 正式驗收、正式 OraclePlanStore 切換、TLS 與正式部署暫時凍結，原有的正式驗收條件不取消。
